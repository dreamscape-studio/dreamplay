package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Per-game Log Manager + Save Manager policy (WinlatorMali ideas,
 * original code). Logs live in per-game folders with named channels and
 * are exported only redacted and only by the user. Save scanning covers
 * legitimate locations only: crack-group / Goldberg-style paths are
 * excluded by name, and no save is ever uploaded by this layer.
 */
public final class LogSaveManager {
    private LogSaveManager() {}

    public enum Channel { WINE, BOX64_FEX, DXVK_VKD3D, LOGCAT, CRASH }

    private static final List<String> PIRATE_MARKERS = List.of(
            "codex", "flt", "empress", "rune", "goldberg", "steam_emu",
            "crack", "reloaded", "skidrow", "plaza");

    public static String logFolder(String gameId) {
        requireSlug(gameId);
        return "logs/" + gameId;
    }

    public static String logFile(String gameId, Channel channel, long epochMilli) {
        Objects.requireNonNull(channel, "channel");
        if (epochMilli < 0) throw new IllegalArgumentException("epochMilli >= 0");
        return logFolder(gameId) + "/" + channel.name().toLowerCase(Locale.ROOT)
                + "-" + epochMilli + ".log";
    }

    /** Export text: redacted, capped, never auto-sent. */
    public static String exportText(String rawLog, int maxChars) {
        if (maxChars <= 0) throw new IllegalArgumentException("maxChars > 0");
        String redacted = SessionAnalyzer.redact(rawLog == null ? "" : rawLog);
        return redacted.length() <= maxChars ? redacted
                : redacted.substring(redacted.length() - maxChars);
    }

    public record SaveCandidate(String relativePath, boolean legitimate) {}

    /** Classify candidate save paths; pirate-marker paths are excluded. */
    public static List<SaveCandidate> scanSaves(List<String> relativePaths) {
        Objects.requireNonNull(relativePaths, "relativePaths");
        List<SaveCandidate> out = new ArrayList<>();
        for (String raw : relativePaths) {
            if (raw == null || raw.isBlank()) continue;
            String p = raw.replace('\\', '/').toLowerCase(Locale.ROOT);
            boolean pirate = PIRATE_MARKERS.stream().anyMatch(p::contains);
            boolean saveShaped = p.contains("save") || p.endsWith(".sav")
                    || p.contains("/savedgames/") || p.contains("/documents/my games/");
            if (saveShaped) out.add(new SaveCandidate(raw, !pirate));
        }
        return List.copyOf(out);
    }

    /** Backup plan lines for legitimate saves only. */
    public static List<String> backupPlan(String gameId, List<SaveCandidate> saves) {
        requireSlug(gameId);
        Objects.requireNonNull(saves, "saves");
        List<String> steps = new ArrayList<>();
        for (SaveCandidate s : saves) {
            if (!s.legitimate()) continue;
            steps.add("backup " + s.relativePath() + " -> saves/" + gameId + "/");
        }
        return List.copyOf(steps);
    }

    private static void requireSlug(String gameId) {
        if (gameId == null || !gameId.matches("[a-z0-9][a-z0-9._-]{0,63}"))
            throw new IllegalArgumentException("gameId must be a safe slug");
    }
}
