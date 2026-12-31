package com.dreamscape.dreamplay.core;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Planted tests for the competitor merge (DreamPlay K). Each merged
 * candidate gets a positive case and a planted rejection: the exact
 * failure the exploration documented must stay impossible.
 */
public final class CompetitorTests {
    private CompetitorTests() {}

    private static int passed;
    private static int failed;

    private static void check(String name, boolean ok) {
        if (ok) { passed++; System.out.println("PASS " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }

    private static void checkThrows(String name, Runnable body) {
        try { body.run(); check(name, false); }
        catch (RuntimeException e) { check(name, true); }
    }

    public static int[] run() {
        passed = 0; failed = 0;
        DeviceProfile a74 = DeviceProfile.oppoA74Reference();
        String hash = "a".repeat(64);
        String hash2 = "b".repeat(64);

        // LaunchGuard: small Java launcher protected (planted GameNative bug)
        var smallLauncher = new LaunchGuard.Candidate(
                "A:\\DinoStorm\\launcher.exe", 400_000, true);
        var bigExe = new LaunchGuard.Candidate("A:\\DinoStorm\\game.exe", 8_000_000, false);
        check("K java launcher not demoted by size/name",
                LaunchGuard.rank(List.of(bigExe, smallLauncher), true).get(0) == smallLauncher);
        check("K non-java stub still ranks last",
                LaunchGuard.rank(List.of(
                        new LaunchGuard.Candidate("A:\\g\\stub.exe", 100_000, false),
                        bigExe), false).get(0) == bigExe);
        var plan = LaunchGuard.plan(
                new LaunchGuard.Candidate("C:\\Games\\Dino\\launcher.exe", 400_000, true), true);
        check("K absolute path gets workingDir", plan.workingDir().equals("C:\\Games\\Dino"));
        check("K java plan uses OldJava32", plan.preset() == Preset.OLD_JAVA_32);
        check("K A: mismatch blocked",
                LaunchGuard.driveAMismatch("/storage/old", "/storage/Dino") != null);
        check("K A: match passes",
                LaunchGuard.driveAMismatch("/storage/Dino/", "/storage/dino") == null);

        // FileDetect
        var java = FileDetect.detect(List.of("launcher.exe", "jre/bin/java.exe", "game.jar"));
        check("K filedetect java", java.has(FileDetect.Signal.JAVA)
                && java.suggestedPreset() == Preset.OLD_JAVA_32);
        var ac = FileDetect.detect(List.of("EasyAntiCheat/EasyAntiCheat_x64.dll", "game.exe"));
        check("K filedetect anticheat blocks optimize",
                ac.has(FileDetect.Signal.ANTI_CHEAT) && !ac.optimizeAllowed());
        check("K filedetect unity",
                FileDetect.detect(List.of("Game_Data/globalgamemanagers"))
                        .has(FileDetect.Signal.UNITY));

        // SessionAnalyzer + redaction
        check("K session crashed verdict", SessionAnalyzer.analyze(new SessionAnalyzer.Session(
                "dino", 300, 30, 20, 1, 40, "JNI error")).verdict()
                == SessionAnalyzer.Verdict.CRASHED);
        check("K session playable verdict", SessionAnalyzer.analyze(new SessionAnalyzer.Session(
                "dino", 600, 32, 22, 0, 41, "")).verdict()
                == SessionAnalyzer.Verdict.PLAYABLE);
        String redacted = SessionAnalyzer.redact(
                "C:\\Users\\nero\\game token=secret123 mail nero@example.com");
        check("K report redacted", !redacted.contains("nero\\")
                && !redacted.contains("secret123") && !redacted.contains("nero@example.com"));

        // PowerControl: heat overrides, cap never above preset
        var hot = PowerControl.step(new PowerControl.State(60, 0, 0), 60, 55, 47, 80, false);
        check("K power hot lowers cap", hot.newFpsCap() < 60);
        var cool = PowerControl.step(new PowerControl.State(30, 0, 0), 30, 29, 36, 80, true);
        check("K power never above preset", cool.newFpsCap() <= 30);
        check("K power critical floor",
                PowerControl.step(new PowerControl.State(60, 0, 0), 60, 60, 52, 80, true)
                        .newFpsCap() == PowerControl.MIN_CAP);

        // Local mods journal: conflict named, rollback exact
        var current = List.of(new LocalModJournal.Entry("mod-a", "data/x.pak", hash, null));
        var incoming = List.of(new LocalModJournal.Entry("mod-b", "data/x.pak", hash2, hash),
                new LocalModJournal.Entry("mod-b", "data/y.pak", hash2, null));
        var deployment = LocalModJournal.plan(current, incoming);
        check("K mod conflict named not silent",
                !deployment.clean() && deployment.entries().size() == 1);
        check("K mod rollback restores/deletes",
                LocalModJournal.rollbackSteps(incoming, "mod-b").size() == 2);
        checkThrows("K fomod invalid choice refused",
                () -> new LocalModJournal.ChoiceGroup("g", List.of("a", "b"), "c"));

        // HTML5 runtime: local only, no telemetry/fingerprint
        check("K html5 classify", Html5Runtime.classify(List.of("index.html"))
                == Html5Runtime.Kind.HTML5);
        check("K electron classify", Html5Runtime.classify(List.of("resources/app.asar"))
                == Html5Runtime.Kind.ELECTRON_ASAR);
        var htmlPlan = Html5Runtime.plan("web-game", "index.html", Html5Runtime.Kind.HTML5);
        check("K html5 no telemetry/fingerprint/remote",
                !htmlPlan.telemetryAllowed() && !htmlPlan.fingerprintingAllowed()
                        && !htmlPlan.remoteOriginsAllowed());
        checkThrows("K html5 remote entry refused",
                () -> Html5Runtime.plan("web-game", "https://example.com/index.html",
                        Html5Runtime.Kind.HTML5));

        // DisplayPath: WineDirect/DisplayX strong-only, A74 stays X11
        check("K winedirect refused on A74",
                DisplayPath.choose(a74, DisplayPath.Path.WINE_DIRECT).path()
                        == DisplayPath.Path.X11);
        check("K displayx refused on A74",
                DisplayPath.choose(a74, DisplayPath.Path.DISPLAY_X).path()
                        == DisplayPath.Path.X11);
        DeviceProfile strong = DeviceProfile.fromProbes("Adreno (TM) 750", "1.3", 16384, 36, 90, true);
        check("K winedirect allowed strong (NOT TESTED flag)",
                DisplayPath.choose(strong, DisplayPath.Path.WINE_DIRECT).path()
                        == DisplayPath.Path.WINE_DIRECT
                        && !DisplayPath.choose(strong, DisplayPath.Path.WINE_DIRECT).deviceTested());

        // Log/Save manager: pirate paths excluded, export redacted
        var saves = LogSaveManager.scanSaves(List.of(
                "Documents/My Games/Dino/save1.sav", "CODEX/save1.sav", "readme.txt"));
        check("K save scan legit only in backup",
                saves.size() == 2
                        && LogSaveManager.backupPlan("dino", saves).size() == 1);
        check("K log export redacted+capped",
                !LogSaveManager.exportText("token=abc /home/nero/x", 500).contains("abc"));
        check("K log folder per game",
                LogSaveManager.logFile("dino", LogSaveManager.Channel.WINE, 1L)
                        .startsWith("logs/dino/wine-"));

        // Community config: diff, allowlist, signed-only, undo
        Map<String, String> local = Map.of("fpsCap", "30", "width", "960");
        Map<String, String> incomingCfg = Map.of(
                "fpsCap", "60", "width", "1280", "evilKey", "x");
        var diff = CommunityConfig.diff(local, incomingCfg);
        check("K community diff + rejected key",
                diff.changes().size() == 2 && diff.rejectedKeys().equals(List.of("evilKey")));
        checkThrows("K unsigned community config refused",
                () -> CommunityConfig.merge(local, incomingCfg, Set.of(), false));
        var merged = CommunityConfig.merge(local, incomingCfg, Set.of("width"), true);
        check("K surgical merge keeps pinned",
                merged.merged().get("fpsCap").equals("60")
                        && merged.merged().get("width").equals("960"));
        check("K community undo restores",
                CommunityConfig.undo(merged.merged(), merged.undo()).get("fpsCap").equals("30"));

        // Game Doctor: JNI fix + undo round-trip
        var doctor = GameDoctor.examine(
                "Error: A JNI error has occurred\nA Java Exception has occurred",
                Map.of("fpsCap", "30"), a74);
        check("K doctor proposes java fix", doctor.fixes().stream()
                .anyMatch(f -> f.configChanges().containsKey("workingDir")));
        var fix = doctor.fixes().get(0);
        Map<String, String> applied = GameDoctor.apply(Map.of("fpsCap", "30"), fix);
        check("K doctor undo round-trip",
                !GameDoctor.revert(applied, fix).containsKey("workingDir"));

        // Runtime catalog: hash/licence mandatory, 6xx class enforced
        checkThrows("K catalog unsigned/unhashed refused",
                () -> new RuntimeCatalog.Entry(RuntimeCatalog.Kind.DXVK, "2.4.1",
                        "not-a-hash", 1000, "Zlib", RuntimeCatalog.GpuClass.ANY, 1, 1));
        checkThrows("K catalog NOASSERTION refused",
                () -> new RuntimeCatalog.Entry(RuntimeCatalog.Kind.DXVK, "1.11.1-sarek",
                        hash, 1000, "NOASSERTION", RuntimeCatalog.GpuClass.ADRENO_6XX, 1, 1));
        var sarek = new RuntimeCatalog.Entry(RuntimeCatalog.Kind.DXVK, "1.11.1-sarek",
                hash, 1000, "Zlib", RuntimeCatalog.GpuClass.ADRENO_6XX, 1, 1);
        var modern = new RuntimeCatalog.Entry(RuntimeCatalog.Kind.DXVK, "2.4.1",
                hash, 1000, "Zlib", RuntimeCatalog.GpuClass.ADRENO_7XX_PLUS, 1, 3);
        var vkd3d = new RuntimeCatalog.Entry(RuntimeCatalog.Kind.VKD3D, "2.14.1",
                hash, 1000, "LGPL-2.1-or-later", RuntimeCatalog.GpuClass.ANY, 1, 1);
        check("K catalog A74 gets sarek only",
                RuntimeCatalog.usableFor(List.of(sarek, modern, vkd3d), a74)
                        .equals(List.of(sarek)));

        // Library UX: rating before download, AC blocked, 3 presets
        check("K ux anticheat blocked rating",
                LibraryUx.rate(ac, a74, false) == LibraryUx.Rating.BLOCKED);
        check("K ux java playable not great untested",
                LibraryUx.rate(java, a74, false) == LibraryUx.Rating.PLAYABLE);
        check("K ux three presets capped weak",
                LibraryUx.fpsCapFor(LibraryUx.NamedPreset.PERFORMANCE, a74) == 30
                        && LibraryUx.GAME_TABS.contains("Doctor")
                        && LibraryUx.SIDEBAR_ACTIONS.contains("Exit"));

        return new int[]{passed, failed};
    }
}
