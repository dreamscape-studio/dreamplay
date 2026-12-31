package com.dreamscape.dreamplay.diag;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Game Doctor: one honest health check per game, combining install state,
 * device limits, signed-file verification and the analyzed last-launch log.
 * Output is an ordered issue list plus a repair plan split into steps that
 * are safe to run automatically and steps that need the user.
 *
 * <p>Hard rules: the Doctor never recommends deleting saves or the whole
 * prefix as an automatic step; a prefix reset is manual and always preceded
 * by a backup step. An unplayable game (DX12 on weak GPU, RAM below minimum)
 * is reported as such — no repair plan pretends otherwise.
 */
public final class GameDoctor {
    private GameDoctor() {}

    public enum Safety { AUTO_SAFE, NEEDS_USER, NEVER_AUTO }

    public record Issue(String code, int severity, String title, String fix,
                        Safety safety, boolean reversible) {}

    /**
     * @param signedFilesOk null = not checked yet
     * @param lastExitCode  null = never launched / unknown
     */
    public record InstallState(boolean exePresent, boolean prefixPresent,
                               long freeMb, long installMb, boolean savesPresent,
                               Integer lastExitCode, Boolean signedFilesOk,
                               boolean snapshotAvailable) {}

    public record Diagnosis(List<Issue> issues, int healthScore, boolean playable) {
        public Diagnosis { issues = List.copyOf(issues); }
        public Issue worst() { return issues.isEmpty() ? null : issues.get(0); }
    }

    /** Ordered repair steps: automatic first (all reversible), then manual. */
    public record RepairPlan(List<Issue> automatic, List<Issue> manual) {
        public RepairPlan {
            automatic = List.copyOf(automatic);
            manual = List.copyOf(manual);
        }
    }

    private static final long LOW_DISK_MB = 500;

    public static Diagnosis diagnose(SmartSetup.DeviceCaps device,
                                     SmartSetup.GameHints game,
                                     InstallState install,
                                     LogAnalyzer.Report log) {
        List<Issue> issues = new ArrayList<>();
        boolean playable = true;

        SmartSetup.Plan plan = SmartSetup.initial(device, game);
        if (!plan.playable()) {
            playable = false;
            issues.add(new Issue("UNPLAYABLE", 5, plan.reasons().get(0),
                    "No repair can change this on this device.", Safety.NEVER_AUTO, false));
        }
        if (!install.exePresent())
            issues.add(new Issue("EXE_MISSING", 5, "Game executable is missing.",
                    "Re-import the game or restore it from a snapshot.",
                    Safety.NEEDS_USER, true));
        if (install.signedFilesOk() != null && !install.signedFilesOk())
            issues.add(new Issue("FILES_TAMPERED", 5,
                    "Installed files do not match their signed manifest.",
                    install.snapshotAvailable()
                            ? "Restore the last verified snapshot, then re-check."
                            : "Reinstall the affected component from its signed package.",
                    Safety.NEEDS_USER, true));
        if (!install.prefixPresent())
            issues.add(new Issue("PREFIX_MISSING", 4, "Wine prefix does not exist yet.",
                    "Create a fresh prefix (first launch does this automatically).",
                    Safety.AUTO_SAFE, true));
        if (install.freeMb() < LOW_DISK_MB)
            issues.add(new Issue("DISK_LOW", 4,
                    "Only " + install.freeMb() + " MB free storage.",
                    "Free space or move the game; shader caches need room to grow.",
                    Safety.NEEDS_USER, true));
        else if (install.installMb() > 0 && install.freeMb() < install.installMb() / 4)
            issues.add(new Issue("DISK_TIGHT", 2,
                    "Free storage is small next to this game's size.",
                    "Consider freeing space before long sessions.",
                    Safety.NEEDS_USER, true));
        if (device.tempC() >= 45)
            issues.add(new Issue("DEVICE_HOT", 3,
                    "Device is hot (" + device.tempC() + "°C).",
                    "Let it cool down; the plan already caps FPS while hot.",
                    Safety.NEEDS_USER, true));

        if (log != null && !log.clean()) {
            LogAnalyzer.Finding root = log.rootCause();
            issues.add(logIssue(root, install));
            // Secondary findings only if clearly distinct and serious.
            for (LogAnalyzer.Finding f : log.findings())
                if (f != root && f.severity() >= 4)
                    issues.add(logIssue(f, install));
        } else if (install.lastExitCode() != null && install.lastExitCode() != 0
                && install.exePresent()) {
            issues.add(new Issue("CRASH_NO_LOG", 3,
                    "Last launch exited with code " + install.lastExitCode()
                            + " and left no usable log.",
                    "Launch once with developer logging on, then run Doctor again.",
                    Safety.NEEDS_USER, true));
        }

        issues.sort(Comparator.comparingInt(Issue::severity).reversed()
                .thenComparing(Issue::code));
        int score = 100;
        for (Issue i : issues) score -= i.severity() * 8;
        if (!playable) score = Math.min(score, 10);
        return new Diagnosis(issues, Math.max(0, score), playable);
    }

