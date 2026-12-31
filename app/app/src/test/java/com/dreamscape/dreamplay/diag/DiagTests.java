package com.dreamscape.dreamplay.diag;

import java.nio.charset.StandardCharsets;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Plain-main tests incl. planted attacks. Non-zero exit on any failure. */
public final class DiagTests {
    private static int passed = 0, failed = 0;

    private static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (ok) passed++; else failed++;
    }
    private interface Throwing { void run() throws Exception; }
    private static void throwsCheck(String name, Throwing r) {
        try { r.run(); check(name, false); }
        catch (Exception e) { check(name, true); }
    }

    // Reference device: OPPO A74, Adreno 610, Vulkan 1.1, 6 GB.
    private static final SmartSetup.DeviceCaps A74 =
            new SmartSetup.DeviceCaps("Adreno 610", 1, 1, 6144, 36, 80, false);
    private static final SmartSetup.DeviceCaps STRONG =
            new SmartSetup.DeviceCaps("Adreno 740", 1, 3, 16384, 36, 90, true);

    public static void main(String[] args) throws Exception {
        logAnalyzer();
        smartSetup();
        signedFiles();
        rollback();
        gameDoctor();
        System.out.println("RESULT passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }

    private static void logAnalyzer() {
        String log = String.join("\n",
                "wine: starting game",
                "err:module:import_dll Library msvcp140.dll not found",
                "err:module:import_dll Library msvcp140.dll not found",
                "VK_ERROR_OUT_OF_DEVICE_MEMORY",
                "password=hunter2 token: abc123 user nero@example.com /home/nero/secret.txt",
                "ALSA lib pcm: audio device busy");
        LogAnalyzer.Report r = LogAnalyzer.analyze(log);
        check("log: root cause is OOM (severity beats repetition)",
                r.rootCause().category() == LogAnalyzer.Category.OUT_OF_MEMORY);
        check("log: missing dll counted twice with detail",
                r.findings().stream().anyMatch(f -> f.category() == LogAnalyzer.Category.MISSING_DLL
                        && f.count() == 2 && f.detail().equals("msvcp140.dll")));
        check("log: clean log has no findings", LogAnalyzer.analyze("all good\n60 fps").clean());
        check("log: null/blank safe", LogAnalyzer.analyze(null).clean()
                && LogAnalyzer.analyze("  ").clean());
        String red = LogAnalyzer.redact(
                "password=hunter2 Bearer abc.def.ghi mail a@b.com /data/data/com.x/files/k");
        check("planted: secrets redacted", !red.contains("hunter2") && !red.contains("abc.def")
                && !red.contains("a@b.com") && !red.contains("/data/data"));
        String big = "x".repeat(LogAnalyzer.MAX_CHARS + 10) + "\nsegmentation fault";
        LogAnalyzer.Report br = LogAnalyzer.analyze(big);
        check("planted: oversized log tail-capped, crash still found",
                br.inputTruncated() && br.rootCause() != null
                        && br.rootCause().category() == LogAnalyzer.Category.SEGFAULT);
    }

    private static void smartSetup() {
        var dx9 = new SmartSetup.GameHints("Old Game", 9, false, 1024, false);
        SmartSetup.Plan p = SmartSetup.initial(A74, dx9);
        check("setup: DX9 on Adreno 610 -> DXVK-Sarek, never modern",
                p.playable() && p.graphics() == SmartSetup.Graphics.DXVK_SAREK);
        var dx12 = new SmartSetup.GameHints("New Game", 12, true, 4096, false);
        check("planted: DX12 on Adreno 610 unplayable, no fake profile",
                !SmartSetup.initial(A74, dx12).playable()
                        && SmartSetup.initial(A74, dx12).graphics() == null);
        check("setup: DX12 on strong device -> VKD3D",
                SmartSetup.initial(STRONG, dx12).graphics() == SmartSetup.Graphics.VKD3D);
        check("planted: DX12 failure chain on weak device is empty",
                SmartSetup.nextAfterFailure(A74, dx12, Set.of(), null).isEmpty());
        check("setup: RAM below minimum unplayable",
                !SmartSetup.initial(A74, new SmartSetup.GameHints("Big", 11, true, 16384, false))
                        .playable());
        // Chain: category ordering + never repeats + terminates.
        Optional<SmartSetup.Plan> first = SmartSetup.nextAfterFailure(
                A74, dx9, Set.of("initial"), LogAnalyzer.Category.VULKAN);
        check("setup: Vulkan failure -> graphics downgrade first",
                first.isPresent() && first.get().stepId().equals("graphics-downgrade")
                        && first.get().graphics() == SmartSetup.Graphics.WINED3D);
        Set<String> tried = new HashSet<>(Set.of("initial"));
        int steps = 0;
        while (true) {
            Optional<SmartSetup.Plan> next = SmartSetup.nextAfterFailure(
                    A74, dx9, tried, LogAnalyzer.Category.SEGFAULT);
            if (next.isEmpty()) break;
            check("setup: step not repeated (" + next.get().stepId() + ")",
                    tried.add(next.get().stepId()));
            check("planted: no step exceeds device (" + next.get().stepId() + ")",
                    next.get().graphics() != SmartSetup.Graphics.DXVK_MODERN
                            && next.get().graphics() != SmartSetup.Graphics.VKD3D);
            if (++steps > 10) break;
        }
        check("setup: chain finite and terminates honestly", steps >= 2 && steps <= 4);
        var hot = new SmartSetup.DeviceCaps("Adreno 610", 1, 1, 6144, 48, 80, false);
        check("setup: hot device capped at 30 FPS with warning",
                SmartSetup.initial(hot, dx9).fpsCap() == 30
                        && !SmartSetup.initial(hot, dx9).warnings().isEmpty());
    }

    private static void signedFiles() throws Exception {
        Path dir = Files.createTempDirectory("diag-signed");
        Files.createDirectories(dir.resolve("bin"));
        Files.write(dir.resolve("bin/game.exe"), ("MZ-fake").getBytes(StandardCharsets.UTF_8));
        Files.write(dir.resolve("data.pak"), ("pak-bytes").getBytes(StandardCharsets.UTF_8));
        KeyPair keys = SignedFiles.newKeyPair();
        SignedFiles.Manifest m = SignedFiles.scan(dir, "game-v1");
        SignedFiles.SignedManifest signed = SignedFiles.sign(m, keys.getPrivate());
        check("signed: untouched tree verifies ok",
                SignedFiles.verifyTree(dir, signed, keys.getPublic()).ok());
        check("signed: manifest round-trips",
                SignedFiles.Manifest.parse(m.serialize()).entries().equals(m.entries()));

        Files.write(dir.resolve("data.pak"), ("tampered!").getBytes(StandardCharsets.UTF_8));
        var tampered = SignedFiles.verifyTree(dir, signed, keys.getPublic());
        check("planted: tampered file detected", !tampered.ok()
                && tampered.tampered().equals(List.of("data.pak")));
        Files.write(dir.resolve("data.pak"), ("pak-bytes").getBytes(StandardCharsets.UTF_8));
        Files.write(dir.resolve("evil.dll"), ("planted").getBytes(StandardCharsets.UTF_8));
        check("planted: extra file detected",
                SignedFiles.verifyTree(dir, signed, keys.getPublic()).extra()
                        .equals(List.of("evil.dll")));
        Files.delete(dir.resolve("evil.dll"));
        Files.delete(dir.resolve("bin/game.exe"));
        check("planted: missing file detected",
                SignedFiles.verifyTree(dir, signed, keys.getPublic()).missing()
                        .equals(List.of("bin/game.exe")));

        KeyPair attacker = SignedFiles.newKeyPair();
        SignedFiles.SignedManifest forged = SignedFiles.sign(m, attacker.getPrivate());
        var forgedReport = SignedFiles.verifyTree(dir, forged, keys.getPublic());
        check("planted: forged signature rejected, manifest not trusted",
                !forgedReport.signatureValid() && !forgedReport.ok()
                        && forgedReport.missing().isEmpty());
        throwsCheck("planted: traversal path in manifest rejected", () ->
                SignedFiles.Manifest.parse("DREAMPLAY-SIGNED-FILES-V1\nx\n1\n../evil\t1\t"
                        + "0".repeat(64) + "\n"));
        throwsCheck("planted: absolute path in manifest rejected", () ->
                new SignedFiles.Entry("/etc/passwd", 1, "0".repeat(64)));
        throwsCheck("planted: duplicate entries rejected", () ->
                new SignedFiles.Manifest("x", 1, List.of(
                        new SignedFiles.Entry("a.txt", 1, "0".repeat(64)),
                        new SignedFiles.Entry("a.txt", 1, "0".repeat(64)))));
        Path link = dir.resolve("link.txt");
        try {
            Files.createSymbolicLink(link, Path.of("/etc/passwd"));
            throwsCheck("planted: symlink in tree refused", () -> SignedFiles.scan(dir, "x"));
        } catch (UnsupportedOperationException | java.io.IOException e) {
            System.out.println("SKIP symlink test (unsupported here)");
        }
    }

    private static void rollback() throws Exception {
        Path root = Files.createTempDirectory("diag-rollback");
        Path game = root.resolve("game");
        Files.createDirectories(game.resolve("saves"));
        Files.write(game.resolve("game.exe"), ("v1").getBytes(StandardCharsets.UTF_8));
        Files.write(game.resolve("saves/slot1.sav"), ("progress").getBytes(StandardCharsets.UTF_8));
        Path store = root.resolve("snapshots");

        Rollback.Snapshot snap = Rollback.create(game, store, "before-update");
        check("rollback: snapshot created and listed",
                Rollback.list(store).size() == 1 && snap.fileCount() == 2);
        check("rollback: fresh snapshot verifies", Rollback.verify(snap.dir()).ok());

        // Break the install, then restore.
        Files.write(game.resolve("game.exe"), ("corrupted").getBytes(StandardCharsets.UTF_8));
        Files.delete(game.resolve("saves/slot1.sav"));
        Files.write(game.resolve("junk.tmp"), ("junk").getBytes(StandardCharsets.UTF_8));
        Rollback.restore(snap.dir(), game);
        check("rollback: restore brings back exe + save, drops junk",
                new String(Files.readAllBytes(game.resolve("game.exe")), StandardCharsets.UTF_8).equals("v1")
                        && new String(Files.readAllBytes(game.resolve("saves/slot1.sav")), StandardCharsets.UTF_8).equals("progress")
                        && !Files.exists(game.resolve("junk.tmp")));

        // Tamper the snapshot itself: restore must refuse and touch nothing.
        Files.write(snap.dir().resolve("game.exe"), ("evil").getBytes(StandardCharsets.UTF_8));
        Files.write(game.resolve("game.exe"), ("current-good").getBytes(StandardCharsets.UTF_8));
        throwsCheck("planted: tampered snapshot restore refused",
                () -> Rollback.restore(snap.dir(), game));
        check("planted: target untouched after refused restore",
                new String(Files.readAllBytes(game.resolve("game.exe")), StandardCharsets.UTF_8).equals("current-good"));
        throwsCheck("planted: restore into snapshot itself refused",
                () -> Rollback.restore(snap.dir(), snap.dir().resolve("inner")));

        Rollback.create(game, store, "second");
        Rollback.create(game, store, "third");
        int deleted = Rollback.prune(store, 1);
        check("rollback: prune keeps newest only",
                deleted == 2 && Rollback.list(store).size() == 1);
        Files.createDirectories(store.resolve("foreign-dir"));
        check("rollback: foreign dirs ignored by list/prune",
                Rollback.list(store).size() == 1);
    }

    private static void gameDoctor() {
        var dx9 = new SmartSetup.GameHints("Old Game", 9, false, 1024, false);
        var healthy = new GameDoctor.InstallState(true, true, 20_000, 2_000,
                true, 0, true, true);
        GameDoctor.Diagnosis ok = GameDoctor.diagnose(A74, dx9, healthy,
                LogAnalyzer.analyze("60 fps stable"));
        check("doctor: healthy game scores high, no issues",
                ok.issues().isEmpty() && ok.healthScore() == 100 && ok.playable());

        var broken = new GameDoctor.InstallState(true, true, 100, 2_000,
                true, 139, false, true);
        GameDoctor.Diagnosis d = GameDoctor.diagnose(A74, dx9, broken,
                LogAnalyzer.analyze("err:module:import_dll Library d3dx9_43.dll not found"));
        check("doctor: tampered files + missing dll + low disk all found",
                d.issues().stream().anyMatch(i -> i.code().equals("FILES_TAMPERED"))
                        && d.issues().stream().anyMatch(i -> i.code().equals("MISSING_DLL"))
                        && d.issues().stream().anyMatch(i -> i.code().equals("DISK_LOW")));
        GameDoctor.RepairPlan plan = GameDoctor.repairPlan(d, broken);
        check("planted: backup-saves step precedes prefix repairs",
                !plan.manual().isEmpty()
                        && plan.manual().get(0).code().equals("BACKUP_SAVES_FIRST"));
        check("planted: no automatic step is destructive/irreversible",
                plan.automatic().stream().allMatch(i -> i.reversible()
                        && i.safety() == GameDoctor.Safety.AUTO_SAFE));

        var dx12 = new SmartSetup.GameHints("New Game", 12, true, 4096, false);
        GameDoctor.Diagnosis un = GameDoctor.diagnose(A74, dx12, healthy, null);
        check("planted: DX12 on Adreno 610 = unplayable, low score, no fake repair",
                !un.playable() && un.healthScore() <= 10
                        && GameDoctor.repairPlan(un, healthy).automatic().isEmpty());

        var crash = new GameDoctor.InstallState(true, true, 20_000, 2_000,
                false, 139, true, false);
        check("doctor: crash without log asks for logged launch",
                GameDoctor.diagnose(A74, dx9, crash, LogAnalyzer.analyze(""))
                        .issues().stream().anyMatch(i -> i.code().equals("CRASH_NO_LOG")));
    }
}
