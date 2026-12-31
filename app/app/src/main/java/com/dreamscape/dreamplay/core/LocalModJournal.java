package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Local-only mod deployment journal (GameNative local mods / FOMOD idea,
 * original code; no Nexus account, OAuth, or download automation).
 * Builds on {@link Mods} data-only rules: every deployed file records its
 * owning mod and the hash it replaced, so rollback restores the exact
 * previous state and purge removes only files the mod itself added.
 * Plan-only; the Android layer executes a plan the user saw first.
 */
public final class LocalModJournal {
    private LocalModJournal() {}

    /** FOMOD-style choice: one option group, user picks exactly one. */
    public record ChoiceGroup(String groupId, List<String> optionIds,
                              String selectedOptionId) {
        public ChoiceGroup {
            Objects.requireNonNull(groupId, "groupId");
            optionIds = List.copyOf(Objects.requireNonNull(optionIds, "optionIds"));
            if (optionIds.isEmpty() || !optionIds.contains(selectedOptionId))
                throw new IllegalArgumentException(
                        "Selected option must be one of the group options: " + groupId);
        }
    }

    public record Entry(String modId, String relativePath, String deployedSha256,
                        String replacedSha256) {
        public Entry {
            Objects.requireNonNull(modId, "modId");
            Mods.validateRelativePath(relativePath);
            if (deployedSha256 == null || !deployedSha256.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("deployedSha256 must be SHA-256 hex");
            if (replacedSha256 != null && !replacedSha256.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("replacedSha256 must be SHA-256 hex or null");
        }
        String key() { return relativePath.toLowerCase(Locale.ROOT); }
    }

    public record Deployment(List<Entry> entries, List<String> conflicts) {
        public Deployment {
            entries = List.copyOf(entries);
            conflicts = List.copyOf(conflicts);
        }
        public boolean clean() { return conflicts.isEmpty(); }
    }

    /**
     * Plan deployment of {@code incoming} over {@code current} ownership.
     * A file already owned by another mod is a named conflict, never a
     * silent overwrite; the later mod in load order must be chosen by the
     * user explicitly (re-plan with the loser removed).
     */
    public static Deployment plan(List<Entry> current, List<Entry> incoming) {
        Objects.requireNonNull(current, "current");
        Objects.requireNonNull(incoming, "incoming");
        Map<String, Entry> owned = new LinkedHashMap<>();
        for (Entry e : current) owned.put(e.key(), e);
        List<Entry> entries = new ArrayList<>();
        List<String> conflicts = new ArrayList<>();
        for (Entry e : incoming) {
            Entry existing = owned.get(e.key());
            if (existing != null && !existing.modId().equals(e.modId())) {
                conflicts.add(e.relativePath() + " owned by " + existing.modId()
                        + ", wanted by " + e.modId());
            } else {
                entries.add(e);
                owned.put(e.key(), e);
            }
        }
        return new Deployment(entries, conflicts);
    }

    /** Rollback steps for one mod, newest first: restore or delete. */
    public static List<String> rollbackSteps(List<Entry> journal, String modId) {
        Objects.requireNonNull(journal, "journal");
        List<String> steps = new ArrayList<>();
        for (int i = journal.size() - 1; i >= 0; i--) {
            Entry e = journal.get(i);
            if (!e.modId().equals(modId)) continue;
            steps.add(e.replacedSha256() == null
                    ? "delete " + e.relativePath()
                    : "restore " + e.relativePath() + " to " + e.replacedSha256());
        }
        return List.copyOf(steps);
    }
}