    private static Issue logIssue(LogAnalyzer.Finding f, InstallState install) {
        return switch (f.category()) {
            case MISSING_DLL -> new Issue("MISSING_DLL", 4,
                    "Missing library" + (f.detail().isEmpty() ? "." : ": " + f.detail()),
                    "Install the matching runtime component (signed package), "
                            + "or restore a snapshot from when it worked.",
                    Safety.NEEDS_USER, true);
            case OUT_OF_MEMORY -> new Issue("OUT_OF_MEMORY", 4,
                    "The game ran out of memory (" + f.count() + "× in log).",
                    "Apply the next SmartSetup step (lower resolution / FPS cap) "
                            + "and close other apps.",
                    Safety.AUTO_SAFE, true);
            case VULKAN, SHADER -> new Issue("GRAPHICS_PATH", 4,
                    "Graphics driver path failed (" + f.category() + ", " + f.count() + "×).",
                    "Apply the next SmartSetup step (safer graphics path).",
                    Safety.AUTO_SAFE, true);
            case SEGFAULT, UNKNOWN_FATAL -> new Issue("CRASH", 4,
                    "The game crashed (" + f.category() + ", " + f.count() + "×).",
                    "Try the next SmartSetup step (other translator first); "
                            + "if every step crashes, restore a snapshot.",
                    Safety.AUTO_SAFE, true);
            case DISK_FULL -> new Issue("DISK_FULL", 5, "Storage filled up during play.",
                    "Free space, then verify files — a full disk can corrupt saves.",
                    Safety.NEEDS_USER, true);
            case PERMISSION -> new Issue("PERMISSION", 4,
                    "A file could not be accessed (permission denied).",
                    "Check the game folder permissions; do not run anything as root.",
                    Safety.NEEDS_USER, true);
            case THERMAL -> new Issue("THERMAL", 3, "Heat throttling during play.",
                    "Lower resolution/FPS via SmartSetup and let the device cool.",
                    Safety.AUTO_SAFE, true);
            case AUDIO -> new Issue("AUDIO", 2, "Audio device errors in log.",
                    "Try the other audio backend in settings; game should still run.",
                    Safety.NEEDS_USER, true);
            case NETWORK -> new Issue("NETWORK", 2, "Network/login errors in log.",
                    "Check connection and the game's own login; offline parts should still work.",
                    Safety.NEEDS_USER, true);
        };
    }

    /**
     * Split a diagnosis into an executable plan. Automatic steps are only
     * AUTO_SAFE + reversible issues. If a manual prefix reset is ever needed
     * it is represented as backup-first; this method never emits a
     * delete-saves or delete-prefix step.
     */
    public static RepairPlan repairPlan(Diagnosis diagnosis, InstallState install) {
        List<Issue> auto = new ArrayList<>(), manual = new ArrayList<>();
        for (Issue i : diagnosis.issues()) {
            if (i.safety() == Safety.AUTO_SAFE && i.reversible()) auto.add(i);
            else if (i.safety() != Safety.NEVER_AUTO) manual.add(i);
        }
        boolean prefixProblem = diagnosis.issues().stream()
                .anyMatch(i -> i.code().equals("FILES_TAMPERED")
                        || i.code().equals("PERMISSION"));
        if (prefixProblem && install.savesPresent()) {
            manual.add(0, new Issue("BACKUP_SAVES_FIRST", 5,
                    "Back up save games before any repair that touches the prefix.",
                    "Take a snapshot now; repairs below must not run before it exists.",
                    Safety.NEEDS_USER, true));
        }
        return new RepairPlan(auto, manual);
    }
}
