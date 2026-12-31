package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reversible mods: staging, conflict detection, load order, rollback/purge
 * plans. Plan-only logic — this class never touches the filesystem; the
 * Android layer executes a plan it can show the user first.
 *
 * <p>Safety contract: <b>data files only</b>. A mod file must have an
 * allowlisted data extension; executable-shaped files (.exe, .dll, .so,
 * .bat, .sh, .jar, scripts, installers, …) are rejected by name, as are
 * absolute paths and {@code ..} traversal. Every mod installs into staging
 * first and records what it overwrote, so rollback restores the exact
 * previous state and purge removes only files the mod itself added.
 */
public final class Mods {
    private Mods() {}

    private static final Pattern ID_PATTERN = Pattern.compile("[a-z0-9][a-z0-9._-]{0,63}");
    private static final Pattern SHA256_PATTERN = Pattern.compile("[0-9a-f]{64}");
    private static final Set<String> DATA_EXTENSIONS = Set.of(
            "pak", "dat", "bin", "txt", "md", "json", "xml", "ini", "cfg", "toml",
            "yaml", "yml", "csv", "png", "jpg", "jpeg", "webp", "bmp", "dds", "tga",
            "ogg", "wav", "mp3", "flac", "fnt", "ttf", "otf", "mesh", "tex", "map",
            "sav", "esp", "esm", "bsa", "ba2", "wad", "pk3", "utx", "uax", "umx");
    /** Named explicitly so the rejection message can say why. */
    private static final Set<String> EXECUTABLE_EXTENSIONS = Set.of(
            "exe", "dll", "so", "dylib", "bat", "cmd", "sh", "bash", "ps1", "msi",
            "com", "scr", "jar", "class", "js", "mjs", "py", "lua", "rb", "pl",
            "php", "vbs", "wsf", "apk", "elf", "sys", "drv", "ocx", "cpl", "hta");

    /** One data file a mod provides. Path is relative to the game folder. */
    public record ModFile(String relativePath, long sizeBytes, String sha256) {
        public ModFile {
            validateRelativePath(relativePath);
            if (sizeBytes < 0) throw new IllegalArgumentException("sizeBytes must be >= 0");
            if (sha256 == null || !SHA256_PATTERN.matcher(sha256).matches())
                throw new IllegalArgumentException(
                        "sha256 must be 64 lowercase hex chars for " + relativePath);
        }
        /** Case-insensitive key: Windows game folders treat paths that way. */
        public String pathKey() { return relativePath.toLowerCase(Locale.ROOT); }
    }

