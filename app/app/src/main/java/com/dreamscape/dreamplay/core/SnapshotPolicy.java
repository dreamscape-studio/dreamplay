package com.dreamscape.dreamplay.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Technique 4: container snapshots with restic as the (future, vendored)
 * engine plus a pre-restored standby slot for instant rollback.
 *
 * <p>Design lessons enforced here:
 * <ul>
 *   <li>Hardlink-only snapshots (cp -al) are refused: Wine opening a file
 *       with O_TRUNC writes through the shared inode and corrupts the
 *       snapshot. The safe path is deduplicated encrypted snapshots plus
 *       a standby slot swapped by atomic rename.</li>
 *   <li>The repository key lives in the Android Keystore; only a
 *       {@code keystore:} reference is stored, never key material.</li>
 *   <li>Caches are excluded from snapshots (derived, rebuildable).</li>
 *   <li>Retention keeps a bounded ladder; the newest verified snapshot is
 *       never pruned.</li>
 * </ul>
 * The standby swap below is real filesystem logic (temp dir + marker hash
 * + atomic rename) and is unit-tested on the JVM. The restic binary itself
 * is NOT vendored yet (licence gate + W^X packaging), and restore speed on
 * OPPO A74 is NOT TESTED.
 */
public final class SnapshotPolicy {
    private SnapshotPolicy() {}

    private static final Pattern KEY_REF = Pattern.compile("keystore:[a-z0-9][a-z0-9._-]{0,63}");
    private static final Pattern SNAPSHOT_ID = Pattern.compile("[a-z0-9][a-z0-9._-]{0,63}");

    public record Snapshot(String id, long createdEpochMilli, long sizeBytes,
                           boolean verified, String containerId) {
        public Snapshot {
            if (id == null || !SNAPSHOT_ID.matcher(id).matches())
                throw new IllegalArgumentException("Invalid snapshot id: " + id);
            if (createdEpochMilli < 0) throw new IllegalArgumentException("created must be >= 0");
            if (sizeBytes < 0) throw new IllegalArgumentException("sizeBytes must be >= 0");
            Objects.requireNonNull(containerId, "containerId");
        }
    }

    /** Validate that only a Keystore reference (never key material) is stored. */
    public static String validateKeyReference(String ref) {
        if (ref == null || !KEY_REF.matcher(ref).matches())
            throw new IllegalArgumentException(
                    "snapshot repository key must be a keystore: reference, never raw key material");
        return ref;
    }

    /** Hardlink-only snapshot plans are refused with the O_TRUNC reason. */
    public static void assertSnapshotMethodAllowed(String method) {
        String m = method == null ? "" : method.trim().toLowerCase(java.util.Locale.ROOT);
        if (m.contains("hardlink") || m.equals("cp -al") || m.contains("overlayfs")
                || m.contains("fuse"))
            throw new IllegalArgumentException("snapshot method '" + method + "' is refused: "
                    + "hardlinks corrupt under Wine O_TRUNC writes and FUSE/overlay mounts "
                    + "are unavailable to Android apps; use restic + standby slot");
    }

    /** Paths excluded from every snapshot: derived caches, temp, logs. */
    public static boolean isExcludedFromSnapshot(String relativePath) {
        if (relativePath == null) return true;
        String p = relativePath.replace('\\', '/');
        return p.startsWith("cache/") || p.contains("/cache/")
                || p.startsWith("tmp/") || p.contains("/tmp/")
                || p.endsWith(".log") || p.endsWith(".foz")
                || p.contains("box64-dynacache") || p.contains("fex-diskcache")
                || p.contains("mesa-shader") || p.contains("dxvk-state");
    }

