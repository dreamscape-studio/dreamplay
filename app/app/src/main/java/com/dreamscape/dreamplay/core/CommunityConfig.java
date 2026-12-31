package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Community config diff + surgical merge (Bannerlator/WinHub and
 * WinlatorMali ideas, original code). A community config is accepted only
 * as a signed, hash-pinned payload (verification via {@link SignedProfile}
 * / {@link SupplyChain} upstream of this class); this layer shows the
 * exact diff, merges only allowlisted keys, keeps local values the user
 * pinned, and can undo. No persistent voter UUID, no tracking.
 */
public final class CommunityConfig {
    private CommunityConfig() {}

    /** Keys a community config may ever touch. Everything else is dropped. */
    public static final Set<String> ALLOWLIST = Set.of(
            "preset", "engine", "graphicsPath", "width", "height", "fpsCap",
            "dxvkVersion", "turnipVersion", "box64Preset", "audioPath",
            "displayPath", "environment");

    public record Change(String key, String localValue, String incomingValue) {}

    public record Diff(List<Change> changes, List<String> rejectedKeys) {
        public Diff {
            changes = List.copyOf(changes);
            rejectedKeys = List.copyOf(rejectedKeys);
        }
    }

    public record MergeResult(Map<String, String> merged, Diff diff,
                              Map<String, String> undo) {
        public MergeResult {
            merged = Map.copyOf(merged);
            undo = Map.copyOf(undo);
        }
    }

    public static Diff diff(Map<String, String> local, Map<String, String> incoming) {
        Objects.requireNonNull(local, "local");
        Objects.requireNonNull(incoming, "incoming");
        List<Change> changes = new ArrayList<>();
        List<String> rejected = new ArrayList<>();
        for (Map.Entry<String, String> e : new TreeMap<>(incoming).entrySet()) {
            if (!ALLOWLIST.contains(e.getKey())) { rejected.add(e.getKey()); continue; }
            String cur = local.get(e.getKey());
            if (!Objects.equals(cur, e.getValue()))
                changes.add(new Change(e.getKey(), cur, e.getValue()));
        }
        return new Diff(changes, rejected);
    }

    /**
     * Surgical merge: allowlisted incoming keys win except user-pinned
     * keys; the undo map restores every overwritten local value.
     * {@code signatureVerified} must be true — unsigned community configs
     * are refused, not warned about.
     */
    public static MergeResult merge(Map<String, String> local,
                                    Map<String, String> incoming,
                                    Set<String> pinnedKeys,
                                    boolean signatureVerified) {
        if (!signatureVerified)
            throw new SecurityException(
                    "Unsigned community config refused; signed + hash-pinned only.");
        Objects.requireNonNull(local, "local");
        Objects.requireNonNull(incoming, "incoming");
        Set<String> pinned = pinnedKeys == null ? Set.of() : pinnedKeys;
        Diff d = diff(local, incoming);
        Map<String, String> merged = new LinkedHashMap<>(local);
        Map<String, String> undo = new LinkedHashMap<>();
        for (Change c : d.changes()) {
            if (pinned.contains(c.key())) continue;
            undo.put(c.key(), c.localValue());
            merged.put(c.key(), c.incomingValue());
        }
        return new MergeResult(merged, d, undo);
    }

    /** Apply an undo map; null values remove the key again. */
    public static Map<String, String> undo(Map<String, String> merged,
                                           Map<String, String> undo) {
        Objects.requireNonNull(merged, "merged");
        Objects.requireNonNull(undo, "undo");
        Map<String, String> out = new LinkedHashMap<>(merged);
        for (Map.Entry<String, String> e : undo.entrySet()) {
            if (e.getValue() == null) out.remove(e.getKey());
            else out.put(e.getKey(), e.getValue());
        }
        return Map.copyOf(out);
    }
}
