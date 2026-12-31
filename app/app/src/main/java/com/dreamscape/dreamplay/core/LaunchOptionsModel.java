package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Per-game launch-options safety model (staging JVM only).
 *
 * Safety shape, by construction:
 *  - Arguments are an argv array (List<String> / String[]), never a shell
 *    string. There is deliberately no method that joins arguments into a
 *    command line. Shell metacharacters are rejected in every argument.
 *  - Environment overrides are allowlist-only. LD_PRELOAD-style dangerous
 *    keys are denied in Simple mode; in Pro mode they require an explicit
 *    warning confirmation. Unknown keys are denied in both modes.
 *  - Working directory is a constrained choice (game dir, container dir, or
 *    a strict relative subdir of one of them); traversal is rejected.
 *  - Presets (Default/Safe/Performance) are Simple-selectable; custom edits
 *    are Pro-only.
 *  - Import parses into an unapplied preview only. Imported options are
 *    never auto-applied; applying is a separate explicit step.
 *
 * No Android APIs, no network, no credentials, no process execution, no
 * filesystem access: pre-launch checks consume caller-supplied facts.
 * Landing note: string-level path checks here do not resolve symlinks; a
 * real launcher must canonicalize against the filesystem before use.
 */
public final class LaunchOptionsModel {

    private LaunchOptionsModel() {}

    // ---- caps ----
    public static final int MAX_ARGS = 64;
    public static final int MAX_ARG_LENGTH = 512;
    public static final int MAX_ARGS_TOTAL_LENGTH = 4096;
    public static final int MAX_ENV_ENTRIES = 32;
    public static final int MAX_ENV_VALUE_LENGTH = 256;
    public static final int MAX_SUBDIR_LENGTH = 256;
    public static final int MAX_SUBDIR_DEPTH = 8;
    public static final int MAX_GAMES = 512;
    public static final int MAX_IMPORT_LENGTH = 16384;
    public static final int MAX_IMPORT_LINES = 220;
    public static final int MAX_IMPORT_LINE_LENGTH = 1024;
    public static final long MIN_FREE_DISK_BYTES = 256L * 1024L * 1024L;
    public static final int EXPORT_VERSION = 1;

    public enum Mode { SIMPLE, PRO }
    public enum Preset { DEFAULT, SAFE, PERFORMANCE, CUSTOM }
    public enum WorkDirKind { GAME, CONTAINER, GAME_SUBDIR, CONTAINER_SUBDIR }
    public enum EnvClass { ALLOWED, DANGEROUS, UNKNOWN }

    // ---- environment allowlist (game-tuning keys only) ----
    private static final Set<String> ENV_ALLOWLIST = Set.of(
            "DXVK_HUD", "DXVK_ASYNC", "DXVK_FRAME_RATE",
            "MANGOHUD", "MANGOHUD_CONFIG",
            "WINEDEBUG", "WINEFSYNC", "WINEESYNC",
            "VKD3D_FEATURE_LEVEL", "VKD3D_CONFIG",
            "MESA_SHADER_CACHE_DISABLE", "__GL_THREADED_OPTIMIZATIONS",
            "SDL_AUDIODRIVER", "SDL_VIDEODRIVER",
            "LANG", "LC_ALL", "TZ");

    // ---- dangerous keys: loader / interpreter / session hijack surface ----
    private static final Set<String> ENV_DANGEROUS = Set.of(
            "PATH", "HOME", "USER", "SHELL", "IFS", "ENV", "BASH_ENV", "SHELLOPTS",
            "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS",
            "NODE_OPTIONS", "PYTHONSTARTUP", "PYTHONPATH", "RUBYOPT",
            "PERL5OPT", "PERL5LIB", "GLIBC_TUNABLES",
            "WINEPREFIX", "WINEDLLPATH", "WINEPATH",
            "DISPLAY", "XAUTHORITY", "DBUS_SESSION_BUS_ADDRESS",
            "HOSTALIASES", "RESOLV_HOST_CONF", "TZDIR");
    private static final List<String> ENV_DANGEROUS_PREFIXES = List.of("LD_", "DYLD_");

