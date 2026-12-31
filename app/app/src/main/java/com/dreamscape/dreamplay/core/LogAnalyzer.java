package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Technique 6: rule-based diagnosis of Wine/DXVK/Box64 logs (no ready-made
 * tool understands these logs, so the rules live here) plus the crash
 * reporting policy for ACRA / sentry-native.
 *
 * <p>Categories extend {@link Diagnostics} with the study's taxonomy:
 * anti-cheat block, GPU driver, missing Vulkan feature, unimplemented
 * Wine function, Box64 SIGILL, page fault, DXVK hang/device-lost.
 * Every finding links to a concrete next step (compat-profile fix,
 * fallback, or rollback). Redaction is mandatory before any sharing,
 * and crash reports are local-only: no DSN, no cloud, consent first.
 */
public final class LogAnalyzer {
    private LogAnalyzer() {}

    public enum Finding {
        MISSING_DLL, ANTI_CHEAT, GPU_DRIVER, VULKAN_FEATURE_MISSING,
        OUT_OF_MEMORY, WINE_UNIMPLEMENTED, BOX64_SIGILL, PAGE_FAULT,
        DXVK_DEVICE_LOST, DXVK_HANG, UNKNOWN
    }

    public record Result(Finding finding, String matchedLine, String explanation,
                         String nextStep) {}

    private record Rule(Finding finding, List<String> needles, String explanation,
                        String nextStep) {}

    // Order is priority: specific signatures before generic ones.
    private static final List<Rule> RULES = List.of(
        new Rule(Finding.OUT_OF_MEMORY,
            List.of("vk_error_out_of_device_memory", "vk_error_out_of_host_memory",
                    "out of memory", "cannot allocate memory", "std::bad_alloc"),
            "The game ran out of memory (RAM or GPU memory).",
            "Lower resolution/texture quality, close other apps, or use a lighter preset; "
                    + "on 6 GB devices prefer the Weak preset."),
        new Rule(Finding.ANTI_CHEAT,
            List.of("easyanticheat", "battleye", "vanguard", "anticheat",
                    "anti-cheat", "kernel driver", "failed to load driver"),
            "The game's anti-cheat blocked the run. DreamPlay does not bypass anti-cheat.",
            "Check the anti-cheat warning for this title; play single-player/offline modes "
                    + "if the game offers them, or stream from your own PC."),
        new Rule(Finding.BOX64_SIGILL,
            List.of("sigill", "illegal instruction", "box64: unsupported opcode",
                    "unsupported instruction"),
            "Box64 hit a CPU instruction it cannot translate yet.",
            "Try the FEX engine for this game, or update Box64; report the log (redacted) "
                    + "so the opcode can be identified."),
        new Rule(Finding.DXVK_DEVICE_LOST,
            List.of("vk_error_device_lost", "device lost", "gpu hang", "hang detected"),
            "The GPU driver reset or hung (common on old Adreno drivers).",
            "Use DXVK-Sarek with dyasync, lower resolution, and let the phone cool; "
                    + "if it repeats, fall back to WineD3D for this game."),
        new Rule(Finding.VULKAN_FEATURE_MISSING,
            List.of("vk_error_feature_not_present", "feature not present",
                    "required extension", "extension not supported",
                    "synchronization2", "vulkan 1.3 required"),
            "The game/DXVK build needs a Vulkan feature this GPU/driver lacks.",
            "Use DXVK-Sarek (Vulkan 1.1 class) instead of modern DXVK; DirectX 12 titles "
                    + "cannot run on Adreno 610 class devices."),
        new Rule(Finding.MISSING_DLL,
            List.of("err:module:import_dll", "library not found", "dll not found",
                    "failed to load dll", "cannot find dll"),
            "A Windows library the game needs is missing from the container.",
            "Install the component named in the log from the container's component list, "
                    + "or repair the container; never download random DLLs from the web."),
        new Rule(Finding.WINE_UNIMPLEMENTED,
            List.of("fixme:", "unimplemented function", "stub", "not implemented"),
            "Wine has not implemented a function the game calls.",
            "Try a different Wine/component version from the signed component list, "
                    + "or check the game's compatibility profile for a known workaround."),
        new Rule(Finding.PAGE_FAULT,
            List.of("unhandled page fault", "access violation", "segmentation fault",
                    "sigsegv", "c0000005"),
            "The game crashed with a memory access fault.",
            "Roll back to the last-known-good profile for this game; if it started after "
                    + "an update, roll back that component too."),
        new Rule(Finding.GPU_DRIVER,
            List.of("adreno", "turnip", "mesa", "driver bug", "vk_error_initialization_failed"),
            "The graphics driver path reported an error.",
            "Keep DXVK-Sarek on Adreno 6xx, clear this game's shader cache, and retry; "
                    + "measure shader-cache hit/miss before enabling warmup."),
        new Rule(Finding.DXVK_HANG,
            List.of("dxvk_debug=hang", "waiting for command buffer", "fence timeout"),
            "DXVK waited on the GPU and timed out.",
            "Lower resolution, cap FPS, and check heat; a cooler phone often fixes this.")
    );

