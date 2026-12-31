package com.dreamscape.dreamplay.core;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * DreamPlay cover-art / library metadata cache model (staging JVM only).
 * Pure Java: no Android APIs, no network, no credentials, no real downloads,
 * no real file deletion. Fetch / eviction / clear are PLANS only.
 * Offline-first: USER and OFFLINE sources need no network; STORE is external
 * and its fetch plan always requires explicit user confirmation.
 * User-supplied covers are never auto-evicted, auto-overwritten, or cleared
 * without explicit confirmation. Distinct game ids are never merged silently:
 * title normalization is for matching only, ambiguous matches need user choice.
 */
public final class CoverCache {

    public enum Source { USER, STORE, OFFLINE }
    public enum Mode { SIMPLE, PRO }
    public enum PutResult { STORED, REJECTED_TOO_LARGE, REJECTED_SOURCE_DISABLED,
        NEEDS_CONFIRM_OVERWRITE_USER, REJECTED_INVALID }
    public enum ValidateResult { OK, INVALIDATED_HASH_MISMATCH, ABSENT }
    public enum FetchState { READY_NO_NETWORK, READY_CONFIRMED, BLOCKED_NEEDS_CONFIRM,
        BLOCKED_SOURCE_DISABLED }
    public enum MatchKind { NONE, UNIQUE, AMBIGUOUS_NEEDS_USER_CHOICE }

    public static final class Entry {
        public final String gameId;
        public final String title;
        public final String coverHash; // lower-case hex
        public final Source source;
        public final long sizeBytes;
        long lastAccessTick;
        Entry(String gameId, String title, String coverHash, Source source,
              long sizeBytes, long tick) {
            this.gameId = gameId; this.title = title; this.coverHash = coverHash;
            this.source = source; this.sizeBytes = sizeBytes; this.lastAccessTick = tick;
        }
        public long lastAccessTick() { return lastAccessTick; }
    }

    /** Plan-only eviction: applying it is a separate, confirm-checked step. */
    public static final class EvictionPlan {
        public final List<String> autoEvictGameIds;       // non-USER, LRU first
        public final List<String> protectedUserGameIds;   // USER, confirm required
        public final long bytesToFree;
        public final boolean stillOverCapAfterAuto;
        final long version;
        EvictionPlan(List<String> a, List<String> p, long b, boolean over, long v) {
            autoEvictGameIds = List.copyOf(a); protectedUserGameIds = List.copyOf(p);
            bytesToFree = b; stillOverCapAfterAuto = over; version = v;
        }
        public boolean needsUserConfirm() { return !protectedUserGameIds.isEmpty(); }
    }

    public static final class ClearPlan {
        public final Source source; // null = all sources
        public final List<String> gameIds;
        public final List<String> userGameIds;
        public final long bytesToFree;
        final long version;
        ClearPlan(Source s, List<String> ids, List<String> user, long b, long v) {
            source = s; gameIds = List.copyOf(ids); userGameIds = List.copyOf(user);
            bytesToFree = b; version = v;
        }
        public boolean needsUserConfirm() { return !userGameIds.isEmpty(); }
    }

    public static final class FetchPlan {
        public final String gameId;
        public final String title;
        public final Source source;
        public final boolean networkNeeded;
        public final boolean requiresUserConfirm;
        FetchPlan(String g, String t, Source s) {
            gameId = g; title = t; source = s;
            networkNeeded = (s == Source.STORE);
            requiresUserConfirm = (s == Source.STORE); // external source
        }
    }

    public static final class MatchResult {
        public final MatchKind kind;
        public final List<String> candidateGameIds; // sorted, distinct ids
        MatchResult(MatchKind k, List<String> ids) {
            kind = k; candidateGameIds = List.copyOf(ids);
        }
        /** User picks one candidate; the model never picks/merges on its own. */
        public String choose(String gameId) {
            if (kind == MatchKind.NONE) throw new IllegalStateException("no match to choose");
            if (!candidateGameIds.contains(gameId))
                throw new IllegalArgumentException("choice not among candidates: " + gameId);
            return gameId;
        }
    }

    /** Simple mode surface: automatic management + one plain storage note. */
    public static final class SimpleView {
        public final String storageNote;
        public final int coverCount;
        SimpleView(String note, int n) { storageNote = note; coverCount = n; }
    }

    private final long maxBytes;
    private final int maxEntries;
    private Mode mode = Mode.SIMPLE;
    private final Map<String, Entry> byGameId = new LinkedHashMap<>();
    private final Map<Source, Boolean> sourceEnabled = new EnumMap<>(Source.class);
    private long tick = 0;
    private long version = 0;

    public CoverCache(long maxBytes, int maxEntries) {
        if (maxBytes <= 0) throw new IllegalArgumentException("maxBytes must be > 0");
        if (maxEntries <= 0) throw new IllegalArgumentException("maxEntries must be > 0");
        this.maxBytes = maxBytes; this.maxEntries = maxEntries;
        for (Source s : Source.values()) sourceEnabled.put(s, Boolean.TRUE);
    }