    public static EnvClass classifyEnvKey(String key) {
        if (key == null) return EnvClass.UNKNOWN;
        if (ENV_ALLOWLIST.contains(key)) return EnvClass.ALLOWED;
        if (ENV_DANGEROUS.contains(key)) return EnvClass.DANGEROUS;
        for (String p : ENV_DANGEROUS_PREFIXES) {
            if (key.startsWith(p)) return EnvClass.DANGEROUS;
        }
        return EnvClass.UNKNOWN;
    }

    // ---- value types ----

    public record WorkDir(WorkDirKind kind, String subdir) {
        public static WorkDir game() { return new WorkDir(WorkDirKind.GAME, null); }
        public static WorkDir container() { return new WorkDir(WorkDirKind.CONTAINER, null); }
        public static WorkDir gameSubdir(String s) { return new WorkDir(WorkDirKind.GAME_SUBDIR, s); }
        public static WorkDir containerSubdir(String s) { return new WorkDir(WorkDirKind.CONTAINER_SUBDIR, s); }
        boolean isSubdir() {
            return kind == WorkDirKind.GAME_SUBDIR || kind == WorkDirKind.CONTAINER_SUBDIR;
        }
    }

    /**
     * Immutable launch options for one game. {@code arguments} are extra argv
     * entries appended after the fixed executable chosen by the launcher;
     * the executable itself is never part of user options.
     */
    public record LaunchOptions(Preset preset, List<String> arguments,
                                Map<String, String> env, WorkDir workDir) {
        public LaunchOptions {
            Objects.requireNonNull(preset, "preset");
            Objects.requireNonNull(workDir, "workDir");
            arguments = arguments == null
                    ? List.of()
                    : Collections.unmodifiableList(new ArrayList<>(arguments));
            env = env == null
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(env));
        }

        /** Defensive-copy argv array. This is the only argument export shape. */
        public String[] argv() {
            return arguments.toArray(new String[0]);
        }