    static void validateRelativePath(String path) {
        if (path == null || path.isBlank() || path.length() > 512)
            throw new IllegalArgumentException("Mod file path must be 1..512 chars");
        String normalized = path.replace('\\', '/');
        if (normalized.startsWith("/") || normalized.matches("^[A-Za-z]:/.*"))
            throw new IllegalArgumentException("Mod file path must be relative: " + path);
        for (String segment : normalized.split("/")) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals(".."))
                throw new IllegalArgumentException(
                        "Mod file path must not contain empty/./.. segments: " + path);
        }
        String name = normalized.substring(normalized.lastIndexOf('/') + 1);
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1)
            throw new IllegalArgumentException(
                    "Mod files need a data-file extension: " + path);
        String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (EXECUTABLE_EXTENSIONS.contains(ext))
            throw new IllegalArgumentException(
                    "Executable mod files are not allowed (." + ext + "): " + path
                    + ". Mods are data files only.");
        if (!DATA_EXTENSIONS.contains(ext))
            throw new IllegalArgumentException(
                    "Mod file extension ." + ext + " is not an allowed data type: " + path);
    }

    /**
     * @param loadOrder higher loads later and wins file conflicts
     * @param dependencies mod ids that must load before this one
     * @param conflictsWith mod ids the author declares incompatible
     */
    public record ModManifest(String id, String name, String version, String targetGameId,
                              List<ModFile> files, int loadOrder,
                              List<String> dependencies, List<String> conflictsWith) {
        public ModManifest {
            if (id == null || !ID_PATTERN.matcher(id).matches())
                throw new IllegalArgumentException("Invalid mod id: " + id);
            if (name == null || name.isBlank() || name.length() > 120)
                throw new IllegalArgumentException("Mod name must be 1..120 chars");
            if (version == null || version.isBlank() || version.length() > 32)
                throw new IllegalArgumentException("Mod version must be 1..32 chars");
            if (targetGameId == null || !ID_PATTERN.matcher(targetGameId).matches())
                throw new IllegalArgumentException("Invalid targetGameId: " + targetGameId);
            Objects.requireNonNull(files, "files");
            if (files.isEmpty()) throw new IllegalArgumentException("A mod needs at least one file");
            if (files.size() > 10_000) throw new IllegalArgumentException("A mod may have at most 10000 files");
            Set<String> seen = new HashSet<>();
            for (ModFile f : files)
                if (!seen.add(f.pathKey()))
                    throw new IllegalArgumentException(
                            "Duplicate file in mod " + id + ": " + f.relativePath());
            files = List.copyOf(files);
            dependencies = dependencies == null ? List.of() : List.copyOf(dependencies);
            conflictsWith = conflictsWith == null ? List.of() : List.copyOf(conflictsWith);
            if (dependencies.contains(id))
                throw new IllegalArgumentException("Mod cannot depend on itself: " + id);
        }

        public long totalSizeBytes() {
            return files.stream().mapToLong(ModFile::sizeBytes).sum();
        }
    }

    public enum ConflictKind { SAME_FILE, DECLARED_INCOMPATIBLE, MISSING_DEPENDENCY, DEPENDENCY_CYCLE }

    /** @param winnerModId for SAME_FILE, the later-loading mod that wins; else null */
    public record Conflict(ConflictKind kind, String modId, String otherModId,
                           String detail, String winnerModId) {}

    /**
     * All conflicts among a set of mods for one game: same-file overlaps
     * (with the load-order winner named), declared incompatibilities,
     * missing dependencies, and dependency cycles.
     */
    public static List<Conflict> detectConflicts(List<ModManifest> mods) {
        Objects.requireNonNull(mods, "mods");
        List<Conflict> out = new ArrayList<>();
        Map<String, ModManifest> byId = new LinkedHashMap<>();
        for (ModManifest m : mods)
            if (byId.putIfAbsent(m.id(), m) != null)
                throw new IllegalArgumentException("Duplicate mod id: " + m.id());

        Map<String, List<ModManifest>> fileOwners = new HashMap<>();
        for (ModManifest m : mods)
            for (ModFile f : m.files())
                fileOwners.computeIfAbsent(f.pathKey(), k -> new ArrayList<>()).add(m);
        fileOwners.forEach((path, owners) -> {
            if (owners.size() > 1) {
                ModManifest winner = owners.stream()
                        .max(Comparator.comparingInt(ModManifest::loadOrder)
                                .thenComparing(ModManifest::id))
                        .orElseThrow();
                for (ModManifest owner : owners)
                    if (!owner.id().equals(winner.id()))
                        out.add(new Conflict(ConflictKind.SAME_FILE, owner.id(), winner.id(),
                                "Both provide " + path + "; " + winner.id()
                                + " loads later and wins.", winner.id()));
            }
        });

        Set<String> declaredPairs = new HashSet<>();
        for (ModManifest m : mods) {
            for (String dep : m.dependencies())
                if (!byId.containsKey(dep))
                    out.add(new Conflict(ConflictKind.MISSING_DEPENDENCY, m.id(), dep,
                            m.id() + " needs " + dep + ", which is not installed.", null));
            for (String other : m.conflictsWith()) {
                if (!byId.containsKey(other)) continue;
                // One-sided declaration counts; report each pair once.
                String pair = m.id().compareTo(other) < 0
                        ? m.id() + "|" + other : other + "|" + m.id();
                if (declaredPairs.add(pair))
                    out.add(new Conflict(ConflictKind.DECLARED_INCOMPATIBLE, m.id(), other,
                            m.id() + " declares itself incompatible with " + other + ".", null));
            }
        }
        if (hasCycle(byId))
            out.add(new Conflict(ConflictKind.DEPENDENCY_CYCLE, "", "",
                    "Mod dependencies form a cycle; no load order can satisfy them.", null));
        return List.copyOf(out);
    }

    private static boolean hasCycle(Map<String, ModManifest> byId) {
        Map<String, Integer> state = new HashMap<>(); // 0=unvisited 1=in-stack 2=done
        for (String id : byId.keySet())
            if (visit(id, byId, state)) return true;
        return false;
    }

    private static boolean visit(String id, Map<String, ModManifest> byId,
                                 Map<String, Integer> state) {
        int s = state.getOrDefault(id, 0);
        if (s == 1) return true;
        if (s == 2) return false;
        state.put(id, 1);
        ModManifest m = byId.get(id);
        if (m != null)
            for (String dep : m.dependencies())
                if (byId.containsKey(dep) && visit(dep, byId, state)) return true;
        state.put(id, 2);
        return false;
    }

    /**
     * Load order: dependencies first, then ascending loadOrder, then id.
     * Throws on missing dependency or cycle — never guesses an order.
     */
    public static List<ModManifest> loadOrder(List<ModManifest> mods) {
        List<Conflict> blockers = detectConflicts(mods).stream()
                .filter(c -> c.kind() == ConflictKind.MISSING_DEPENDENCY
                        || c.kind() == ConflictKind.DEPENDENCY_CYCLE)
                .toList();
        if (!blockers.isEmpty())
            throw new IllegalArgumentException("Cannot order mods: " + blockers.get(0).detail());
        Map<String, ModManifest> byId = new LinkedHashMap<>();
        mods.forEach(m -> byId.put(m.id(), m));
        List<ModManifest> sorted = new ArrayList<>(mods);
        sorted.sort(Comparator.comparingInt(ModManifest::loadOrder).thenComparing(ModManifest::id));
        List<ModManifest> out = new ArrayList<>();
        Set<String> placed = new HashSet<>();
        // Stable topological pass: repeatedly place mods whose deps are placed.
        boolean progress = true;
        while (out.size() < sorted.size() && progress) {
            progress = false;
            for (ModManifest m : sorted) {
                if (!placed.contains(m.id()) && placed.containsAll(m.dependencies())) {
                    out.add(m);
                    placed.add(m.id());
                    progress = true;
                }
            }
        }
        if (out.size() != sorted.size())
            throw new IllegalArgumentException("Cannot order mods: dependency cycle.");
        return List.copyOf(out);
    }

    public enum PlanOpKind {
        STAGE_FILE, BACKUP_EXISTING, INSTALL_FILE,
        RESTORE_BACKUP, DELETE_ADDED_FILE, DELETE_STAGING, DELETE_MOD_METADATA
    }

    public record PlanOp(PlanOpKind kind, String relativePath, String detail) {}

    /**
     * Install plan: stage everything first, back up any game file that will
     * be overwritten, then install. {@code existingGameFiles} is the set of
     * relative paths already in the game folder (case-insensitive match).
     */
    public static List<PlanOp> installPlan(ModManifest mod, Set<String> existingGameFiles) {
        Objects.requireNonNull(mod, "mod");
        Objects.requireNonNull(existingGameFiles, "existingGameFiles");
        Set<String> existing = new HashSet<>();
        existingGameFiles.forEach(p -> existing.add(p.replace('\\', '/').toLowerCase(Locale.ROOT)));
        String staging = "staging/" + mod.id() + "-" + mod.version();
        List<PlanOp> ops = new ArrayList<>();
        for (ModFile f : mod.files())
            ops.add(new PlanOp(PlanOpKind.STAGE_FILE, f.relativePath(),
                    "Copy to " + staging + " and verify SHA-256 " + f.sha256()));
        for (ModFile f : mod.files())
            if (existing.contains(f.pathKey()))
                ops.add(new PlanOp(PlanOpKind.BACKUP_EXISTING, f.relativePath(),
                        "Back up the game's original file before overwriting."));
        for (ModFile f : mod.files())
            ops.add(new PlanOp(PlanOpKind.INSTALL_FILE, f.relativePath(),
                    "Install staged file into the game folder."));
        return List.copyOf(ops);
    }

    /**
     * Rollback plan for an installed mod: restore every backed-up original,
     * delete every file the mod added, then clear staging. Only paths in
     * the manifest are ever touched.
     *
     * @param backedUpPaths manifest paths that overwrote a game original
     */
    public static List<PlanOp> rollbackPlan(ModManifest mod, Set<String> backedUpPaths) {
        Objects.requireNonNull(mod, "mod");
        Objects.requireNonNull(backedUpPaths, "backedUpPaths");
        Set<String> backedUp = new HashSet<>();
        backedUpPaths.forEach(p -> backedUp.add(p.replace('\\', '/').toLowerCase(Locale.ROOT)));
        Set<String> manifestPaths = new HashSet<>();
        mod.files().forEach(f -> manifestPaths.add(f.pathKey()));
        for (String p : backedUp)
            if (!manifestPaths.contains(p))
                throw new IllegalArgumentException(
                        "Backup path is not part of mod " + mod.id() + ": " + p);
        List<PlanOp> ops = new ArrayList<>();
        for (ModFile f : mod.files()) {
            if (backedUp.contains(f.pathKey()))
                ops.add(new PlanOp(PlanOpKind.RESTORE_BACKUP, f.relativePath(),
                        "Restore the game's original file from backup."));
            else
                ops.add(new PlanOp(PlanOpKind.DELETE_ADDED_FILE, f.relativePath(),
                        "Remove file this mod added."));
        }
        ops.add(new PlanOp(PlanOpKind.DELETE_STAGING, "staging/" + mod.id() + "-" + mod.version(),
                "Remove staged copies."));
        return List.copyOf(ops);
    }

    /** Purge = rollback + remove mod metadata. Game originals are restored, never deleted. */
    public static List<PlanOp> purgePlan(ModManifest mod, Set<String> backedUpPaths) {
        List<PlanOp> ops = new ArrayList<>(rollbackPlan(mod, backedUpPaths));
        ops.add(new PlanOp(PlanOpKind.DELETE_MOD_METADATA, "mods/" + mod.id() + ".json",
                "Remove mod record after files are restored."));
        return List.copyOf(ops);
    }
}
