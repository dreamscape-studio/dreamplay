package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Pre-launch guard for Java/JNI titles (Dino Storm gate). Original
 * DreamPlay code informed by the GameNative exploration: a small Java
 * launcher must never be auto-excluded for its name or size, every launch
 * (relative or absolute Windows path) gets an explicit working directory,
 * and the {@code A:} drive mapping is re-verified before every launch.
 * Plan-only: no filesystem access here.
 */
public final class LaunchGuard {
    private LaunchGuard() {}

    public record Candidate(String windowsPath, long sizeBytes, boolean looksLikeJava) {
        public Candidate {
            if (windowsPath == null || windowsPath.isBlank())
                throw new IllegalArgumentException("windowsPath required");
            if (sizeBytes < 0) throw new IllegalArgumentException("sizeBytes >= 0");
        }
        public String fileName() {
            String p = windowsPath.replace('/', '\\');
            int i = p.lastIndexOf('\\');
            return i >= 0 ? p.substring(i + 1) : p;
        }
        public String directory() {
            String p = windowsPath.replace('/', '\\');
            int i = p.lastIndexOf('\\');
            return i > 0 ? p.substring(0, i) : p;
        }
    }

    /**
     * Rank launch candidates. A Java-looking launcher is protected: name
     * containing "launcher" and size under 1 MB never demote it below a
     * non-Java executable. Non-Java stubs under 1 MB still rank last.
     */
    public static List<Candidate> rank(List<Candidate> candidates, boolean javaTitle) {
        Objects.requireNonNull(candidates, "candidates");
        List<Candidate> out = new ArrayList<>(candidates);
        out.sort(Comparator.comparingInt(c -> score(c, javaTitle)));
        return List.copyOf(out);
    }

    private static int score(Candidate c, boolean javaTitle) {
        String name = c.fileName().toLowerCase(Locale.ROOT);
        if (!name.endsWith(".exe") && !name.endsWith(".jar")) return 90;
        if (javaTitle && c.looksLikeJava()) return 0; // protected, any size/name
        if (c.sizeBytes() < 1_000_000L) return 80;    // probable stub
        if (name.contains("launcher") || name.contains("setup")
                || name.contains("install") || name.contains("unins")) return 60;
        return 10;
    }

    public record LaunchPlan(String exePath, String workingDir, String winePath,
                             Preset preset) {}

    /**
     * Build a launch plan with workingDir always set to the exe directory,
     * for absolute paths too (the GameNative failure mode). Java titles get
     * the OldJava32 preset (glibc/Box64+WoW64 class, WineD3D).
     */
    public static LaunchPlan plan(Candidate exe, boolean javaTitle) {
        Objects.requireNonNull(exe, "exe");
        String dir = exe.directory();
        if (dir.isBlank() || dir.equals(exe.windowsPath()))
            throw new IllegalArgumentException(
                    "Cannot derive working directory for " + exe.windowsPath());
        return new LaunchPlan(exe.windowsPath(), dir, "A:\\",
                javaTitle ? Preset.OLD_JAVA_32 : Preset.DX9);
    }

    /**
     * Verify {@code A:} still points at the game folder before launch.
     * Returns null when correct, else the plain-language block reason.
     */
    public static String driveAMismatch(String mappedTarget, String gameFolder) {
        if (mappedTarget == null || mappedTarget.isBlank())
            return "Drive A: is not mapped. Re-link the game folder before launching.";
        if (gameFolder == null || gameFolder.isBlank())
            return "Game folder is unknown. Re-import the game before launching.";
        if (!normalize(mappedTarget).equals(normalize(gameFolder)))
            return "Drive A: points to " + mappedTarget + " but the game is in "
                    + gameFolder + ". Re-link before launching so relative "
                    + "Java/native libraries load from the right folder.";
        return null;
    }

    private static String normalize(String p) {
        String n = p.trim().replace('\\', '/');
        while (n.endsWith("/")) n = n.substring(0, n.length() - 1);
        return n.toLowerCase(Locale.ROOT);
    }
}
