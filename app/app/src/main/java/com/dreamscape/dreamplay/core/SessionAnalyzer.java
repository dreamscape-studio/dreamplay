package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Local-only session verdicts (GameNative SessionVerdict idea, original
 * code): summarise one play session on-device and produce a redacted,
 * user-approved report. Nothing is uploaded by this class, ever; there is
 * no analytics event, account, or server endpoint in this layer.
 */
public final class SessionAnalyzer {
    private SessionAnalyzer() {}

    public enum Verdict { GOOD, PLAYABLE, STUTTERY, UNPLAYABLE, CRASHED, TOO_SHORT }

    public record Session(String gameId, long durationSeconds, double avgFps,
                          double onePercentLowFps, int crashCount,
                          double maxTempCelsius, String exitReason) {
        public Session {
            if (gameId == null || gameId.isBlank())
                throw new IllegalArgumentException("gameId required");
            if (durationSeconds < 0 || avgFps < 0 || onePercentLowFps < 0 || crashCount < 0)
                throw new IllegalArgumentException("session numbers must be >= 0");
            exitReason = exitReason == null ? "" : exitReason;
        }
    }

    public record Report(Verdict verdict, List<String> findings,
                         List<String> nextSteps) {
        public Report {
            findings = List.copyOf(findings);
            nextSteps = List.copyOf(nextSteps);
        }
    }

    public static Report analyze(Session s) {
        Objects.requireNonNull(s, "session");
        List<String> findings = new ArrayList<>();
        List<String> steps = new ArrayList<>();
        if (s.crashCount() > 0) {
            findings.add("Crashed " + s.crashCount() + " time(s): " + s.exitReason());
            steps.add("Open Game Doctor on the session log before changing settings.");
            return new Report(Verdict.CRASHED, findings, steps);
        }
        if (s.durationSeconds() < 60) {
            findings.add("Session under 60 seconds; too short to judge performance.");
            return new Report(Verdict.TOO_SHORT, findings, steps);
        }
        if (s.maxTempCelsius() >= 45.0) {
            findings.add("Peak temperature " + Math.round(s.maxTempCelsius())
                    + "C: thermal throttling likely.");
            steps.add("Lower the FPS cap or resolution one step (PowerControl).");
        }
        if (s.avgFps() > 0 && s.onePercentLowFps() < s.avgFps() * 0.5) {
            findings.add("1% low FPS is under half the average: stutter, not raw speed.");
            steps.add("Enable the per-game shader/FEX cache and replay once to warm it.");
        }
        Verdict v;
        if (s.avgFps() >= 50 && s.onePercentLowFps() >= 30) v = Verdict.GOOD;
        else if (s.avgFps() >= 28 && s.onePercentLowFps() >= 18) v = Verdict.PLAYABLE;
        else if (s.avgFps() >= 18) v = Verdict.STUTTERY;
        else v = Verdict.UNPLAYABLE;
        if (v == Verdict.STUTTERY || v == Verdict.UNPLAYABLE)
            steps.add("Try the next lower preset; on Adreno 6xx stay on DXVK-Sarek/WineD3D.");
        if (findings.isEmpty()) findings.add("No crash, heat, or stutter signal in this session.");
        return new Report(v, findings, steps);
    }

    /** Redact user-identifying fragments before the user shares a report. */
    public static String redact(String text) {
        if (text == null) return "";
        return text
                .replaceAll("(?i)[A-Z]:\\\\Users\\\\[^\\\\\\s]+", "C:\\\\Users\\\\<user>")
                .replaceAll("/home/[^/\\s]+", "/home/<user>")
                .replaceAll("[\\w.+-]+@[\\w-]+\\.[\\w.-]+", "<email>")
                .replaceAll("(?i)(token|password|api[_-]?key)\\s*[=:]\\s*\\S+", "$1=<redacted>");
    }
}
