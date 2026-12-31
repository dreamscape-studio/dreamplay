package com.dreamscape.dreamplay.mods;

import com.dreamscape.dreamplay.core.Mods;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Executing layer for reversible mods (core {@link Mods} is plan-only).
 *
 * <p>Overlay model per THREAT-MODEL §6 / ACCEPTANCE §7: a mod is staged as
 * its own layer under {@code stateDir/layers/<id>}; <b>the game folder is
 * never written</b>. Enable/disable only changes the persisted active set;
 * {@link #resolve} and {@link #materializeUpper} compute the effective view
 * (later load order wins, case-insensitive like a Windows game folder).
 * Purge deletes the layer and the view returns to exact vanilla.
 *
 * <p>Escape rules enforced here, not just in the manifest: source files and
 * staged files must be regular non-symlink files whose size+SHA-256 match
 * the manifest; zip packages are extracted entry-by-entry with zip-slip,
 * absolute-path, duplicate (case-insensitive), executable-extension, count
 * and total-size rejection, and the package file set must match the manifest
 * exactly; layers are re-verified on enable so post-install tampering
 * (including a swapped-in symlink) is caught before use.
 *
 * <p>X1 security fix (lane-fuzz T09/T10/M07/M08/T08): every caller-supplied
 * {@code modId} is validated against the core ID pattern and resolved as a
 * direct child of {@code layers/} before any read/delete, so
 * {@code purge("../victim")} / {@code manifest("../outside")} are rejected
 * instead of escaping. Fields written raw into {@code layer.meta}
 * ({@code version}, {@code dep}, {@code conflict}, {@code game}) are
 * validated before staging, so a newline in a dependency or version cannot
 * inject extra {@code file=} lines; {@code layer.meta} is also parsed
 * strictly on read (required/known keys, singleton keys, id must match the
 * requested layer, dep/conflict/version re-validated).
 */
public final class ModLayerStore {

    public static final long MAX_PACKAGE_BYTES = 2L * 1024 * 1024 * 1024;
    public static final int MAX_PACKAGE_ENTRIES = 10_000;

    /** Same shape core {@link Mods} requires for a mod id. */
    private static final Pattern ID_PATTERN =
            Pattern.compile("[a-z0-9][a-z0-9._-]{0,63}");
    /**
     * Version is written raw as {@code version=<v>} in layer.meta, so it may
     * contain no whitespace/control/'=' (newline injection, T08/M08).
     */
    private static final Pattern VERSION_PATTERN =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9._+\\-]{0,31}");

    static boolean isValidModId(String modId) {
        return modId != null && ID_PATTERN.matcher(modId).matches()
                && !modId.contains("..") && !modId.endsWith(".");
    }

    /** Reject traversal/absolute/separator ids before any filesystem use. */
    static String validateModId(String modId) {
        if (!isValidModId(modId))
            throw new IllegalArgumentException("Invalid mod id: " + modId);
        return modId;
    }

    /** Layer dir for a validated id: a direct child of layers/, never outside. */
    private Path layerPath(String modId) {
        validateModId(modId);
        Path layer = layersDir.resolve(modId).normalize();
        if (!layersDir.equals(layer.getParent()) || !layer.startsWith(layersDir))
            throw new IllegalArgumentException("Invalid mod id: " + modId);
        return layer;
    }

    /**
     * Validate every manifest field that reaches layer.meta raw (or a path)
     * before anything is staged. Core validates id/targetGameId but not
     * dependencies/conflictsWith/version content (M06-M09), so the store —
     * the layer that serializes them — must.
     */
    static void validateManifestFields(Mods.ModManifest mod) {
        validateModId(mod.id());
        if (!isValidModId(mod.targetGameId()))
            throw new IllegalArgumentException(
                    "Invalid targetGameId: " + mod.targetGameId());
        if (mod.version() == null || !VERSION_PATTERN.matcher(mod.version()).matches())
            throw new IllegalArgumentException(
                    "Invalid mod version (no whitespace/control allowed): "
                    + mod.version());
        for (String dep : mod.dependencies())
            if (!isValidModId(dep))
                throw new IllegalArgumentException("Invalid dependency id: " + dep);
        for (String conflict : mod.conflictsWith())
            if (!isValidModId(conflict))
                throw new IllegalArgumentException(
                        "Invalid conflictsWith id: " + conflict);
    }

    private final Path gameDir;
    private final Path stateDir;
    private final Path layersDir;
    private final Path activeFile;

    /** Test-only fault injection for the transactional view swap. */
    Runnable materializeFailureHook;

    public ModLayerStore(Path gameDir, Path stateDir) throws IOException {
        this.gameDir = gameDir.toAbsolutePath().normalize();
        this.stateDir = stateDir.toAbsolutePath().normalize();
        if (!Files.isDirectory(this.gameDir))
            throw new IllegalArgumentException("gameDir is not a directory: " + gameDir);
        if (this.stateDir.startsWith(this.gameDir) || this.gameDir.startsWith(this.stateDir))
            throw new IllegalArgumentException("stateDir and gameDir must not contain each other");
        this.layersDir = this.stateDir.resolve("layers");
        this.activeFile = this.stateDir.resolve("active.txt");
        Files.createDirectories(layersDir);
    }

    // ---- install -------------------------------------------------------

    /** Stage a mod from a folder. Game folder is not touched. */
    public void install(Mods.ModManifest mod, Path sourceDir) throws IOException {
        Objects.requireNonNull(mod);
        validateManifestFields(mod); // before staging anything (T08/M07/M08)
        Path src = sourceDir.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(src) || !Files.isDirectory(src))
            throw new IllegalArgumentException("Mod source must be a real directory: " + sourceDir);
        Path layer = layerPath(mod.id());
        if (Files.exists(layer))
            throw new IllegalStateException("Mod already installed: " + mod.id());
        // Verify every source file before staging anything.
        for (Mods.ModFile f : mod.files()) {
            Path p = contained(src, f.relativePath());
            verifyFile(p, f, "source");
        }
        Path tmp = layersDir.resolve(".tmp-" + mod.id() + "-" + UUID.randomUUID());
        try {
            for (Mods.ModFile f : mod.files()) {
                Path dst = contained(tmp, f.relativePath());
                Files.createDirectories(dst.getParent());
                Files.copy(contained(src, f.relativePath()), dst);
                verifyFile(dst, f, "staged");
            }
            writeMeta(tmp, mod);
            Files.move(tmp, layer, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | RuntimeException e) {
            deleteTreeQuietly(tmp);
            throw e;
        }
    }

    /**
     * Stage a mod from a .zip package. Entries are written by us as regular
     * files only (never links), after zip-slip / absolute / duplicate /
     * executable / bomb checks; the entry set must equal the manifest set.
     */
    public void installZip(Mods.ModManifest mod, Path zipFile) throws IOException {
        Objects.requireNonNull(mod);
        validateManifestFields(mod); // before extracting anything (T08/M07/M08)
        if (Files.isSymbolicLink(zipFile) || !Files.isRegularFile(zipFile))
            throw new IllegalArgumentException("Mod package must be a real file: " + zipFile);
        Path extract = stateDir.resolve(".extract-" + mod.id() + "-" + UUID.randomUUID());
        Files.createDirectories(extract);
        try {
            Set<String> wanted = new HashSet<>();
            Map<String, Long> wantedSize = new HashMap<>();
            mod.files().forEach(f -> {
                wanted.add(f.pathKey());
                wantedSize.put(f.pathKey(), f.sizeBytes());
            });
            Set<String> seen = new HashSet<>();
            long total = 0;
            int entries = 0;
            try (InputStream in = Files.newInputStream(zipFile);
                 ZipInputStream zip = new ZipInputStream(in)) {
                ZipEntry e;
                while ((e = zip.getNextEntry()) != null) {
                    if (++entries > MAX_PACKAGE_ENTRIES)
                        throw new IllegalArgumentException("Mod package has too many entries");
                    String name = e.getName().replace('\\', '/');
                    if (e.isDirectory()) continue;
                    // Reuse core path+extension validation via a probe ModFile.
                    new Mods.ModFile(name, 0, "0".repeat(64));
                    String key = name.toLowerCase(Locale.ROOT);
                    if (!seen.add(key))
                        throw new IllegalArgumentException(
                                "Duplicate (case-insensitive) entry in package: " + name);
                    if (!wanted.contains(key))
                        throw new IllegalArgumentException(
                                "Package contains file not in manifest: " + name);
                    Path dst = contained(extract, name);
                    Files.createDirectories(dst.getParent());
                    // Bounded copy: an entry may never exceed its manifest
                    // size (zip-bomb entries are cut off while inflating).
                    long limit = wantedSize.get(key);
                    long written = 0;
                    try (var out = Files.newOutputStream(dst)) {
                        byte[] buf = new byte[64 * 1024];
                        int n;
                        while ((n = zip.read(buf)) > 0) {
                            written += n;
                            if (written > limit)
                                throw new IllegalArgumentException(
                                        "Package entry larger than manifest: " + name);
                            out.write(buf, 0, n);
                        }
                    }
                    total += written;
                    if (total > MAX_PACKAGE_BYTES)
                        throw new IllegalArgumentException("Mod package exceeds size cap");
                }
            }
            if (!seen.equals(wanted))
                throw new IllegalArgumentException(
                        "Package is missing manifest files: " + diff(wanted, seen));
            install(mod, extract);
        } finally {
            deleteTreeQuietly(extract);
        }
    }

    // ---- enable / disable / purge --------------------------------------

    public void enable(String modId) throws IOException {
        validateModId(modId);
        Mods.ModManifest mod = manifest(modId);
        verifyLayer(modId); // catch post-install tampering before use
        List<String> active = new ArrayList<>(enabled());
        if (active.contains(modId)) return;
        for (String dep : mod.dependencies())
            if (!active.contains(dep))
                throw new IllegalStateException(
                        modId + " needs " + dep + " enabled first");
        List<Mods.ModManifest> candidate = new ArrayList<>();
        for (String id : active) candidate.add(manifest(id));
        candidate.add(mod);
        for (Mods.Conflict c : Mods.detectConflicts(candidate))
            if (c.kind() == Mods.ConflictKind.DECLARED_INCOMPATIBLE
                    || c.kind() == Mods.ConflictKind.DEPENDENCY_CYCLE)
                throw new IllegalStateException("Cannot enable " + modId + ": " + c.detail());
        active.add(modId);
        writeActive(active);
    }

    public void disable(String modId) throws IOException {
        validateModId(modId);
        List<String> active = new ArrayList<>(enabled());
        for (String id : active)
            if (!id.equals(modId) && manifest(id).dependencies().contains(modId))
                throw new IllegalStateException(
                        "Cannot disable " + modId + ": " + id + " depends on it");
        if (active.remove(modId)) writeActive(active);
    }

    /** Remove the layer entirely. Vanilla files were never modified. */
    public void purge(String modId) throws IOException {
        validateModId(modId); // T09: "../victim" rejected before any delete
        disable(modId);
        Path layer = layerPath(modId);
        if (!Files.isDirectory(layer) || Files.isSymbolicLink(layer))
            throw new IllegalStateException("Mod not installed: " + modId);
        deleteTree(layer);
    }

    // ---- queries ---------------------------------------------------------

    public List<String> installed() throws IOException {
        try (Stream<Path> s = Files.list(layersDir)) {
            return s.filter(p -> Files.isDirectory(p) && !Files.isSymbolicLink(p))
                    .map(p -> p.getFileName().toString())
                    .filter(ModLayerStore::isValidModId)
                    .sorted().toList();
        }
    }

    /** Enabled mod ids in load order (dependencies first, later wins files). */
    public List<String> enabled() throws IOException {
        if (!Files.isRegularFile(activeFile)) return List.of();
        List<String> ids = Files.readAllLines(activeFile, StandardCharsets.UTF_8).stream()
                .map(String::trim).filter(l -> !l.isEmpty()).toList();
        List<Mods.ModManifest> mods = new ArrayList<>();
        for (String id : ids) mods.add(manifest(id));
        return Mods.loadOrder(mods).stream().map(Mods.ModManifest::id).toList();
    }

    public Mods.ModManifest manifest(String modId) throws IOException {
        Path layer = layerPath(modId); // T10: "../outside" rejected before read
        Path meta = layer.resolve("layer.meta");
        if (Files.isSymbolicLink(layer) || !Files.isRegularFile(meta)
                || Files.isSymbolicLink(meta))
            throw new IllegalStateException("Mod not installed: " + modId);
        Map<String, List<String>> kv = new LinkedHashMap<>();
        for (String line : Files.readAllLines(meta, StandardCharsets.UTF_8)) {
            int eq = line.indexOf('=');
            if (eq <= 0) throw malformed(modId, "bad line");
            String key = line.substring(0, eq);
            if (!Set.of("id", "name", "version", "game", "loadOrder",
                    "dep", "conflict", "file").contains(key))
                throw malformed(modId, "unknown key " + key);
            kv.computeIfAbsent(key, k -> new ArrayList<>())
                    .add(line.substring(eq + 1));
        }
        try {
            List<Mods.ModFile> files = new ArrayList<>();
            for (String f : kv.getOrDefault("file", List.of())) {
                String[] parts = f.split(" ");
                if (parts.length != 3) throw malformed(modId, "bad file line");
                files.add(new Mods.ModFile(unb64(parts[0]),
                        Long.parseLong(parts[1]), parts[2]));
            }
            Mods.ModManifest mod = new Mods.ModManifest(
                    required(kv, "id", modId), unb64(required(kv, "name", modId)),
                    required(kv, "version", modId), required(kv, "game", modId),
                    files, Integer.parseInt(required(kv, "loadOrder", modId)),
                    kv.getOrDefault("dep", List.of()),
                    kv.getOrDefault("conflict", List.of()));
            if (!mod.id().equals(modId))
                throw malformed(modId, "id mismatch: " + mod.id());
            // Re-validate raw fields: a planted layer.meta gets no more
            // trust than a manifest handed to install (M07/M08 on read).
            validateManifestFields(mod);
            return mod;
        } catch (IllegalStateException e) {
            throw e;
        } catch (RuntimeException e) { // bad b64/number/id: clean rejection
            throw malformed(modId, String.valueOf(e.getMessage()));
        }
    }

    private static IllegalStateException malformed(String modId, String why) {
        return new IllegalStateException(
                "Malformed layer.meta for " + modId + ": " + why);
    }

    private static String required(Map<String, List<String>> kv, String key,
                                   String modId) {
        List<String> v = kv.get(key);
        if (v == null || v.size() != 1) throw malformed(modId, "key " + key);
        return v.get(0);
    }

    /** Re-hash a staged layer; any tamper/symlink/missing file is an error. */
    public void verifyLayer(String modId) throws IOException {
        Mods.ModManifest mod = manifest(modId);
        Path layer = layerPath(modId);
        for (Mods.ModFile f : mod.files())
            verifyFile(contained(layer, f.relativePath()), f, "layer " + modId);
        // No extra files may hide in the layer.
        Set<String> expected = new HashSet<>();
        mod.files().forEach(f -> expected.add(f.pathKey()));
        expected.add("layer.meta");
        try (Stream<Path> s = Files.walk(layer)) {
            for (Path p : s.toList()) {
                if (p.equals(layer)) continue;
                String rel = layer.relativize(p).toString().replace('\\', '/');
                if (Files.isSymbolicLink(p))
                    throw new IllegalStateException(
                            "Symlink in layer " + modId + ": " + rel);
                if (Files.isRegularFile(p)
                        && !expected.contains(rel.toLowerCase(Locale.ROOT)))
                    throw new IllegalStateException(
                            "Unexpected file in layer " + modId + ": " + rel);
            }
        }
    }

    public enum Source { VANILLA, MOD }
    public record Resolution(Source source, String modId, Path file) {}

    /**
     * Effective file for a game-relative path: the latest-loading enabled
     * mod providing it (case-insensitive), else the vanilla file, else null.
     */
    public Resolution resolve(String relativePath) throws IOException {
        // Probe validates shape/extension exactly like a manifest path.
        String key = new Mods.ModFile(relativePath, 0, "0".repeat(64)).pathKey();
        Resolution winner = null;
        for (String id : enabled()) { // load order; later overwrites winner
            for (Mods.ModFile f : manifest(id).files())
                if (f.pathKey().equals(key))
                    winner = new Resolution(Source.MOD, id,
                            contained(layerPath(id), f.relativePath()));
        }
        if (winner != null) return winner;
        Path vanilla = contained(gameDir, relativePath);
        if (Files.isRegularFile(vanilla) && !Files.isSymbolicLink(vanilla))
            return new Resolution(Source.VANILLA, null, vanilla);
        // Windows semantics: vanilla file may differ only by case.
        Path parent = vanilla.getParent();
        if (parent != null && Files.isDirectory(parent) && !Files.isSymbolicLink(parent)) {
            try (Stream<Path> s = Files.list(parent)) {
                for (Path p : s.toList())
                    if (p.getFileName().toString().equalsIgnoreCase(
                            vanilla.getFileName().toString())
                            && Files.isRegularFile(p) && !Files.isSymbolicLink(p))
                        return new Resolution(Source.VANILLA, null, p);
            }
        }
        return null;
    }

    /**
     * Materialize the upper (mod) layer into {@code viewDir}: only winning
     * mod files, plus VIEW-MANIFEST.txt naming each file's source mod.
     * Transactional: built in a sibling temp dir and swapped in; a failure
     * leaves the previous view intact. The container mounts this over the
     * untouched game folder.
     */
    public void materializeUpper(Path viewDir) throws IOException {
        Path view = viewDir.toAbsolutePath().normalize();
        if (view.startsWith(gameDir) || view.startsWith(stateDir)
                || gameDir.startsWith(view) || Files.isSymbolicLink(view))
            throw new IllegalArgumentException(
                    "viewDir must be outside game/state dirs and not a symlink: " + viewDir);
        Map<String, Resolution> winners = new TreeMap<>();
        Map<String, String> displayPath = new TreeMap<>();
        for (String id : enabled()) {
            verifyLayer(id);
            for (Mods.ModFile f : manifest(id).files()) {
                winners.put(f.pathKey(), new Resolution(Source.MOD, id,
                        contained(layerPath(id), f.relativePath())));
                displayPath.put(f.pathKey(), f.relativePath());
            }
        }
        Path parent = view.getParent();
        Files.createDirectories(parent);
        Path tmp = parent.resolve(".view-tmp-" + UUID.randomUUID());
        Path trash = parent.resolve(".view-old-" + UUID.randomUUID());
        try {
            Files.createDirectories(tmp);
            StringBuilder manifestText = new StringBuilder();
            for (Map.Entry<String, Resolution> e : winners.entrySet()) {
                // Canonical lowercase view path: one file per pathKey,
                // regardless of the winning mod's casing.
                Path dst = contained(tmp, e.getKey());
                Files.createDirectories(dst.getParent());
                Files.copy(e.getValue().file(), dst);
                manifestText.append(displayPath.get(e.getKey()))
                        .append(" <- ").append(e.getValue().modId()).append('\n');
            }
            Files.write(tmp.resolve("VIEW-MANIFEST.txt"), manifestText.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (materializeFailureHook != null) materializeFailureHook.run();
            if (Files.exists(view)) Files.move(view, trash);
            try {
                Files.move(tmp, view);
            } catch (IOException swapFailure) {
                if (Files.exists(trash) && !Files.exists(view))
                    Files.move(trash, view); // restore previous view
                throw swapFailure;
            }
            deleteTreeQuietly(trash);
        } catch (IOException | RuntimeException e) {
            deleteTreeQuietly(tmp);
            throw e;
        }
    }

    // ---- internals -------------------------------------------------------

    private void writeActive(List<String> ids) throws IOException {
        ids.forEach(ModLayerStore::validateModId);
        Path tmp = stateDir.resolve(".active-" + UUID.randomUUID());
        Files.write(tmp, ids, StandardCharsets.UTF_8);
        Files.move(tmp, activeFile, StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
    }

    private void writeMeta(Path layer, Mods.ModManifest mod) throws IOException {
        validateManifestFields(mod); // last gate before raw serialization
        List<String> lines = new ArrayList<>();
        lines.add("id=" + mod.id());
        lines.add("name=" + b64(mod.name()));
        lines.add("version=" + mod.version());
        lines.add("game=" + mod.targetGameId());
        lines.add("loadOrder=" + mod.loadOrder());
        mod.dependencies().forEach(d -> lines.add("dep=" + d));
        mod.conflictsWith().forEach(c -> lines.add("conflict=" + c));
        mod.files().forEach(f -> lines.add("file=" + b64(f.relativePath())
                + " " + f.sizeBytes() + " " + f.sha256()));
        Files.write(layer.resolve("layer.meta"), lines, StandardCharsets.UTF_8);
    }

    private static String b64(String s) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }
    private static String unb64(String s) {
        return new String(Base64.getUrlDecoder().decode(s), StandardCharsets.UTF_8);
    }
    private static Set<String> diff(Set<String> a, Set<String> b) {
        Set<String> d = new TreeSet<>(a); d.removeAll(b); return d;
    }

    /** Resolve rel under root, refusing symlink components and escapes. */
    static Path contained(Path root, String rel) throws IOException {
        Path p = root.resolve(rel.replace('\\', '/')).normalize();
        if (!p.startsWith(root.normalize()))
            throw new IllegalArgumentException("Path escapes its root: " + rel);
        Path cur = root.normalize();
        for (Path seg : cur.relativize(p)) {
            cur = cur.resolve(seg);
            if (Files.isSymbolicLink(cur))
                throw new IllegalArgumentException("Symlink in path refused: " + rel);
        }
        return p;
    }

    static void verifyFile(Path p, Mods.ModFile f, String where) throws IOException {
        if (Files.isSymbolicLink(p) || !Files.isRegularFile(p))
            throw new IllegalArgumentException(
                    "Mod file missing or not a regular file (" + where + "): "
                    + f.relativePath());
        if (Files.size(p) != f.sizeBytes())
            throw new IllegalArgumentException(
                    "Mod file size mismatch (" + where + "): " + f.relativePath());
        if (!sha256(p).equals(f.sha256()))
            throw new IllegalArgumentException(
                    "Mod file SHA-256 mismatch (" + where + "): " + f.relativePath());
    }

    public static String sha256(Path p) throws IOException {
        MessageDigest md;
        try { md = MessageDigest.getInstance("SHA-256"); }
        catch (Exception e) { throw new IllegalStateException(e); }
        try (InputStream in = Files.newInputStream(p)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        return HexFormat.of().formatHex(md.digest());
    }

    static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (Stream<Path> s = Files.walk(root)) {
            for (Path p : s.sorted(Comparator.reverseOrder()).toList())
                Files.deleteIfExists(p); // deletes links themselves, never targets
        }
    }
    static void deleteTreeQuietly(Path root) {
        try { deleteTree(root); } catch (IOException ignored) {}
    }
}
