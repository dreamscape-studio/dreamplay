package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Classifies Wine / DXVK / JNI log text into known failure categories.
 * Each diagnosis carries exactly one plain-language suggested fix plus an
 * ordered fallback list (try in order; earlier = safer/cheaper).
 * English UI strings, matching DreamPlay's interface language.
 */
public final class Diagnostics {
    private Diagnostics() {}

    public enum Category {
        JNI_JAVA, MISSING_DLL, VULKAN, MEMORY, NETWORK_LOGIN, THERMAL, UNKNOWN
    }

    /** One classified failure. {@code detail} may name the DLL, else empty. */
    public record Diagnosis(Category category, String matchedLine, String detail,
                            String explanation, String suggestedFix,
                            List<String> fallbackSteps) {
        public Diagnosis {
            fallbackSteps = List.copyOf(fallbackSteps);
        }
    }

    private static final int MAX_LOG_CHARS = 1_000_000;
    private static final Pattern DLL_NAME =
            Pattern.compile("([A-Za-z0-9_.-]+\\.dll)", Pattern.CASE_INSENSITIVE);

    /**
     * All distinct categories found, in priority order (most actionable /
     * most specific first). Empty log yields a single UNKNOWN diagnosis so
     * the UI always has something honest to show.
     */
    public static List<Diagnosis> analyze(String logText) {
        List<Diagnosis> out = new ArrayList<>();
        if (logText == null || logText.isBlank()) {
            out.add(unknown(""));
            return out;
        }
        String log = logText.length() > MAX_LOG_CHARS
                ? logText.substring(logText.length() - MAX_LOG_CHARS) : logText;
        String[] lines = log.split("\\R");

        // Order matters: specific signatures before generic ones, e.g.
        // VK_ERROR_OUT_OF_DEVICE_MEMORY is MEMORY, not generic VULKAN.
        addIfFound(out, lines, Category.MEMORY);
        addIfFound(out, lines, Category.MISSING_DLL);
        addIfFound(out, lines, Category.JNI_JAVA);
        addIfFound(out, lines, Category.VULKAN);
        addIfFound(out, lines, Category.THERMAL);
        addIfFound(out, lines, Category.NETWORK_LOGIN);
        if (out.isEmpty()) out.add(unknown(firstNonBlank(lines)));
        return out;
    }

    public static Diagnosis diagnosePrimary(String logText) {
        return analyze(logText).get(0);
    }

    private static void addIfFound(List<Diagnosis> out, String[] lines, Category category) {
        for (String line : lines) {
            if (matches(category, line.toLowerCase(Locale.ROOT))) {
                out.add(build(category, line.trim()));
                return; // one diagnosis per category; first matching line is evidence
            }
        }
    }

    private static boolean matches(Category category, String low) {
        return switch (category) {
            case MEMORY -> containsAny(low,
                    "outofmemoryerror", "out of memory", "std::bad_alloc",
                    "cannot allocate memory", "vk_error_out_of_device_memory",
                    "vk_error_out_of_host_memory", "oom-killer", "killed process");
            case MISSING_DLL -> low.contains(".dll") && containsAny(low,
                    "not found", "cannot find", "could not find", "failed to load",
                    "import_dll", "no such file", "missing");
            case JNI_JAVA -> containsAny(low,
                    "unsatisfiedlinkerror", "jni_createjavavm", "no implementation found for",
                    "in java.library.path", "findclass failed", "noclassdeffounderror",
                    "exceptionininitializererror", "java.lang.",
                    // Exact Dino Storm / GameNative gate messages (DreamPlay K):
                    "a jni error has occurred", "a java exception has occurred",
                    "java virtual machine launcher");
            case VULKAN -> containsAny(low,
                    "vk_error_", "vkcreateinstance failed", "failed to create vulkan",
                    "vulkan is not supported", "no vulkan", "dxvk: no adapters",
                    "failed to initialize dxvk", "vulkan driver");
            case THERMAL -> containsAny(low,
                    "thermal throttling", "thermal_throttling", "overheating",
                    "battery temperature", "temperature too high", "thermal status");
            case NETWORK_LOGIN -> containsAny(low,
                    "login failed", "authentication failed", "invalid credentials",
                    "connection timed out", "connection refused", "could not resolve host",
                    "name resolution", "http 401", "http 403", "network is unreachable",
                    "ssl handshake");
            case UNKNOWN -> false;
        };
    }