    /** All distinct findings in priority order; empty log yields UNKNOWN. */
    public static List<Result> analyze(String logText) {
        List<Result> out = new ArrayList<>();
        if (logText == null || logText.isBlank()) {
            out.add(new Result(Finding.UNKNOWN, "",
                    "No log text was provided.", "Run the game once, then analyze its log."));
            return out;
        }
        String[] lines = logText.split("\\R");
        for (Rule rule : RULES) {
            for (String line : lines) {
                String low = line.toLowerCase(Locale.ROOT);
                boolean hit = false;
                for (String needle : rule.needles()) if (low.contains(needle)) { hit = true; break; }
                if (hit) {
                    out.add(new Result(rule.finding(), truncate(line.trim(), 300),
                            rule.explanation(), rule.nextStep()));
                    break;
                }
            }
        }
        if (out.isEmpty())
            out.add(new Result(Finding.UNKNOWN, truncate(firstNonBlank(lines), 300),
                    "No known failure signature matched this log.",
                    "Share the redacted log with the compatibility profile so a rule can be added."));
        return List.copyOf(out);
    }

    private static String firstNonBlank(String[] lines) {
        for (String l : lines) if (!l.isBlank()) return l.trim();
        return "";
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }

    // ---- Redaction (mandatory before sharing) ----

    private static final Pattern HOME_PATH =
            Pattern.compile("(?i)(/home/|/data/data/|/storage/emulated/0/)[^\\s\"']+");
    private static final Pattern WINDOWS_USER_PATH =
            Pattern.compile("(?i)[a-z]:\\\\users\\\\[^\\\\\\s\"']+");
    private static final Pattern IPV4 =
            Pattern.compile("\\b\\d{1,3}(\\.\\d{1,3}){3}\\b");
    private static final Pattern EMAIL =
            Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern TOKEN_LIKE =
            Pattern.compile("(?i)(token|password|passwd|secret|api[_-]?key|authorization)\\s*[:=]\\s*\\S+");
    private static final Pattern LONG_HEX = Pattern.compile("\\b[0-9a-f]{32,}\\b");

    /** Strip paths, IPs, emails and token-like values from log text. */
    public static String redact(String text) {
        if (text == null) return "";
        String out = TOKEN_LIKE.matcher(text).replaceAll("$1=<redacted>");
        out = EMAIL.matcher(out).replaceAll("<email>");
        out = WINDOWS_USER_PATH.matcher(out).replaceAll("C:\\\\Users\\\\<user>");
        out = HOME_PATH.matcher(out).replaceAll("<path>");
        out = IPV4.matcher(out).replaceAll("<ip>");
        out = LONG_HEX.matcher(out).replaceAll("<hex>");
        return out;
    }

    // ---- Crash reporting policy (ACRA / sentry-native) ----

    /**
     * Local-only crash capture. Any cloud DSN, automatic upload, or
     * identifier-heavy field set is refused by construction.
     */
    public record CrashPolicy(boolean localFileOnly, boolean consentBeforeShare,
                              Set<String> fields) {
        public CrashPolicy {
            fields = fields == null ? Set.of() : Set.copyOf(fields);
            if (!localFileOnly)
                throw new IllegalArgumentException(
                        "crash reports are local-file only; cloud upload is refused by design");
            if (!consentBeforeShare)
                throw new IllegalArgumentException(
                        "sharing a crash report always needs explicit user consent");
            for (String f : fields)
                if (!ALLOWED_FIELDS.contains(f))
                    throw new IllegalArgumentException("crash field not allowlisted: " + f);
        }
    }

    private static final Set<String> ALLOWED_FIELDS = Set.of(
            "appVersion", "androidVersion", "deviceModel", "gpuModel",
            "stackTrace", "logExcerptRedacted", "gameId", "componentVersions");

    public static CrashPolicy defaultCrashPolicy() {
        return new CrashPolicy(true, true, ALLOWED_FIELDS);
    }

    /** A Sentry DSN (or any upload endpoint) is refused; transport stays local. */
    public static void assertNoUploadEndpoint(String dsnOrUrl) {
        if (dsnOrUrl != null && !dsnOrUrl.isBlank())
            throw new IllegalArgumentException(
                    "no crash-upload endpoint/DSN is allowed; reports stay on the device "
                            + "until the user shares a redacted file");
    }
}
