package com.dreamscape.dreamplay.core;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Developer mode: verbose local logs with redaction, and a hard no-telemetry
 * rule. Developer mode changes what the user can <i>see</i>; it never changes
 * what the app may <i>do</i> — profile signing, declarative schema, store
 * policy, and plugin capabilities stay enforced exactly as in normal mode.
 * There is no setting, developer or otherwise, that enables telemetry.
 */
public final class DeveloperMode {
    private DeveloperMode() {}

    public record Settings(boolean enabled, boolean verboseLogs, boolean showHud,
                           boolean showFrameGraph) {
        public static Settings off() { return new Settings(false, false, false, false); }
        public static Settings on() { return new Settings(true, true, true, true); }
    }

    /** Guards that developer mode must never weaken. All always true. */
    public record SafetyGuards(boolean signedProfilesRequired,
                               boolean declarativeProfilesOnly,
                               boolean storePolicyEnforced,
                               boolean pluginCapabilitiesEnforced,
                               boolean telemetryEnabled) {}

    public static SafetyGuards guardsFor(Settings settings) {
        Objects.requireNonNull(settings, "settings");
        // Deliberately independent of `settings`: dev mode is visibility only.
        return new SafetyGuards(true, true, true, true, false);
    }

    /** Telemetry is not a feature. Every request, from any mode, is denied. */
    public static boolean telemetryAllowed(Settings settings) {
        Objects.requireNonNull(settings, "settings");
        return false;
    }

    /**
     * A crash/log report may leave the device only as a user-initiated export
     * after redaction preview. Automatic upload is never allowed.
     */
    public static boolean mayExportLogs(Settings settings, boolean userInitiated,
                                        boolean redactionPreviewShown) {
        Objects.requireNonNull(settings, "settings");
        return userInitiated && redactionPreviewShown;
    }

    // ---- Log redaction ----

    private static final Pattern EMAIL =
            Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern BEARER =
            Pattern.compile("(?i)bearer\\s+[A-Za-z0-9._~+/-]+=*");
    private static final Pattern KEY_VALUE_SECRET = Pattern.compile(
            "(?i)\\b(password|passwd|pwd|token|api[_-]?key|secret|auth|session|cookie)"
            + "(\\s*[:=]\\s*)\\S+");
    private static final Pattern HOME_PATH = Pattern.compile(
            "(/home/|/Users/|/data/user/0/|/storage/emulated/0/)[^\\s:'\"]+");
    private static final Pattern LONG_HEX = Pattern.compile("\\b[0-9a-fA-F]{32,}\\b");
    private static final Pattern IPV4 =
            Pattern.compile("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b");
    private static final Pattern PHONE = Pattern.compile("\\+?\\d[\\d\\s-]{8,}\\d");

    /**
     * Redacts emails, bearer tokens, key=value secrets, user home paths,
     * long hex blobs, IP addresses, and phone-shaped numbers. Applied on
     * ingest, so the stored log never holds the raw secret.
     */
    public static String redact(String line) {
        if (line == null) return "";
        String out = EMAIL.matcher(line).replaceAll("[email]");
        out = BEARER.matcher(out).replaceAll("Bearer [redacted]");
        out = KEY_VALUE_SECRET.matcher(out).replaceAll("$1$2[redacted]");
        out = HOME_PATH.matcher(out).replaceAll("$1[redacted]");
        out = LONG_HEX.matcher(out).replaceAll("[hex]");
        out = IPV4.matcher(out).replaceAll("[ip]");
        out = PHONE.matcher(out).replaceAll("[phone]");
        return out;
    }

    /** Bounded in-memory log; every line is redacted before it is stored. */
    public static final class LogBuffer {
        private final int maxLines;
        private final Deque<String> lines = new ArrayDeque<>();

        public LogBuffer(int maxLines) {
            if (maxLines < 1 || maxLines > 100_000)
                throw new IllegalArgumentException("maxLines must be 1..100000");
            this.maxLines = maxLines;
        }

        public synchronized void add(String line) {
            Objects.requireNonNull(line, "line");
            for (String part : line.split("\\R", -1)) {
                lines.addLast(redact(part));
                while (lines.size() > maxLines) lines.removeFirst();
            }
        }

        public synchronized List<String> lines() { return List.copyOf(lines); }
        public synchronized int size() { return lines.size(); }
        public synchronized String exportText() { return String.join("\n", lines); }
    }
}
