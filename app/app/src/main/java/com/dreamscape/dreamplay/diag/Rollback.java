package com.dreamscape.dreamplay.diag;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * File-tree snapshots and rollback for game installs / Wine prefixes /
 * component trees. A snapshot is a plain copy plus a hash manifest
 * ({@link SignedFiles}); restore verifies the snapshot <em>before</em>
 * touching the target and swaps via a staging directory, so a failed or
 * tampered restore leaves the current tree intact.
 *
 * <p>Safety: symlinks are refused (never followed out of the tree); restore
 * refuses targets inside the snapshot store or the snapshot itself; prune
 * only deletes directories that carry our manifest marker.
 */
public final class Rollback {
    private Rollback() {}

    public static final String MANIFEST_FILE = ".dreamplay-snapshot-manifest.txt";
    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    public record Snapshot(String id, Path dir, String label, int fileCount) {}

    /** Copy {@code source} into {@code store}/&lt;id&gt; with a hash manifest. */
    public static Snapshot create(Path source, Path store, String label) throws IOException {
        if (!Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("source is not a directory: " + source);
        String safeLabel = label == null ? "snapshot"
                : label.replaceAll("[^A-Za-z0-9._-]", "-");
        if (safeLabel.isBlank() || safeLabel.startsWith(".")) safeLabel = "snapshot";
        Files.createDirectories(store);
        String id = STAMP.format(Instant.now()) + "-" + safeLabel;
        Path dest = store.resolve(id);
        for (int n = 2; Files.exists(dest); n++) dest = store.resolve(id + "-" + n);
        Path staging = store.resolve(dest.getFileName() + ".tmp-" + System.nanoTime());
        try {
            copyTree(source, staging);
            SignedFiles.Manifest manifest = SignedFiles.scan(staging, safeLabel);
            Files.write(staging.resolve(MANIFEST_FILE), manifest.serialize().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            Files.move(staging, dest);
            return new Snapshot(dest.getFileName().toString(), dest, safeLabel,
                    manifest.entries().size());
        } catch (IOException | RuntimeException e) {
            deleteTreeQuietly(staging);
            throw e;
        }
    }

    /** Snapshots in {@code store}, oldest first. Foreign dirs are ignored. */
    public static List<Snapshot> list(Path store) throws IOException {
        if (!Files.isDirectory(store)) return List.of();
        List<Snapshot> out = new ArrayList<>();
        try (Stream<Path> dirs = Files.list(store)) {
            for (Path d : dirs.sorted().toList()) {
                Path m = d.resolve(MANIFEST_FILE);
                if (!Files.isDirectory(d) || !Files.isRegularFile(m)) continue;
                try {
                    SignedFiles.Manifest manifest =
                            SignedFiles.Manifest.parse(new String(Files.readAllBytes(m), java.nio.charset.StandardCharsets.UTF_8));
                    out.add(new Snapshot(d.getFileName().toString(), d,
                            manifest.label(), manifest.entries().size()));
                } catch (IllegalArgumentException corrupt) {
                    // Listed with fileCount -1 so Doctor can flag it, not hide it.
                    out.add(new Snapshot(d.getFileName().toString(), d, "corrupt", -1));
                }
            }
        }
        out.sort(Comparator.comparing(Snapshot::id));
        return out;
    }

    /** Verify a snapshot against its own manifest (manifest file excluded). */
    public static SignedFiles.TreeReport verify(Path snapshotDir) throws IOException {
        Path m = snapshotDir.resolve(MANIFEST_FILE);
        if (!Files.isRegularFile(m))
            throw new IOException("not a snapshot (no manifest): " + snapshotDir);
        SignedFiles.Manifest manifest = SignedFiles.Manifest.parse(new String(Files.readAllBytes(m), java.nio.charset.StandardCharsets.UTF_8));
        SignedFiles.TreeReport r = SignedFiles.diff(snapshotDir, manifest);
        // The manifest itself is the one expected "extra" file.
        List<String> extra = new ArrayList<>(r.extra());
        extra.remove(MANIFEST_FILE);
        return new SignedFiles.TreeReport(true, r.missing(), extra, r.tampered());
    }

    /**
     * Replace {@code target} with the snapshot contents. Verifies first;
     * a tampered/incomplete snapshot changes nothing. The swap stages beside
     * the target and only then exchanges directories, restoring the old tree
     * if the exchange fails midway.
     */
    public static void restore(Path snapshotDir, Path target) throws IOException {
        Path snap = snapshotDir.toAbsolutePath().normalize();
        Path tgt = target.toAbsolutePath().normalize();
        if (tgt.startsWith(snap) || snap.startsWith(tgt))
            throw new IOException("refusing restore: target and snapshot overlap");
        SignedFiles.TreeReport report = verify(snap);
        if (!report.ok())
            throw new IOException("snapshot failed verification, target untouched: "
                    + "missing=" + report.missing() + " extra=" + report.extra()
                    + " tampered=" + report.tampered());

        Path parent = tgt.getParent();
        if (parent == null) throw new IOException("target has no parent: " + tgt);
        Files.createDirectories(parent);
        Path staging = parent.resolve(tgt.getFileName() + ".restore-tmp-" + System.nanoTime());
        Path old = parent.resolve(tgt.getFileName() + ".old-tmp-" + System.nanoTime());
        try {
            copyTree(snap, staging);
            Files.deleteIfExists(staging.resolve(MANIFEST_FILE));
            boolean hadTarget = Files.exists(tgt, LinkOption.NOFOLLOW_LINKS);
            if (hadTarget) Files.move(tgt, old);
            try {
                Files.move(staging, tgt);
            } catch (IOException e) {
                if (hadTarget && !Files.exists(tgt)) Files.move(old, tgt);
                throw e;
            }
            deleteTreeQuietly(old);
        } finally {
            deleteTreeQuietly(staging);
        }
    }

    /** Keep the newest {@code keep} snapshots; delete older ones. Returns count deleted. */
    public static int prune(Path store, int keep) throws IOException {
        if (keep < 0) throw new IllegalArgumentException("keep < 0");
        List<Snapshot> all = list(store);
        int deleted = 0;
        for (int i = 0; i < all.size() - keep; i++) {
            deleteTree(all.get(i).dir());
            deleted++;
        }
        return deleted;
    }

    private static void copyTree(Path source, Path dest) throws IOException {
        try (Stream<Path> walk = Files.walk(source)) {
            for (Path p : walk.toList()) {
                if (Files.isSymbolicLink(p))
                    throw new IOException("symlink in tree, refusing: " + source.relativize(p));
                Path out = dest.resolve(source.relativize(p).toString());
                if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectories(out);
                } else if (Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectories(out.getParent());
                    Files.copy(p, out, StandardCopyOption.COPY_ATTRIBUTES);
                }
            }
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList())
                Files.deleteIfExists(p);
        }
    }

    private static void deleteTreeQuietly(Path root) {
        try { deleteTree(root); } catch (IOException ignored) { /* best effort */ }
    }
}