    public void setMode(Mode m) { mode = Objects.requireNonNull(m); }
    public Mode mode() { return mode; }
    public int size() { return byGameId.size(); }
    public long maxBytes() { return maxBytes; }
    public int maxEntries() { return maxEntries; }
    public Entry get(String gameId) { return byGameId.get(gameId); }

    static long saturatingAdd(long a, long b) {
        if (a > Long.MAX_VALUE - b) return Long.MAX_VALUE;
        return a + b;
    }

    public long totalBytes() {
        long t = 0;
        for (Entry e : byGameId.values()) t = saturatingAdd(t, e.sizeBytes);
        return t;
    }

    public long bytesForSource(Source s) {
        long t = 0;
        for (Entry e : byGameId.values())
            if (e.source == s) t = saturatingAdd(t, e.sizeBytes);
        return t;
    }

    public boolean overCap() {
        return totalBytes() > maxBytes || byGameId.size() > maxEntries;
    }

    static boolean validHash(String h) {
        if (h == null || h.length() < 8 || h.length() > 128) return false;
        for (int i = 0; i < h.length(); i++) {
            char c = Character.toLowerCase(h.charAt(i));
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return false;
        }
        return true;
    }

    public PutResult put(String gameId, String title, String coverHash,
                         Source source, long sizeBytes, boolean confirmOverwriteUser) {
        if (gameId == null || gameId.isBlank() || title == null || title.isBlank()
                || source == null || sizeBytes < 0 || !validHash(coverHash))
            return PutResult.REJECTED_INVALID;
        if (!sourceEnabled.get(source)) return PutResult.REJECTED_SOURCE_DISABLED;
        if (sizeBytes > maxBytes) return PutResult.REJECTED_TOO_LARGE;
        Entry existing = byGameId.get(gameId);
        if (existing != null && existing.source == Source.USER
                && source != Source.USER && !confirmOverwriteUser)
            return PutResult.NEEDS_CONFIRM_OVERWRITE_USER;
        byGameId.put(gameId, new Entry(gameId, title,
                coverHash.toLowerCase(Locale.ROOT), source, sizeBytes, ++tick));
        version++;
        return PutResult.STORED;
    }

    /** Touch for LRU. Returns null if absent (offline miss, no fetch implied). */
    public Entry access(String gameId) {
        Entry e = byGameId.get(gameId);
        if (e != null) { e.lastAccessTick = ++tick; version++; }
        return e;
    }

    /**
     * Hash-mismatch invalidation: a cover whose actual hash differs from the
     * cached hash is removed and must never be served.
     */
    public ValidateResult validate(String gameId, String actualHash) {
        Entry e = byGameId.get(gameId);
        if (e == null) return ValidateResult.ABSENT;
        if (actualHash == null
                || !e.coverHash.equals(actualHash.toLowerCase(Locale.ROOT))) {
            byGameId.remove(gameId);
            version++;
            return ValidateResult.INVALIDATED_HASH_MISMATCH;
        }
        return ValidateResult.OK;
    }

    /**
     * LRU eviction PLAN to get back under both caps. Non-USER entries are
     * auto-evictable LRU-first; USER entries are only listed as protected
     * (confirm required) and are proposed only if auto eviction is not enough.
     */
    public EvictionPlan evictionPlan() {
        List<Entry> sorted = new ArrayList<>(byGameId.values());
        sorted.sort(Comparator.comparingLong((Entry e) -> e.lastAccessTick)
                .thenComparing(e -> e.gameId));
        long bytes = totalBytes();
        int count = byGameId.size();
        List<String> auto = new ArrayList<>();
        List<String> prot = new ArrayList<>();
        long freed = 0;
        for (Entry e : sorted) {
            if (bytes <= maxBytes && count <= maxEntries) break;
            if (e.source == Source.USER) continue; // never auto-evict user covers
            auto.add(e.gameId); freed = saturatingAdd(freed, e.sizeBytes);
            bytes -= e.sizeBytes; count--;
        }
        if (bytes > maxBytes || count > maxEntries) {
            for (Entry e : sorted) {
                if (bytes <= maxBytes && count <= maxEntries) break;
                if (e.source != Source.USER) continue;
                prot.add(e.gameId);
                bytes -= e.sizeBytes; count--;
            }
        }
        boolean stillOver = bytes > maxBytes || count > maxEntries;
        return new EvictionPlan(auto, prot, freed, stillOver, version);
    }

