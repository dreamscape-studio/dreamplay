package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Unified, owned-only game library: local Windows/Linux installs and store
 * entries (GOG / Epic / Steam display) in one model.
 *
 * <p>Owned-only is enforced, not assumed: an entry that is not marked owned
 * cannot enter the library. DreamPlay never lists games the user does not
 * own, and there is no field for a download URL, licence key, or store
 * credential. Where a game came from is data ({@link Source}); what may be
 * done with that source is {@link StorePolicy}'s decision.
 */
public final class Library {

    public enum Source { LOCAL_WINDOWS, LOCAL_LINUX, GOG, EPIC, STEAM }
    public enum Platform { WINDOWS, LINUX }
    public enum InstallState { NOT_INSTALLED, INSTALLED, UPDATE_AVAILABLE }

    private static final Pattern ID_PATTERN = Pattern.compile("[a-z0-9][a-z0-9._-]{0,95}");

    /**
     * One owned game. {@code storeId} is the store's own identifier for
     * store entries and must be null for local entries; it is an identifier,
     * never a credential. {@code compatProfileId} links to a
     * {@link CompatProfile} and may be null (setup not chosen yet).
     */
    public record Entry(String id, String title, Source source, Platform platform,
                        boolean owned, InstallState installState, long sizeMb,
                        long lastPlayedEpochMilli, long playtimeMinutes,
                        String storeId, String compatProfileId) {
        public Entry {
            if (id == null || !ID_PATTERN.matcher(id).matches())
                throw new IllegalArgumentException("Invalid library id: " + id);
            if (title == null || title.isBlank() || title.length() > 200)
                throw new IllegalArgumentException("title must be 1..200 chars");
            title = title.trim();
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(platform, "platform");
            Objects.requireNonNull(installState, "installState");
            if (sizeMb < 0) throw new IllegalArgumentException("sizeMb must be >= 0");
            if (lastPlayedEpochMilli < 0)
                throw new IllegalArgumentException("lastPlayedEpochMilli must be >= 0");
            if (playtimeMinutes < 0)
                throw new IllegalArgumentException("playtimeMinutes must be >= 0");
            boolean storeEntry = source == Source.GOG || source == Source.EPIC || source == Source.STEAM;
            if (storeEntry && (storeId == null || storeId.isBlank() || storeId.length() > 128))
                throw new IllegalArgumentException(source + " entry needs a storeId (1..128 chars)");
            if (!storeEntry && storeId != null)
                throw new IllegalArgumentException("Local entry must not carry a storeId");
            if (source == Source.LOCAL_WINDOWS && platform != Platform.WINDOWS)
                throw new IllegalArgumentException("LOCAL_WINDOWS entry must be WINDOWS platform");
            if (source == Source.LOCAL_LINUX && platform != Platform.LINUX)
                throw new IllegalArgumentException("LOCAL_LINUX entry must be LINUX platform");
            if (compatProfileId != null && !ID_PATTERN.matcher(compatProfileId).matches())
                throw new IllegalArgumentException("Invalid compatProfileId: " + compatProfileId);
        }

        public Entry withInstallState(InstallState state) {
            return new Entry(id, title, source, platform, owned, state, sizeMb,
                    lastPlayedEpochMilli, playtimeMinutes, storeId, compatProfileId);
        }

        public Entry withCompatProfile(String profileId) {
            return new Entry(id, title, source, platform, owned, installState, sizeMb,
                    lastPlayedEpochMilli, playtimeMinutes, storeId, profileId);
        }

        /** Normalized title for cross-source duplicate detection. */
        public String normalizedTitle() {
            return title.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
        }
    }

    private final Map<String, Entry> byId = new LinkedHashMap<>();

    /** Adds an owned entry. Non-owned entries and duplicate ids are refused. */
    public synchronized void add(Entry entry) {
        Objects.requireNonNull(entry, "entry");
        if (!entry.owned())
            throw new IllegalArgumentException(
                    "Library is owned-only; refusing non-owned entry '" + entry.title() + "'");
        if (byId.putIfAbsent(entry.id(), entry) != null)
            throw new IllegalArgumentException("Duplicate library id: " + entry.id());
    }

    /** Replaces an existing entry (same id). Refuses unknown ids and non-owned. */
    public synchronized void update(Entry entry) {
        Objects.requireNonNull(entry, "entry");
        if (!entry.owned())
            throw new IllegalArgumentException(
                    "Library is owned-only; refusing non-owned entry '" + entry.title() + "'");
        if (!byId.containsKey(entry.id()))
            throw new IllegalArgumentException("Unknown library id: " + entry.id());
        byId.put(entry.id(), entry);
    }

    public synchronized boolean remove(String id) { return byId.remove(id) != null; }
    public synchronized Optional<Entry> byId(String id) { return Optional.ofNullable(byId.get(id)); }
    public synchronized int size() { return byId.size(); }
    public synchronized List<Entry> entries() { return List.copyOf(byId.values()); }

    public synchronized List<Entry> bySource(Source source) {
        return byId.values().stream().filter(e -> e.source() == source).toList();
    }

    public synchronized List<Entry> installed() {
        return byId.values().stream()
                .filter(e -> e.installState() != InstallState.NOT_INSTALLED).toList();
    }

    /** Case-insensitive substring search over titles, alphabetical. */
    public synchronized List<Entry> search(String query) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        return byId.values().stream()
                .filter(e -> q.isEmpty() || e.title().toLowerCase(Locale.ROOT).contains(q))
                .sorted(Comparator.comparing(Entry::normalizedTitle))
                .toList();
    }

    /** Most recently played first; never-played entries last, alphabetical. */
    public synchronized List<Entry> byLastPlayed() {
        return byId.values().stream()
                .sorted(Comparator.comparingLong(Entry::lastPlayedEpochMilli).reversed()
                        .thenComparing(Entry::normalizedTitle))
                .toList();
    }

    public synchronized long totalInstalledSizeMb() {
        return byId.values().stream()
                .filter(e -> e.installState() != InstallState.NOT_INSTALLED)
                .mapToLong(Entry::sizeMb).sum();
    }

    /**
     * Same game owned from more than one source (e.g. GOG + local install).
     * Returns groups keyed by normalized title with 2+ entries. The UI shows
     * one tile; nothing is merged or deleted automatically.
     */
    public synchronized Map<String, List<Entry>> duplicateTitles() {
        Map<String, List<Entry>> groups = new LinkedHashMap<>();
        for (Entry e : byId.values())
            groups.computeIfAbsent(e.normalizedTitle(), k -> new ArrayList<>()).add(e);
        groups.values().removeIf(g -> g.size() < 2);
        Map<String, List<Entry>> out = new LinkedHashMap<>();
        groups.forEach((k, v) -> out.put(k, List.copyOf(v)));
        return out;
    }
}