    private static boolean containsAny(String text, String... needles) {
        for (String n : needles) if (text.contains(n)) return true;
        return false;
    }

    private static Diagnosis build(Category category, String line) {
        return switch (category) {
            case JNI_JAVA -> new Diagnosis(category, line, "",
                    "The game's Java/native bridge (JNI) failed to load or find a class.",
                    "Switch to the Old Java 32-bit preset and restart the game.",
                    List.of(
                            "Use the Old Java 32-bit preset (Box86/WoW64 + WineD3D, 1024x768).",
                            "Clear the game's cache inside DreamPlay, then launch again.",
                            "Reinstall the game files; a partial install breaks JNI class loading."));
            case MISSING_DLL -> {
                String dll = extractDll(line);
                yield new Diagnosis(category, line, dll,
                        "A Windows library the game needs was not found"
                                + (dll.isEmpty() ? "." : ": " + dll + "."),
                        "Reinstall the game, or install its bundled redistributable (DirectX / Visual C++) from the game folder.",
                        List.of(
                                "Reinstall the game so its own DLLs are restored.",
                                "Install the DirectX / Visual C++ redistributable shipped with the game.",
                                "Try the DX9 preset; some DLLs only load on the older graphics path."));
            }
            case VULKAN -> new Diagnosis(category, line, "",
                    "Vulkan or DXVK could not start on this GPU/driver.",
                    "Switch the graphics path to WineD3D and restart the game.",
                    List.of(
                            "Use WineD3D (no Vulkan needed).",
                            "On Adreno 6xx use DXVK-Sarek instead of modern DXVK.",
                            "Lower the resolution to 1280x720 and cap FPS at 30."));
            case MEMORY -> new Diagnosis(category, line, "",
                    "The game ran out of memory (RAM or GPU memory).",
                    "Lower the resolution to 1280x720 and close other apps, then restart.",
                    List.of(
                            "Lower resolution to 1280x720 (or 1024x768 for old titles).",
                            "Cap FPS at 30 and use the light preset for this game.",
                            "Restart the phone to free memory before launching."));
            case NETWORK_LOGIN -> new Diagnosis(category, line, "",
                    "The game could not reach its server or the login was rejected.",
                    "Check your internet connection and sign in again inside the game.",
                    List.of(
                            "Switch between Wi-Fi and mobile data and retry.",
                            "Re-enter your login details; do not reuse an old saved session.",
                            "Wait and retry later if the game server is down."));
            case THERMAL -> new Diagnosis(category, line, "",
                    "The phone is overheating and throttling performance.",
                    "Let the phone cool down, then play at 1280x720 with a 30 FPS cap.",
                    List.of(
                            "Cap FPS at 30 and lower resolution to 1280x720.",
                            "Remove the phone case and avoid charging while playing.",
                            "Pause until the device feels cool, then relaunch."));
            case UNKNOWN -> unknown(line);
        };
    }

    private static Diagnosis unknown(String line) {
        return new Diagnosis(Category.UNKNOWN, line, "",
                "No known error pattern was found in this log.",
                "Restart the game with the recommended preset for it.",
                List.of(
                        "Use the recommended preset for this game.",
                        "Try WineD3D if DXVK was in use, or DXVK-Sarek on Adreno 6xx.",
                        "Share this log with support if it keeps happening."));
    }

    private static String extractDll(String line) {
        Matcher m = DLL_NAME.matcher(line);
        return m.find() ? m.group(1) : "";
    }

    private static String firstNonBlank(String[] lines) {
        for (String l : lines) if (!l.isBlank()) return l.trim();
        return "";
    }
}
