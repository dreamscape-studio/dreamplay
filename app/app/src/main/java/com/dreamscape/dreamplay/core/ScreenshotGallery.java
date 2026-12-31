package com.dreamscape.dreamplay.core;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * DreamPlay screenshot/gallery organization model (staging JVM only).
 *
 * Pure in-memory model: no Android APIs, no network, no credentials, no real
 * files. It never shares, uploads, or deletes anything by itself:
 *  - a share only becomes READY_TO_SHARE after an explicit per-share user
 *    confirmation bound to the entry hash (single use, expiring);
 *  - a delete only executes with a confirm token bound to every entry id+hash
 *    in the plan, and any plan touching favorites additionally needs a
 *    separate favorites confirmation;
 *  - storage-cap pressure only produces suggestions, never auto-deletion.
 * The caller (UI layer, not modelled here) performs any real share/delete.
 *
 * Simple surface: browse / toggleFavorite / requestShare+confirmShare.
 * Pro surface: groupByGame / groupByDate / filter / exportList / accounting.
 */
public final class ScreenshotGallery {

    public static final long SHARE_CONFIRM_WINDOW_MS = 5L * 60L * 1000L;

    /** One screenshot. Hash is the content identity used for binding confirms. */
    public record Entry(String id, String gameId, long timestampEpochMs,
                        long sizeBytes, String sha256Hex) {
        public Entry {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("id blank");
            if (gameId == null || gameId.isBlank()) throw new IllegalArgumentException("gameId blank");
            if (timestampEpochMs < 0) throw new IllegalArgumentException("timestamp negative");
            if (sizeBytes <= 0) throw new IllegalArgumentException("sizeBytes must be > 0");
            if (sha256Hex == null || !sha256Hex.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("sha256Hex must be 64 lowercase hex chars");
        }
        public LocalDate dateUtc() {
            return Instant.ofEpochMilli(timestampEpochMs).atZone(ZoneOffset.UTC).toLocalDate();
        }
    }

    public enum ShareStatus { AWAITING_CONFIRM, READY_TO_SHARE, CANCELLED, EXPIRED, INVALIDATED }

    /** A share intention. Creation shares nothing; confirm is per-share. */
    public static final class SharePlan {
        private final String planId;
        private final String entryId;
        private final String entryHash;
        private final String targetLabel;
        private final long createdAtMs;
        private ShareStatus status = ShareStatus.AWAITING_CONFIRM;
        private SharePlan(String planId, Entry e, String targetLabel, long createdAtMs) {
            this.planId = planId; this.entryId = e.id(); this.entryHash = e.sha256Hex();
            this.targetLabel = targetLabel; this.createdAtMs = createdAtMs;
        }
        public String planId() { return planId; }
        public String entryId() { return entryId; }
        public String entryHash() { return entryHash; }
        public String targetLabel() { return targetLabel; }
        public ShareStatus status() { return status; }
        /** True only after explicit confirm; the model itself uploads nothing. */
        public boolean readyToShare() { return status == ShareStatus.READY_TO_SHARE; }
    }

    /** A delete intention; token is bound to the sorted id:hash pairs. */
    public static final class DeletePlan {
        private final String token;
        private final List<String> entryIds;
        private final boolean includesFavorites;
        private final long totalBytes;
        private boolean consumed = false;
        private DeletePlan(String token, List<String> ids, boolean fav, long bytes) {
            this.token = token; this.entryIds = List.copyOf(ids);
            this.includesFavorites = fav; this.totalBytes = bytes;
        }
        public String token() { return token; }
        public List<String> entryIds() { return entryIds; }
        public boolean includesFavorites() { return includesFavorites; }
        public long totalBytes() { return totalBytes; }
        public boolean consumed() { return consumed; }
    }

    public record DeleteResult(List<String> removedIds, long freedBytes) {}

    /** Pro filter; null/negative fields mean "unbounded". */
    public record Filter(String gameId, long fromEpochMs, long toEpochMs,
                         boolean favoritesOnly, long minSizeBytes, long maxSizeBytes,
                         String hashPrefix) {
        public static Filter all() { return new Filter(null, -1, -1, false, -1, -1, null); }
        public Filter {
            if (fromEpochMs >= 0 && toEpochMs >= 0 && fromEpochMs > toEpochMs)
                throw new IllegalArgumentException("from > to");
            if (minSizeBytes >= 0 && maxSizeBytes >= 0 && minSizeBytes > maxSizeBytes)
                throw new IllegalArgumentException("minSize > maxSize");
            if (hashPrefix != null && !hashPrefix.matches("[0-9a-f]{1,64}"))
                throw new IllegalArgumentException("hashPrefix must be lowercase hex");
        }
    }

    private static final Comparator<Entry> NEWEST_FIRST =
            Comparator.comparingLong(Entry::timestampEpochMs).reversed()
                    .thenComparing(Entry::id);

    private final Map<String, Entry> byId = new LinkedHashMap<>();
    private final Set<String> hashes = new LinkedHashSet<>();
    private final Set<String> favoriteIds = new LinkedHashSet<>();
    private final Map<String, SharePlan> sharePlans = new LinkedHashMap<>();
    private final Map<String, DeletePlan> deletePlans = new LinkedHashMap<>();
    private long capBytes;
    private long shareSeq = 0;
    private long deleteSeq = 0;

    public ScreenshotGallery(long capBytes) {
        if (capBytes <= 0) throw new IllegalArgumentException("capBytes must be > 0");
        this.capBytes = capBytes;
    }

    // ---- collection -------------------------------------------------------

    /** Adds an entry; rejects duplicate id/hash and anything over the cap. */
    public void add(Entry e) {
        if (byId.containsKey(e.id())) throw new IllegalArgumentException("duplicate id: " + e.id());
        if (hashes.contains(e.sha256Hex()))
            throw new IllegalArgumentException("duplicate hash (same screenshot): " + e.sha256Hex());
        if (totalBytes() + e.sizeBytes() > capBytes)
            throw new IllegalStateException("storage cap exceeded: cap=" + capBytes
                    + " used=" + totalBytes() + " adding=" + e.sizeBytes());
        byId.put(e.id(), e);
        hashes.add(e.sha256Hex());
    }

    public int size() { return byId.size(); }
    public Entry get(String id) {
        Entry e = byId.get(id);
        if (e == null) throw new IllegalArgumentException("unknown entry: " + id);
        return e;
    }
    public boolean contains(String id) { return byId.containsKey(id); }

    // ---- Simple: browse / favorite ---------------------------------------

    /** Newest-first page of the whole gallery. */
    public List<Entry> browse(int offset, int limit) {
        if (offset < 0 || limit <= 0) throw new IllegalArgumentException("offset>=0, limit>0 required");
        List<Entry> all = sortedAll();
        if (offset >= all.size()) return List.of();
        return List.copyOf(all.subList(offset, Math.min(all.size(), offset + limit)));
    }

    public boolean toggleFavorite(String id) {
        get(id);
        if (favoriteIds.remove(id)) return false;
        favoriteIds.add(id);
        return true;
    }
    public void setFavorite(String id, boolean favorite) {
        get(id);
        if (favorite) favoriteIds.add(id); else favoriteIds.remove(id);
    }
    public boolean isFavorite(String id) { return favoriteIds.contains(id); }
    public List<Entry> favorites() {
        List<Entry> out = new ArrayList<>();
        for (Entry e : sortedAll()) if (favoriteIds.contains(e.id())) out.add(e);
        return List.copyOf(out);
    }

    // ---- Pro: grouping / filters / export --------------------------------

    public Map<String, List<Entry>> groupByGame() {
        Map<String, List<Entry>> out = new TreeMap<>();
        for (Entry e : sortedAll()) out.computeIfAbsent(e.gameId(), k -> new ArrayList<>()).add(e);
        out.replaceAll((k, v) -> List.copyOf(v));
        return out;
    }

    /** Grouped by UTC calendar date, newest date first. */
    public Map<LocalDate, List<Entry>> groupByDate() {
        Map<LocalDate, List<Entry>> tmp = new TreeMap<>(Comparator.reverseOrder());
        for (Entry e : sortedAll()) tmp.computeIfAbsent(e.dateUtc(), k -> new ArrayList<>()).add(e);
        Map<LocalDate, List<Entry>> out = new LinkedHashMap<>();
        tmp.forEach((k, v) -> out.put(k, List.copyOf(v)));
        return out;
    }

    public List<Entry> filter(Filter f) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : sortedAll()) {
            if (f.gameId() != null && !f.gameId().equals(e.gameId())) continue;
            if (f.fromEpochMs() >= 0 && e.timestampEpochMs() < f.fromEpochMs()) continue;
            if (f.toEpochMs() >= 0 && e.timestampEpochMs() > f.toEpochMs()) continue;
            if (f.favoritesOnly() && !favoriteIds.contains(e.id())) continue;
            if (f.minSizeBytes() >= 0 && e.sizeBytes() < f.minSizeBytes()) continue;
            if (f.maxSizeBytes() >= 0 && e.sizeBytes() > f.maxSizeBytes()) continue;
            if (f.hashPrefix() != null && !e.sha256Hex().startsWith(f.hashPrefix())) continue;
            out.add(e);
        }
        return List.copyOf(out);
    }

    /**
     * Deterministic text export of a filtered list (string only, no file I/O).
     * Header carries count and total bytes so a truncated export is visible.
     */
    public String exportList(Filter f) {
        List<Entry> rows = filter(f);
        long bytes = 0;
        for (Entry e : rows) bytes += e.sizeBytes();
        StringBuilder sb = new StringBuilder();
        sb.append("# screenshots count=").append(rows.size())
          .append(" totalBytes=").append(bytes).append('\n');
        for (Entry e : rows) {
            sb.append(e.id()).append('|').append(e.gameId()).append('|')
              .append(e.timestampEpochMs()).append('|').append(e.sizeBytes()).append('|')
              .append(e.sha256Hex()).append('|')
              .append(favoriteIds.contains(e.id()) ? "fav" : "-").append('\n');
        }
        return sb.toString();
    }

    // ---- storage-cap accounting (suggestions only, never auto-delete) ----

    public long capBytes() { return capBytes; }
    public long totalBytes() {
        long t = 0;
        for (Entry e : byId.values()) t += e.sizeBytes();
        return t;
    }
    public long remainingBytes() { return Math.max(0, capBytes - totalBytes()); }
    public boolean overCap() { return totalBytes() > capBytes; }
    /** Usage in basis points (10000 = 100%); may exceed 10000 if cap lowered. */
    public long usageBasisPoints() { return totalBytes() * 10000L / capBytes; }
    public boolean wouldExceed(long additionalBytes) {
        return totalBytes() + additionalBytes > capBytes;
    }
    /** Lowering the cap below usage flags overCap; it deletes nothing. */
    public void setCapBytes(long newCapBytes) {
        if (newCapBytes <= 0) throw new IllegalArgumentException("capBytes must be > 0");
        this.capBytes = newCapBytes;
    }
    public Map<String, Long> bytesByGame() {
        Map<String, Long> out = new TreeMap<>();
        for (Entry e : byId.values()) out.merge(e.gameId(), e.sizeBytes(), Long::sum);
        return out;
    }
    public List<Entry> largest(int limit) {
        if (limit <= 0) throw new IllegalArgumentException("limit>0 required");
        List<Entry> all = new ArrayList<>(byId.values());
        all.sort(Comparator.comparingLong(Entry::sizeBytes).reversed().thenComparing(Entry::id));
        return List.copyOf(all.subList(0, Math.min(limit, all.size())));
    }
    /**
     * Oldest non-favorites first, enough to free {@code bytesToFree} if
     * possible. Suggestion only: executing it still needs a delete plan +
     * confirm token. Favorites are never suggested.
     */
    public List<Entry> evictionSuggestions(long bytesToFree) {
        if (bytesToFree <= 0) return List.of();
        List<Entry> candidates = new ArrayList<>();
        for (Entry e : byId.values()) if (!favoriteIds.contains(e.id())) candidates.add(e);
        candidates.sort(Comparator.comparingLong(Entry::timestampEpochMs).thenComparing(Entry::id));
        List<Entry> out = new ArrayList<>();
        long freed = 0;
        for (Entry e : candidates) {
            if (freed >= bytesToFree) break;
            out.add(e);
            freed += e.sizeBytes();
        }
        return List.copyOf(out);
    }

    // ---- share: explicit confirm per share, never auto-share/upload ------

    /** Creates a plan in AWAITING_CONFIRM. Shares/uploads nothing. */
    public SharePlan requestShare(String entryId, String targetLabel, long nowMs) {
        Entry e = get(entryId);
        if (targetLabel == null || targetLabel.isBlank())
            throw new IllegalArgumentException("targetLabel blank");
        SharePlan p = new SharePlan("share-" + (++shareSeq), e, targetLabel, nowMs);
        sharePlans.put(p.planId(), p);
        return p;
    }

    /**
     * The only path to READY_TO_SHARE. Requires an explicit user confirmation
     * for this specific plan plus the exact entry hash the user was shown.
     * Wrong hash invalidates the plan; expiry and reuse are rejected.
     * Even when ready, this model performs no upload — the caller does.
     */
    public SharePlan confirmShare(String planId, boolean explicitUserConfirm,
                                  String confirmedEntryHash, long nowMs) {
        SharePlan p = sharePlans.get(planId);
        if (p == null) throw new IllegalArgumentException("unknown share plan: " + planId);
        if (p.status != ShareStatus.AWAITING_CONFIRM)
            throw new IllegalStateException("share plan not awaiting confirm: " + p.status);
        if (!explicitUserConfirm)
            throw new IllegalStateException("explicit user confirm required per share");
        if (nowMs < p.createdAtMs || nowMs - p.createdAtMs > SHARE_CONFIRM_WINDOW_MS) {
            p.status = ShareStatus.EXPIRED;
            throw new IllegalStateException("share confirm window expired");
        }
        Entry current = byId.get(p.entryId);
        if (current == null || !current.sha256Hex().equals(p.entryHash)
                || !p.entryHash.equals(confirmedEntryHash)) {
            p.status = ShareStatus.INVALIDATED;
            throw new IllegalStateException("entry hash mismatch; share plan invalidated");
        }
        p.status = ShareStatus.READY_TO_SHARE;
        return p;
    }

    public void cancelShare(String planId) {
        SharePlan p = sharePlans.get(planId);
        if (p == null) throw new IllegalArgumentException("unknown share plan: " + planId);
        if (p.status == ShareStatus.AWAITING_CONFIRM) p.status = ShareStatus.CANCELLED;
    }

    // ---- delete: token bound to entry+hash, favorites need separate ------

    /**
     * Builds a delete plan. The token binds every entry id to its current
     * hash, so confirming against changed/removed entries fails. Creating a
     * plan deletes nothing. (Production tokens must also be unguessable,
     * e.g. SecureRandom-backed; binding is what this model proves.)
     */
    public DeletePlan requestDelete(List<String> entryIds) {
        if (entryIds == null || entryIds.isEmpty())
            throw new IllegalArgumentException("entryIds empty");
        Set<String> unique = new LinkedHashSet<>(entryIds);
        if (unique.size() != entryIds.size())
            throw new IllegalArgumentException("duplicate ids in delete plan");
        List<String> pairs = new ArrayList<>();
        boolean fav = false;
        long bytes = 0;
        for (String id : unique) {
            Entry e = get(id);
            pairs.add(id + ":" + e.sha256Hex());
            if (favoriteIds.contains(id)) fav = true;
            bytes += e.sizeBytes();
        }
        pairs.sort(String::compareTo);
        String token = "DEL-" + (++deleteSeq) + "-" + sha256Hex(String.join("\n", pairs)).substring(0, 32);
        DeletePlan p = new DeletePlan(token, new ArrayList<>(unique), fav, bytes);
        deletePlans.put(token, p);
        return p;
    }

    /**
     * Executes a delete plan exactly once. Recomputes the id+hash binding
     * against current state: any drift (entry gone, hash changed) rejects.
     * If the plan includes favorites (bulk or single), a separate explicit
     * favorites confirmation is required in addition to the token.
     */
    public DeleteResult confirmDelete(String token, boolean explicitUserConfirm,
                                      boolean favoritesSeparatelyConfirmed) {
        DeletePlan p = deletePlans.get(token);
        if (p == null) throw new IllegalArgumentException("unknown/tampered delete token");
        if (p.consumed) throw new IllegalStateException("delete token already used");
        if (!explicitUserConfirm)
            throw new IllegalStateException("explicit user confirm required for delete");
        // Re-verify binding against live state before touching anything.
        List<String> pairs = new ArrayList<>();
        for (String id : p.entryIds) {
            Entry e = byId.get(id);
            if (e == null) throw new IllegalStateException("entry already gone: " + id);
            pairs.add(id + ":" + e.sha256Hex());
        }
        pairs.sort(String::compareTo);
        String boundHash = sha256Hex(String.join("\n", pairs)).substring(0, 32);
        if (!token.endsWith("-" + boundHash))
            throw new IllegalStateException("delete token binding mismatch");
        boolean favNow = p.entryIds.stream().anyMatch(favoriteIds::contains);
        if ((p.includesFavorites || favNow) && !favoritesSeparatelyConfirmed)
            throw new IllegalStateException(
                    "plan includes favorites: separate favorites confirm required");
        p.consumed = true;
        long freed = 0;
        for (String id : p.entryIds) {
            Entry e = byId.remove(id);
            hashes.remove(e.sha256Hex());
            favoriteIds.remove(id);
            freed += e.sizeBytes();
        }
        return new DeleteResult(p.entryIds, freed);
    }

    // ---- internals --------------------------------------------------------

    private List<Entry> sortedAll() {
        List<Entry> all = new ArrayList<>(byId.values());
        all.sort(NEWEST_FIRST);
        return all;
    }

    private static String sha256Hex(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256")
                    .digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(64);
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