    /**
     * Retention ladder: keep the newest {@code keepNewest} verified
     * snapshots plus the single newest overall; return ids to prune.
     * An unverified snapshot never displaces a verified one.
     */
    public static List<String> prunePlan(List<Snapshot> snapshots, int keepNewest) {
        Objects.requireNonNull(snapshots, "snapshots");
        if (keepNewest < 1) throw new IllegalArgumentException("keepNewest must be >= 1");
        List<Snapshot> sorted = new ArrayList<>(snapshots);
        sorted.sort((a, b) -> Long.compare(b.createdEpochMilli(), a.createdEpochMilli()));
        List<String> keep = new ArrayList<>();
        int verifiedKept = 0;
        for (Snapshot s : sorted) {
            if (keep.isEmpty()) { keep.add(s.id()); if (s.verified()) verifiedKept++; continue; }
            if (s.verified() && verifiedKept < keepNewest) { keep.add(s.id()); verifiedKept++; }
        }
        List<String> prune = new ArrayList<>();
        for (Snapshot s : sorted) if (!keep.contains(s.id())) prune.add(s.id());
        return List.copyOf(prune);
    }

    /**
     * Standby slot: a fully restored container directory beside the live
     * one. Promotion is an atomic rename swap guarded by a marker file
     * whose SHA-256 must match the expected snapshot digest, so a
     * half-restored slot can never become live.
     */
    public static final class StandbySlot {
        public static final String MARKER = ".dreamplay-standby-marker";
        private final Path liveDir;
        private final Path standbyDir;
        private final Path retiredDir;

        public StandbySlot(Path containerRoot) {
            Objects.requireNonNull(containerRoot, "containerRoot");
            this.liveDir = containerRoot.resolve("live");
            this.standbyDir = containerRoot.resolve("standby");
            this.retiredDir = containerRoot.resolve("retired");
        }

        public Path liveDir() { return liveDir; }
        public Path standbyDir() { return standbyDir; }

        /** Write the readiness marker into a freshly restored standby dir. */
        public void markReady(String snapshotDigestSha256) throws IOException {
            if (snapshotDigestSha256 == null
                    || !snapshotDigestSha256.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("snapshot digest must be SHA-256 hex");
            Files.createDirectories(standbyDir);
            Files.write(standbyDir.resolve(MARKER),
                    snapshotDigestSha256.getBytes(StandardCharsets.UTF_8));
        }

        public boolean isReady(String expectedDigestSha256) throws IOException {
            Path marker = standbyDir.resolve(MARKER);
            if (!Files.isRegularFile(marker)) return false;
            String actual = new String(Files.readAllBytes(marker),
                    StandardCharsets.UTF_8).trim();
            return MessageDigest.isEqual(actual.getBytes(StandardCharsets.UTF_8),
                    expectedDigestSha256.getBytes(StandardCharsets.UTF_8));
        }

        /**
         * Atomically promote standby to live, retiring the old live dir.
         * Refuses when the marker does not match: instant rollback must
         * never promote a partial restore.
         */
        public void promote(String expectedDigestSha256) throws IOException {
            if (!isReady(expectedDigestSha256))
                throw new IOException("standby slot is not verified ready; promotion refused");
            if (Files.exists(retiredDir)) deleteTree(retiredDir);
            if (Files.exists(liveDir)) moveAtomic(liveDir, retiredDir);
            try {
                moveAtomic(standbyDir, liveDir);
            } catch (IOException e) {
                // Roll the old live dir back: never leave the container missing.
                if (Files.exists(retiredDir) && !Files.exists(liveDir))
                    moveAtomic(retiredDir, liveDir);
                throw e;
            }
            Files.deleteIfExists(liveDir.resolve(MARKER));
        }

        private static void moveAtomic(Path from, Path to) throws IOException {
            try {
                Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(from, to);
            }
        }

        private static void deleteTree(Path root) throws IOException {
            try (var stream = Files.walk(root)) {
                for (Path p : stream.sorted((a, b) -> b.getNameCount() - a.getNameCount()).toList())
                    Files.deleteIfExists(p);
            }
        }
    }

    /** SHA-256 hex of a string, for snapshot/marker digests in tests and UI. */
    public static String sha256Hex(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