        public boolean hasDangerousEnv() {
            for (String k : env.keySet()) {
                if (classifyEnvKey(k) == EnvClass.DANGEROUS) return true;
            }
            return false;
        }
    }

    public record Validation(List<String> errors, List<String> warnings) {
        public Validation {
            errors = List.copyOf(errors);
            warnings = List.copyOf(warnings);
        }
        public boolean isValid() { return errors.isEmpty(); }
        static Validation ok() { return new Validation(List.of(), List.of()); }
        static Validation error(String code) { return new Validation(List.of(code), List.of()); }
    }

    // ---- presets (Simple-selectable; no game-specific flags assumed) ----

    public static LaunchOptions presetOptions(Preset preset) {
        switch (preset) {
            case DEFAULT:
                return new LaunchOptions(Preset.DEFAULT, List.of(), Map.of(), WorkDir.game());
            case SAFE:
                return new LaunchOptions(Preset.SAFE, List.of(),
                        Map.of("DXVK_HUD", "0", "WINEDEBUG", "-all"), WorkDir.game());
            case PERFORMANCE:
                return new LaunchOptions(Preset.PERFORMANCE, List.of(),
                        Map.of("WINEFSYNC", "1", "DXVK_ASYNC", "1",
                               "__GL_THREADED_OPTIMIZATIONS", "1", "MANGOHUD", "0"),
                        WorkDir.game());
            default:
                throw new IllegalArgumentException("CUSTOM is not a selectable preset");
        }
    }

    // ---- validation ----

    private static final String ARG_METACHARS = ";|&`$<>(){}[]*?!~#\"'\\";
    private static final String ENV_VALUE_ALLOWED_EXTRA = ".,:=/+@%-_";

    public static boolean isValidGameId(String gameId) {
        if (gameId == null || gameId.isEmpty() || gameId.length() > 64) return false;
        if (gameId.equals(".") || gameId.equals("..")) return false;
        for (int i = 0; i < gameId.length(); i++) {
            char c = gameId.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '.' && c != '_' && c != '-') return false;
        }
        return true;
    }

    /**
     * Validate options for a mode. {@code gameDir}/{@code containerDir} may
     * be null (syntax-only check); when given they must be sane absolute
     * bases and the working directory must resolve inside one of them.
     */
    public static Validation validate(LaunchOptions o, Mode mode, boolean dangerousConfirmed,
                                      String gameDir, String containerDir) {
        return validateInternal(o, mode, dangerousConfirmed, gameDir, containerDir, false);
    }

    private static Validation validateInternal(LaunchOptions o, Mode mode,
                                               boolean dangerousConfirmed,
                                               String gameDir, String containerDir,
                                               boolean dangerousAsWarningOnly) {
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        if (o == null) return Validation.error("OPTIONS_NULL");
        if (mode == null) return Validation.error("MODE_NULL");

        // arguments: argv entries, shell metacharacters rejected outright
        List<String> args = o.arguments();
        if (args.size() > MAX_ARGS) errors.add("TOO_MANY_ARGS:" + args.size());
        int total = 0;
        for (int i = 0; i < args.size(); i++) {
            String a = args.get(i);
            if (a == null || a.isEmpty()) { errors.add("ARG_EMPTY:" + i); continue; }
            total += a.length();
            if (a.length() > MAX_ARG_LENGTH) errors.add("ARG_TOO_LONG:" + i);
            if (!a.equals(a.strip())) errors.add("ARG_EDGE_WHITESPACE:" + i);
            for (int j = 0; j < a.length(); j++) {
                char c = a.charAt(j);
                if (c < 0x20 || c == 0x7f) { errors.add("ARG_CONTROL_CHAR:" + i); break; }
                if (ARG_METACHARS.indexOf(c) >= 0) { errors.add("ARG_SHELL_METACHAR:" + i); break; }
            }
        }
        if (total > MAX_ARGS_TOTAL_LENGTH) errors.add("ARGS_TOTAL_TOO_LONG:" + total);

        // environment: allowlist only; dangerous tier gated by mode+confirm
        Map<String, String> env = o.env();
        if (env.size() > MAX_ENV_ENTRIES) errors.add("TOO_MANY_ENV:" + env.size());
        Map<String, String> sorted = new TreeMap<>();
        for (Map.Entry<String, String> e : env.entrySet()) {
            if (e.getKey() == null) { errors.add("ENV_KEY_NULL"); continue; }
            sorted.put(e.getKey(), e.getValue());
        }
        for (Map.Entry<String, String> e : sorted.entrySet()) {
            String key = e.getKey();
            String value = e.getValue();
            if (!isValidEnvKeyFormat(key)) { errors.add("ENV_KEY_FORMAT:" + key); continue; }
            EnvClass cls = classifyEnvKey(key);
            if (cls == EnvClass.UNKNOWN) {
                errors.add("ENV_NOT_ALLOWLISTED:" + key);
            } else if (cls == EnvClass.DANGEROUS) {
                if (dangerousAsWarningOnly) {
                    warnings.add("ENV_DANGEROUS_REQUIRES_CONFIRM:" + key);
                } else if (mode == Mode.SIMPLE) {
                    errors.add("ENV_DANGEROUS_SIMPLE_DENIED:" + key);
                } else if (!dangerousConfirmed) {
                    errors.add("ENV_DANGEROUS_UNCONFIRMED:" + key);
                } else {
                    warnings.add("ENV_DANGEROUS_CONFIRMED:" + key);
                }
            }
            if (value == null || value.isEmpty()) {
                errors.add("ENV_VALUE_EMPTY:" + key);
            } else if (value.length() > MAX_ENV_VALUE_LENGTH) {
                errors.add("ENV_VALUE_TOO_LONG:" + key);
            } else {
                for (int j = 0; j < value.length(); j++) {
                    char c = value.charAt(j);
                    boolean ok = Character.isLetterOrDigit(c)
                            || ENV_VALUE_ALLOWED_EXTRA.indexOf(c) >= 0;
                    if (!ok) { errors.add("ENV_VALUE_UNSAFE_CHAR:" + key); break; }
                }
            }
        }

        // working directory: constrained choice, traversal rejected
        WorkDir wd = o.workDir();
        if (wd.kind() == null) {
            errors.add("WORKDIR_KIND_NULL");
        } else if (wd.isSubdir()) {
            String problem = subdirProblem(wd.subdir());
            if (problem != null) errors.add(problem);
        } else if (wd.subdir() != null && !wd.subdir().isEmpty()) {
            errors.add("WORKDIR_SUBDIR_UNEXPECTED");
        }
        if (gameDir != null) {
            String p = baseDirProblem(gameDir);
            if (p != null) errors.add("GAME_DIR_" + p);
        }
        if (containerDir != null) {
            String p = baseDirProblem(containerDir);
            if (p != null) errors.add("CONTAINER_DIR_" + p);
        }
        if (gameDir != null && containerDir != null && errors.isEmpty()
                && resolveWorkDir(o, gameDir, containerDir) == null) {
            errors.add("WORKDIR_UNRESOLVABLE");
        }
        return new Validation(errors, warnings);
    }

    private static boolean isValidEnvKeyFormat(String key) {
        if (key.isEmpty() || key.length() > 64) return false;
        char first = key.charAt(0);
        if (!(first >= 'A' && first <= 'Z') && first != '_') return false;
        for (int i = 1; i < key.length(); i++) {
            char c = key.charAt(i);
            if (!((c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_')) return false;
        }
        return true;
    }

    /** Strict relative subdir: no absolute, drive, home, dot or dot-dot segments. */
    private static String subdirProblem(String subdir) {
        if (subdir == null || subdir.isEmpty()) return "WORKDIR_SUBDIR_EMPTY";
        if (subdir.length() > MAX_SUBDIR_LENGTH) return "WORKDIR_SUBDIR_TOO_LONG";
        if (subdir.startsWith("/") || subdir.startsWith("~")) return "WORKDIR_SUBDIR_ABSOLUTE";
        if (subdir.indexOf('\\') >= 0 || subdir.indexOf(':') >= 0) return "WORKDIR_SUBDIR_UNSAFE_CHAR";
        String[] segments = subdir.split("/", -1);
        if (segments.length > MAX_SUBDIR_DEPTH) return "WORKDIR_SUBDIR_TOO_DEEP";
        for (String seg : segments) {
            if (seg.isEmpty()) return "WORKDIR_SUBDIR_EMPTY_SEGMENT";
            if (seg.equals("..")) return "WORKDIR_TRAVERSAL";
            if (seg.equals(".")) return "WORKDIR_SUBDIR_DOT_SEGMENT";
            for (int i = 0; i < seg.length(); i++) {
                char c = seg.charAt(i);
                if (!Character.isLetterOrDigit(c) && c != '.' && c != '_' && c != '-') {
                    return "WORKDIR_SUBDIR_UNSAFE_CHAR";
                }
            }
        }
        return null;
    }

    private static String baseDirProblem(String base) {
        if (base == null || base.isEmpty()) return "EMPTY";
        if (!base.startsWith("/")) return "NOT_ABSOLUTE";
        if (base.indexOf('\\') >= 0) return "UNSAFE_CHAR";
        for (int i = 0; i < base.length(); i++) {
            char c = base.charAt(i);
            if (c < 0x20 || c == 0x7f) return "CONTROL_CHAR";
        }
        String trimmed = stripTrailingSlash(base);
        String[] segments = trimmed.split("/", -1);
        int depth = 0;
        for (String seg : segments) {
            if (seg.isEmpty()) continue;
            if (seg.equals("..") || seg.equals(".")) return "TRAVERSAL";
            depth++;
        }
        if (depth < 2) return "TOO_BROAD";
        return null;
    }

    private static String stripTrailingSlash(String p) {
        String s = p;
        while (s.length() > 1 && s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    /**
     * Resolve the working directory inside the game/container base, or null
     * if any input is unsafe. String-level only (no symlink resolution).
     */
    public static String resolveWorkDir(LaunchOptions o, String gameDir, String containerDir) {
        if (o == null || o.workDir().kind() == null) return null;
        WorkDir wd = o.workDir();
        String base;
        switch (wd.kind()) {
            case GAME: case GAME_SUBDIR: base = gameDir; break;
            default: base = containerDir; break;
        }
        if (base == null || baseDirProblem(base) != null) return null;
        String root = stripTrailingSlash(base);
        if (!wd.isSubdir()) {
            return (wd.subdir() == null || wd.subdir().isEmpty()) ? root : null;
        }
        if (subdirProblem(wd.subdir()) != null) return null;
        String resolved = root + "/" + wd.subdir();
        // belt and braces: resolved must stay strictly under the base
        if (!resolved.startsWith(root + "/")) return null;
        return resolved;
    }

    // ---- pre-launch checks (caller-supplied facts; no FS access here) ----

    public record LaunchFacts(boolean executablePresent, boolean gameDirPresent,
                              boolean containerPresent, boolean workDirPresent,
                              boolean runtimePresent, long freeDiskBytes) {}

    public record CheckReport(List<String> failures, List<String> warnings,
                              String resolvedWorkDir) {
        public CheckReport {
            failures = List.copyOf(failures);
            warnings = List.copyOf(warnings);
        }
        public boolean canLaunch() { return failures.isEmpty(); }
    }

    public static CheckReport preLaunchCheck(LaunchOptions o, Mode mode,
                                             boolean dangerousConfirmed,
                                             String gameDir, String containerDir,
                                             LaunchFacts facts) {
        List<String> failures = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Validation v = validate(o, mode, dangerousConfirmed, gameDir, containerDir);
        for (String e : v.errors()) failures.add("OPTIONS:" + e);
        warnings.addAll(v.warnings());
        if (facts == null) {
            failures.add("FACTS_NULL");
            return new CheckReport(failures, warnings, null);
        }
        if (!facts.executablePresent()) failures.add("EXECUTABLE_MISSING");
        if (!facts.gameDirPresent()) failures.add("GAME_DIR_MISSING");
        if (!facts.containerPresent()) failures.add("CONTAINER_MISSING");
        if (!facts.workDirPresent()) failures.add("WORKDIR_MISSING");
        if (!facts.runtimePresent()) failures.add("RUNTIME_MISSING");
        if (facts.freeDiskBytes() < 0) {
            warnings.add("DISK_SPACE_UNKNOWN");
        } else if (facts.freeDiskBytes() < MIN_FREE_DISK_BYTES) {
            failures.add("DISK_SPACE_LOW");
        }
        String resolved = resolveWorkDir(o, gameDir, containerDir);
        if (resolved == null && v.isValid()) failures.add("WORKDIR_UNRESOLVABLE");
        return new CheckReport(failures, warnings, resolved);
    }

    // ---- per-game store ----

    public static final class PerGameStore {
        private final Map<String, LaunchOptions> byGame = new LinkedHashMap<>();

        public int size() { return byGame.size(); }
        public boolean has(String gameId) { return byGame.containsKey(gameId); }
        public List<String> gameIds() {
            List<String> ids = new ArrayList<>(byGame.keySet());
            Collections.sort(ids);
            return Collections.unmodifiableList(ids);
        }

        /** Stored options, or the Default preset when the game has none. */
        public LaunchOptions get(String gameId) {
            LaunchOptions o = byGame.get(gameId);
            return o != null ? o : presetOptions(Preset.DEFAULT);
        }

        public boolean remove(String gameId) { return byGame.remove(gameId) != null; }

        /** Preset selection is allowed in Simple and Pro. */
        public Validation selectPreset(String gameId, Preset preset, Mode mode) {
            if (!isValidGameId(gameId)) return Validation.error("GAME_ID_INVALID");
            if (preset == null || preset == Preset.CUSTOM) {
                return Validation.error("PRESET_NOT_SELECTABLE");
            }
            if (mode == null) return Validation.error("MODE_NULL");
            Validation cap = capCheck(gameId);
            if (!cap.isValid()) return cap;
            LaunchOptions o = presetOptions(preset);
            Validation v = validate(o, mode, false, null, null);
            if (!v.isValid()) return v;
            byGame.put(gameId, o);
            return v;
        }

        /** Custom edits are Pro-only; Simple must use presets. */
        public Validation editCustom(String gameId, LaunchOptions options, Mode mode,
                                     boolean dangerousConfirmed,
                                     String gameDir, String containerDir) {
            if (!isValidGameId(gameId)) return Validation.error("GAME_ID_INVALID");
            if (mode == Mode.SIMPLE) return Validation.error("SIMPLE_CUSTOM_EDIT_FORBIDDEN");
            if (options == null) return Validation.error("OPTIONS_NULL");
            if (options.preset() != Preset.CUSTOM) {
                return Validation.error("CUSTOM_EDIT_REQUIRES_CUSTOM_PRESET");
            }
            Validation cap = capCheck(gameId);
            if (!cap.isValid()) return cap;
            Validation v = validate(options, mode, dangerousConfirmed, gameDir, containerDir);
            if (!v.isValid()) return v;
            byGame.put(gameId, options);
            return v;
        }

        /**
         * The only way imported options enter the store: an explicit apply
         * of a preview, re-validated under the current mode/confirmation.
         */
        public Validation applyImported(ImportPreview preview, Mode mode,
                                        boolean dangerousConfirmed,
                                        String gameDir, String containerDir) {
            if (preview == null) return Validation.error("PREVIEW_NULL");
            if (!isValidGameId(preview.gameId())) return Validation.error("GAME_ID_INVALID");
            if (mode == null) return Validation.error("MODE_NULL");
            if (mode == Mode.SIMPLE && preview.options().preset() == Preset.CUSTOM) {
                return Validation.error("SIMPLE_CUSTOM_EDIT_FORBIDDEN");
            }
            Validation cap = capCheck(preview.gameId());
            if (!cap.isValid()) return cap;
            Validation v = validate(preview.options(), mode, dangerousConfirmed,
                    gameDir, containerDir);
            if (!v.isValid()) return v;
            byGame.put(preview.gameId(), preview.options());
            return v;
        }

        private Validation capCheck(String gameId) {
            if (!byGame.containsKey(gameId) && byGame.size() >= MAX_GAMES) {
                return Validation.error("TOO_MANY_GAMES");
            }
            return Validation.ok();
        }
    }

    // ---- export / import (validated, capped, never auto-applied) ----

    public record ExportResult(String text, Validation validation) {}

    public static ExportResult exportOptions(String gameId, LaunchOptions o, Mode mode,
                                             boolean dangerousConfirmed,
                                             String gameDir, String containerDir) {
        if (!isValidGameId(gameId)) {
            return new ExportResult(null, Validation.error("GAME_ID_INVALID"));
        }
        Validation v = validate(o, mode, dangerousConfirmed, gameDir, containerDir);
        if (!v.isValid()) return new ExportResult(null, v);
        StringBuilder sb = new StringBuilder();
        sb.append("DREAMPLAY-LAUNCH-OPTIONS ").append(EXPORT_VERSION).append('\n');
        sb.append("game=").append(gameId).append('\n');
        sb.append("preset=").append(o.preset().name()).append('\n');
        WorkDir wd = o.workDir();
        sb.append("workdir=").append(wd.kind().name());
        if (wd.isSubdir()) sb.append(':').append(wd.subdir());
        sb.append('\n');
        for (String a : o.arguments()) sb.append("arg=").append(a).append('\n');
        for (Map.Entry<String, String> e : new TreeMap<>(o.env()).entrySet()) {
            sb.append("env=").append(e.getKey()).append('=').append(e.getValue()).append('\n');
        }
        sb.append("end\n");
        String text = sb.toString();
        if (text.length() > MAX_IMPORT_LENGTH) {
            return new ExportResult(null, Validation.error("EXPORT_TOO_LARGE"));
        }
        return new ExportResult(text, v);
    }

    /** Imported options awaiting an explicit apply. {@code applied} is always false here. */
    public record ImportPreview(String gameId, LaunchOptions options,
                                List<String> warnings, boolean applied) {
        public ImportPreview {
            warnings = List.copyOf(warnings);
        }
    }

    public record ImportResult(ImportPreview preview, List<String> errors) {
        public ImportResult { errors = List.copyOf(errors); }
        public boolean ok() { return preview != null && errors.isEmpty(); }
    }

    /**
     * Parse and validate an export. Unknown versions, unknown keys,
     * duplicates, cap breaches, unsafe arguments/env/workdir are refused.
     * A successful import changes nothing anywhere: it only returns a
     * preview for the user to review and explicitly apply.
     */
    public static ImportResult importOptions(String text) {
        List<String> errors = new ArrayList<>();
        if (text == null || text.isEmpty()) return new ImportResult(null, List.of("IMPORT_EMPTY"));
        if (text.length() > MAX_IMPORT_LENGTH) {
            return new ImportResult(null, List.of("IMPORT_TOO_LARGE:" + text.length()));
        }
        if (text.indexOf('\r') >= 0 || text.indexOf('\0') >= 0) {
            return new ImportResult(null, List.of("IMPORT_CONTROL_CHAR"));
        }
        String[] lines = text.split("\n", -1);
        // a single trailing newline yields one empty tail element; drop it
        int lineCount = lines.length;
        if (lineCount > 0 && lines[lineCount - 1].isEmpty()) lineCount--;
        if (lineCount > MAX_IMPORT_LINES) {
            return new ImportResult(null, List.of("IMPORT_TOO_MANY_LINES:" + lineCount));
        }
        if (lineCount == 0) return new ImportResult(null, List.of("IMPORT_EMPTY"));

        String header = lines[0];
        String prefix = "DREAMPLAY-LAUNCH-OPTIONS ";
        if (!header.startsWith(prefix)) {
            return new ImportResult(null, List.of("IMPORT_BAD_HEADER"));
        }
        String version = header.substring(prefix.length());
        if (!version.equals(String.valueOf(EXPORT_VERSION))) {
            return new ImportResult(null, List.of("IMPORT_UNKNOWN_VERSION:" + version));
        }

        String gameId = null;
        Preset preset = null;
        WorkDir workDir = null;
        List<String> args = new ArrayList<>();
        Map<String, String> env = new LinkedHashMap<>();
        boolean sawEnd = false;

        for (int i = 1; i < lineCount; i++) {
            String line = lines[i];
            if (line.length() > MAX_IMPORT_LINE_LENGTH) {
                errors.add("IMPORT_LINE_TOO_LONG:" + i);
                continue;
            }
            if (line.isEmpty()) { errors.add("IMPORT_BLANK_LINE:" + i); continue; }
            if (sawEnd) { errors.add("IMPORT_TRAILING_CONTENT:" + i); continue; }
            if (line.equals("end")) { sawEnd = true; continue; }
            int eq = line.indexOf('=');
            if (eq <= 0) { errors.add("IMPORT_BAD_LINE:" + i); continue; }
            String key = line.substring(0, eq);
            String value = line.substring(eq + 1);
            switch (key) {
                case "game":
                    if (gameId != null) errors.add("IMPORT_DUPLICATE:game");
                    else gameId = value;
                    break;
                case "preset":
                    if (preset != null) { errors.add("IMPORT_DUPLICATE:preset"); break; }
                    try {
                        preset = Preset.valueOf(value);
                    } catch (IllegalArgumentException e) {
                        errors.add("IMPORT_UNKNOWN_PRESET:" + value);
                    }
                    break;
                case "workdir":
                    if (workDir != null) { errors.add("IMPORT_DUPLICATE:workdir"); break; }
                    workDir = parseWorkDir(value, errors);
                    break;
                case "arg":
                    args.add(value);
                    break;
                case "env": {
                    int eq2 = value.indexOf('=');
                    if (eq2 <= 0) { errors.add("IMPORT_BAD_ENV_LINE:" + i); break; }
                    String envKey = value.substring(0, eq2);
                    String envValue = value.substring(eq2 + 1);
                    if (env.containsKey(envKey)) errors.add("IMPORT_DUPLICATE_ENV:" + envKey);
                    else env.put(envKey, envValue);
                    break;
                }
                default:
                    errors.add("IMPORT_UNKNOWN_KEY:" + key);
                    break;
            }
        }
        if (!sawEnd) errors.add("IMPORT_MISSING_END");
        if (gameId == null) errors.add("IMPORT_MISSING:game");
        else if (!isValidGameId(gameId)) errors.add("GAME_ID_INVALID");
        if (preset == null && errors.stream().noneMatch(e -> e.startsWith("IMPORT_UNKNOWN_PRESET"))) {
            errors.add("IMPORT_MISSING:preset");
        }
        if (workDir == null && errors.stream().noneMatch(e -> e.startsWith("IMPORT_BAD_WORKDIR"))) {
            errors.add("IMPORT_MISSING:workdir");
        }
        if (!errors.isEmpty()) return new ImportResult(null, errors);

        LaunchOptions options = new LaunchOptions(preset, args, env, workDir);
        // A named preset must match its definition exactly: no smuggling
        // custom options under a Safe/Performance label.
        if (preset != Preset.CUSTOM && !options.equals(presetOptions(preset))) {
            return new ImportResult(null, List.of("IMPORT_PRESET_MISMATCH:" + preset));
        }
        // Syntax/safety validation; dangerous env becomes a preview warning
        // (apply-time mode+confirm decides), everything else is refused here.
        Validation v = validateInternal(options, Mode.PRO, true, null, null, true);
        if (!v.isValid()) return new ImportResult(null, v.errors());
        List<String> warnings = new ArrayList<>(v.warnings());
        if (options.hasDangerousEnv()) warnings.add("IMPORT_HAS_DANGEROUS_ENV");
        return new ImportResult(new ImportPreview(gameId, options, warnings, false), List.of());
    }

    private static WorkDir parseWorkDir(String value, List<String> errors) {
        int colon = value.indexOf(':');
        String kindName = colon < 0 ? value : value.substring(0, colon);
        String subdir = colon < 0 ? null : value.substring(colon + 1);
        WorkDirKind kind;
        try {
            kind = WorkDirKind.valueOf(kindName);
        } catch (IllegalArgumentException e) {
            errors.add("IMPORT_BAD_WORKDIR:" + value);
            return null;
        }
        WorkDir wd = new WorkDir(kind, subdir);
        if (wd.isSubdir() && (subdir == null || subdir.isEmpty())) {
            errors.add("IMPORT_BAD_WORKDIR:" + value);
            return null;
        }
        if (!wd.isSubdir() && subdir != null) {
            errors.add("IMPORT_BAD_WORKDIR:" + value);
            return null;
        }
        return wd;
    }
}