    /**
     * Apply a plan. Refuses (returns false, evicts nothing) if the plan is
     * stale, or if it would evict USER covers without explicit confirmation.
     */
    public boolean applyEviction(EvictionPlan plan, boolean confirmEvictUserCovers) {
        Objects.requireNonNull(plan);
        if (plan.version != version) return false; // stale plan
        if (plan.needsUserConfirm() && !confirmEvictUserCovers) return false;
        for (String id : plan.autoEvictGameIds) byGameId.remove(id);
        if (confirmEvictUserCovers)
            for (String id : plan.protectedUserGameIds) byGameId.remove(id);
        version++;
        return true;
    }

    /** Offline-first fetch plan. Creating a plan performs no network access. */
    public FetchPlan planFetch(String gameId, String title, Source source) {
        if (gameId == null || gameId.isBlank() || source == null)
            throw new IllegalArgumentException("gameId and source required");
        return new FetchPlan(gameId, title == null ? "" : title, source);
    }

    /** Gate a fetch plan. READY_* means "may proceed"; model never downloads. */
    public FetchState executeFetchPlan(FetchPlan plan, boolean userConfirmed) {
        Objects.requireNonNull(plan);
        if (!sourceEnabled.get(plan.source)) return FetchState.BLOCKED_SOURCE_DISABLED;
        if (plan.requiresUserConfirm && !userConfirmed)
            return FetchState.BLOCKED_NEEDS_CONFIRM;
        return plan.networkNeeded ? FetchState.READY_CONFIRMED
                                  : FetchState.READY_NO_NETWORK;
    }

    // ---- Title normalization / matching (never merges distinct games) ----

    private static final List<String> EDITION_TOKENS = List.of(
            "goty", "definitive", "remastered", "complete", "edition",
            "game of the year", "hd", "remake");

    public static String normalizeTitle(String title) {
        if (title == null) return "";
        String s = Normalizer.normalize(title, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");               // strip diacritics
        s = s.toLowerCase(Locale.ROOT).replace("&", " and ");
        s = s.replaceAll("[^a-z0-9 ]+", " ");             // punctuation -> space
        s = s.replaceAll("\\s+", " ").trim();
        if (s.startsWith("the ")) s = s.substring(4);
        boolean changed = true;
        while (changed) {
            changed = false;
            for (String tok : EDITION_TOKENS) {
                if (s.equals(tok)) { s = ""; changed = true; }
                else if (s.endsWith(" " + tok)) {
                    s = s.substring(0, s.length() - tok.length()).trim();
                    changed = true;
                }
            }
        }
        return s;
    }

    /**
     * Match a query title against cached entries by normalized title.
     * Multiple distinct game ids with the same normalized title yield
     * AMBIGUOUS_NEEDS_USER_CHOICE; entries are never merged or dropped.
     */
    public MatchResult matchTitle(String queryTitle) {
        String q = normalizeTitle(queryTitle);
        List<String> ids = new ArrayList<>();
        if (!q.isEmpty()) {
            for (Entry e : byGameId.values())
                if (normalizeTitle(e.title).equals(q)) ids.add(e.gameId);
        }
        ids.sort(String::compareTo);
        if (ids.isEmpty()) return new MatchResult(MatchKind.NONE, ids);
        if (ids.size() == 1) return new MatchResult(MatchKind.UNIQUE, ids);
        return new MatchResult(MatchKind.AMBIGUOUS_NEEDS_USER_CHOICE, ids);
    }

    // ---- Simple / Pro surfaces ----

    public SimpleView simpleView() {
        String note = "Cover art uses " + totalBytes() + " of " + maxBytes
                + " bytes and is managed automatically.";
        return new SimpleView(note, byGameId.size());
    }

    /** Pro-only per-source control. Returns false in Simple mode. */
    public boolean setSourceEnabled(Source s, boolean enabled) {
        if (mode != Mode.PRO) return false;
        sourceEnabled.put(Objects.requireNonNull(s), enabled);
        version++;
        return true;
    }

    public boolean isSourceEnabled(Source s) { return sourceEnabled.get(s); }

    /** Pro-only clear-cache plan (source null = all). Null in Simple mode. */
    public ClearPlan clearCachePlan(Source source) {
        if (mode != Mode.PRO) return null;
        List<String> ids = new ArrayList<>();
        List<String> user = new ArrayList<>();
        long bytes = 0;
        for (Entry e : byGameId.values()) {
            if (source != null && e.source != source) continue;
            ids.add(e.gameId);
            if (e.source == Source.USER) user.add(e.gameId);
            bytes = saturatingAdd(bytes, e.sizeBytes);
        }
        ids.sort(String::compareTo); user.sort(String::compareTo);
        return new ClearPlan(source, ids, user, bytes, version);
    }

    /** Apply a clear plan; stale or unconfirmed-USER clears refuse entirely. */
    public boolean applyClear(ClearPlan plan, boolean confirmClearUserCovers) {
        Objects.requireNonNull(plan);
        if (plan.version != version) return false;
        if (plan.needsUserConfirm() && !confirmClearUserCovers) return false;
        for (String id : plan.gameIds) byGameId.remove(id);
        version++;
        return true;
    }
}
