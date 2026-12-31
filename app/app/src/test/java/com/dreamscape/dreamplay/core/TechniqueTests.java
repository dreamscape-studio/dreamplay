package com.dreamscape.dreamplay.core;

import java.nio.charset.StandardCharsets;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Tests for the 12-techniques integration layer (23 inside candidates).
 * Includes planted rejections: ZeroFG on Adreno 610, exportable caches,
 * hardlink snapshots, cloud crash upload, trademark skins, game data in
 * an engine pack, delta plans without hashes, excluded components.
 */
public final class TechniqueTests {
    private static int passed = 0;
    private static int failed = 0;

    @FunctionalInterface
    private interface ThrowingRunnable { void run() throws Exception; }

    private static void check(String name, boolean condition) {
        if (condition) { passed++; System.out.println("PASS " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }

    private static void checkThrows(String name, Class<? extends Throwable> type,
                                    ThrowingRunnable body) {
        try {
            body.run();
            System.out.println("     expected " + type.getSimpleName() + " but nothing was thrown");
            check(name, false);
        } catch (Throwable t) {
            if (!type.isInstance(t)) System.out.println("     wrong exception: " + t);
            check(name, type.isInstance(t));
        }
    }

    public static int[] run() throws Exception {
        registryTests();
        cacheTests();
        upscaleTests();
        snapshotTests();
        antiCheatTests();
        logTests();
        streamingTests();
        transferTests();
        touchTests();
        frameTests();
        deltaTests();
        nativeEngineTests();
        return new int[]{passed, failed};
    }

    private static DeviceProfile strong() {
        return DeviceProfile.fromProbes("Adreno 750", "1.3", 12288, 36, 90, false);
    }

    private static void registryTests() {
        check("registry has 23 inside entries", TechniqueRegistry.entries().size() == 23);
        check("registry has 9 excluded", TechniqueRegistry.excluded().size() == 9);
        check("registry audit clean", TechniqueRegistry.audit().isEmpty());
        for (int t = 1; t <= 12; t++)
            check("technique " + t + " has inside entry",
                    !TechniqueRegistry.byTechnique(t).isEmpty());
        check("no entry vendoring-allowed before source archive gate",
                TechniqueRegistry.entries().stream().noneMatch(TechniqueRegistry.Entry::vendoringAllowed));
        check("Mesa licence NOT VERIFIED blocks vendoring",
                TechniqueRegistry.byId("mesa-disk-shader-cache").vendoringBlockers().stream()
                        .anyMatch(b -> b.contains("NOT VERIFIED")));
        check("Perfetto is dev-tool only",
                TechniqueRegistry.byId("perfetto").status()
                        == TechniqueRegistry.Status.DEV_TOOL_ONLY);
        check("Apollo/Artemis external optional (GPL)",
                TechniqueRegistry.byId("apollo").status()
                        == TechniqueRegistry.Status.EXTERNAL_OPTIONAL
                        && TechniqueRegistry.byId("artemis").status()
                        == TechniqueRegistry.Status.EXTERNAL_OPTIONAL);
        check("ScummVM/OpenMW isolated pending",
                TechniqueRegistry.byId("scummvm").status()
                        == TechniqueRegistry.Status.ISOLATED_COMPONENT_PENDING
                        && TechniqueRegistry.byId("openmw").status()
                        == TechniqueRegistry.Status.ISOLATED_COMPONENT_PENDING);
        String sbom = TechniqueRegistry.cycloneDxFragment();
        check("SBOM fragment lists 23 components",
                sbom.split("dreamplay-technique/").length - 1 == 23);
        check("SBOM fragment never claims relationship code",
                !sbom.contains("\"value\": \"code\""));
        DeviceProfile a74 = DeviceProfile.oppoA74Reference();
        check("device summary refuses ZeroFG on A74",
                TechniqueRegistry.summaryForDevice(a74).stream()
                        .anyMatch(l -> l.contains("ZeroFG") && l.contains("refused")));
        checkThrows("unknown technique id rejected", IllegalArgumentException.class,
                () -> TechniqueRegistry.byId("lsfg-vk"));
    }

    private static void cacheTests() {
        DeviceProfile a74 = DeviceProfile.oppoA74Reference();
        CachePolicy.Plan plan = CachePolicy.plan(a74, "dino-storm", Engine.BOX64,
                null, false, false, false, false);
        check("DynaCache cap far below 2GB upstream on A74",
                plan.slot(CachePolicy.CacheKind.BOX64_DYNACACHE).capBytes() == 256 * CachePolicy.MB);
        check("DXVK state cache path per game",
                "cache/dino-storm/dxvk-state".equals(plan.environment().get("DXVK_STATE_CACHE_PATH")));
        check("Mesa shader cache dir per game",
                "cache/dino-storm/mesa-shader".equals(plan.environment().get("MESA_SHADER_CACHE_DIR")));
        check("Mesa cap below 1GB default on weak",
                plan.slot(CachePolicy.CacheKind.MESA_SHADER).capBytes() == 512 * CachePolicy.MB);
        check("Fossilize off without warmup request",
                !plan.slot(CachePolicy.CacheKind.FOSSILIZE).enabled());
        CachePolicy.Plan online = CachePolicy.plan(a74, "dino-storm", Engine.BOX64,
                null, false, true, true, false);
        check("Fossilize forced off for online anti-cheat even if warmup requested",
                !online.slot(CachePolicy.CacheKind.FOSSILIZE).enabled());
        CachePolicy.Plan warm = CachePolicy.plan(a74, "dino-storm", Engine.BOX64,
                null, false, false, true, true);
        check("Fossilize on when user requests warmup offline",
                warm.slot(CachePolicy.CacheKind.FOSSILIZE).enabled());
        check("FEX DiskCache refused before 2609",
                CachePolicy.fexDiskCacheRejection("2608", true) != null);
        check("FEX DiskCache refused without opt-in",
                CachePolicy.fexDiskCacheRejection("2609", false) != null);
        check("FEX DiskCache allowed 2609 + opt-in",
                CachePolicy.fexDiskCacheRejection("2609", true) == null);
        String exe = "a".repeat(64);
        String k1 = CachePolicy.cacheKey(exe, "opts1", "cpu", "Adreno 610");
        check("cache key changes with options",
                !k1.equals(CachePolicy.cacheKey(exe, "opts2", "cpu", "Adreno 610")));
        check("cache key changes with GPU",
                !k1.equals(CachePolicy.cacheKey(exe, "opts1", "cpu", "Adreno 750")));
        checkThrows("cache key needs real exe hash", IllegalArgumentException.class,
                () -> CachePolicy.cacheKey("not-a-hash", "", "", ""));
        checkThrows("derived cache export refused (planted)", IllegalStateException.class,
                () -> CachePolicy.assertNotExportable(CachePolicy.CacheKind.FOSSILIZE));
        checkThrows("2GB cache cap refused (planted)", IllegalArgumentException.class,
                () -> CachePolicy.validateCap(2L * 1024 * 1024 * 1024));
        checkThrows("path-escaping game id refused", IllegalArgumentException.class,
                () -> CachePolicy.plan(a74, "../evil", Engine.BOX64, null, false, false, false, false));
        List<CachePolicy.CacheFile> files = List.of(
                new CachePolicy.CacheFile("old.bin", 300, 1000),
                new CachePolicy.CacheFile("new.bin", 300, 2000));
        check("LRU eviction drops oldest first",
                CachePolicy.evictionPlan(files, 300).equals(List.of("old.bin")));
        check("no eviction under cap", CachePolicy.evictionPlan(files, 600).isEmpty());
    }

    private static void upscaleTests() {
        DeviceProfile a74 = DeviceProfile.oppoA74Reference();
        UpscalePolicy.Decision d = UpscalePolicy.decide(a74, 2400, 1080, 0.67, false, false);
        check("A74 gets SGSR1 spatial upscale", d.mode() == UpscalePolicy.Mode.SGSR1_SPATIAL);
        check("render size scaled", d.renderWidth() == 1608 && d.renderHeight() == 724);
        check("native scale means off",
                UpscalePolicy.decide(a74, 2400, 1080, 1.0, false, false).mode()
                        == UpscalePolicy.Mode.OFF);
        check("scale clamped at 0.5", UpscalePolicy.clampScale(0.2) == 0.5);
        check("ZeroFG refused on A74", UpscalePolicy.zeroFgRejection(a74, true, true) != null);
        DeviceProfile lying610 = DeviceProfile.fromProbes("Adreno 610", "1.3", 12288, 36, 90, false);
        check("ZeroFG refused on 610 even if probe claims Vulkan 1.3 (planted)",
                UpscalePolicy.zeroFgRejection(lying610, true, true) != null);
        check("ZeroFG allowed on strong + opt-in + sync2",
                UpscalePolicy.zeroFgRejection(strong(), true, true) == null);
        check("ZeroFG refused without synchronization2",
                UpscalePolicy.zeroFgRejection(strong(), true, false) != null);
        check("ZeroFG refused without opt-in",
                UpscalePolicy.zeroFgRejection(strong(), false, true) != null);
        DeviceProfile hot = DeviceProfile.fromProbes("Adreno 750", "1.3", 12288, 47, 90, false);
        check("ZeroFG refused when hot", UpscalePolicy.zeroFgRejection(hot, true, true) != null);
        checkThrows("Qualcomm name in label refused (BSD-3)", IllegalArgumentException.class,
                () -> UpscalePolicy.validateUserLabel("Snapdragon upscale"));
        check("generic label ok",
                UpscalePolicy.validateUserLabel("Spatial upscale").equals("Spatial upscale"));
    }

    private static void snapshotTests() throws Exception {
        check("keystore reference accepted",
                SnapshotPolicy.validateKeyReference("keystore:restic-main")
                        .equals("keystore:restic-main"));
        checkThrows("raw key material refused (planted)", IllegalArgumentException.class,
                () -> SnapshotPolicy.validateKeyReference("hunter2-secret-password"));
        checkThrows("hardlink snapshot refused (planted O_TRUNC)", IllegalArgumentException.class,
                () -> SnapshotPolicy.assertSnapshotMethodAllowed("hardlink cp -al"));
        check("cache excluded from snapshot",
                SnapshotPolicy.isExcludedFromSnapshot("cache/game/dxvk-state/x.bin"));
        check("save file not excluded",
                !SnapshotPolicy.isExcludedFromSnapshot("drive_c/users/player/save.dat"));
        List<SnapshotPolicy.Snapshot> snaps = List.of(
                new SnapshotPolicy.Snapshot("s1", 1000, 10, true, "c1"),
                new SnapshotPolicy.Snapshot("s2", 2000, 10, true, "c1"),
                new SnapshotPolicy.Snapshot("s3", 3000, 10, false, "c1"),
                new SnapshotPolicy.Snapshot("s4", 4000, 10, true, "c1"));
        List<String> prune = SnapshotPolicy.prunePlan(snaps, 2);
        check("retention keeps newest + 2 verified, prunes s1",
                prune.equals(List.of("s1")) || prune.contains("s1"));
        check("retention never prunes newest", !prune.contains("s4"));

        Path root = Files.createTempDirectory("dp-standby");
        try {
            SnapshotPolicy.StandbySlot slot = new SnapshotPolicy.StandbySlot(root);
            Files.createDirectories(slot.liveDir());
            Files.write(slot.liveDir().resolve("save.dat"), ("old").getBytes(StandardCharsets.UTF_8));
            Files.createDirectories(slot.standbyDir());
            Files.write(slot.standbyDir().resolve("save.dat"), ("restored").getBytes(StandardCharsets.UTF_8));
            String digest = SnapshotPolicy.sha256Hex("snapshot-1");
            checkThrows("promote without marker refused", java.io.IOException.class,
                    () -> slot.promote(digest));
            slot.markReady(digest);
            check("standby ready with matching digest", slot.isReady(digest));
            check("standby not ready with wrong digest",
                    !slot.isReady(SnapshotPolicy.sha256Hex("other")));
            slot.promote(digest);
            check("promoted standby is live",
                    new String(Files.readAllBytes(slot.liveDir().resolve("save.dat")), StandardCharsets.UTF_8).equals("restored"));
            check("marker removed after promotion",
                    !Files.exists(slot.liveDir().resolve(SnapshotPolicy.StandbySlot.MARKER)));
        } finally {
            try (var stream = Files.walk(root)) {
                for (Path p : stream.sorted((a, b) -> b.getNameCount() - a.getNameCount()).toList())
                    Files.deleteIfExists(p);
            }
        }
    }

    private static void antiCheatTests() {
        String json = "[{\"name\":\"Example MMO\",\"anticheats\":\"EasyAntiCheat\","
                + "\"status\":\"Denied\",\"date\":\"2026-12-01\"},"
                + "{\"name\":\"Coop Game\",\"anticheats\":\"BattlEye\","
                + "\"status\":\"Supported\",\"date\":\"2026-12-01\"},"
                + "{\"name\":\"Old Game\",\"anticheats\":\"X\",\"status\":\"Supported\","
                + "\"date\":\"2024-01-01\"}]";
        AntiCheatData data = AntiCheatData.parse(json, "5e711e4e");
        check("anti-cheat records parsed", data.size() == 3);
        LocalDate today = LocalDate.of(2026, 12, 30);
        check("blocked title warns blocked",
                data.warningFor("Example MMO", today).status() == AntiCheatData.Status.BLOCKED);
        check("supported fresh title supported",
                data.warningFor("Coop Game", today).status() == AntiCheatData.Status.SUPPORTED);
        AntiCheatData.Warning stale = data.warningFor("Old Game", today);
        check("stale supported record downgraded to unknown + stale flag",
                stale.status() == AntiCheatData.Status.UNKNOWN && stale.stale());
        check("unknown game is UNKNOWN, never safe",
                data.warningFor("Never Heard Of It", today).status()
                        == AntiCheatData.Status.UNKNOWN);
        checkThrows("dataset without pin refused", IllegalArgumentException.class,
                () -> AntiCheatData.parse(json, ""));
    }

    private static void logTests() {
        check("missing DLL classified",
                LogAnalyzer.analyze("err:module:import_dll Library MSVCP140.dll not found")
                        .get(0).finding() == LogAnalyzer.Finding.MISSING_DLL);
        check("anti-cheat classified",
                LogAnalyzer.analyze("EasyAntiCheat failed to load driver")
                        .stream().anyMatch(r -> r.finding() == LogAnalyzer.Finding.ANTI_CHEAT));
        check("device lost classified",
                LogAnalyzer.analyze("DXVK: VK_ERROR_DEVICE_LOST")
                        .stream().anyMatch(r -> r.finding() == LogAnalyzer.Finding.DXVK_DEVICE_LOST));
        check("OOM beats generic Vulkan",
                LogAnalyzer.analyze("VK_ERROR_OUT_OF_DEVICE_MEMORY")
                        .get(0).finding() == LogAnalyzer.Finding.OUT_OF_MEMORY);
        check("SIGILL classified",
                LogAnalyzer.analyze("box64: SIGILL illegal instruction")
                        .stream().anyMatch(r -> r.finding() == LogAnalyzer.Finding.BOX64_SIGILL));
        check("unimplemented Wine function classified",
                LogAnalyzer.analyze("fixme:d3d:unimplemented function")
                        .stream().anyMatch(r -> r.finding() == LogAnalyzer.Finding.WINE_UNIMPLEMENTED));
        check("empty log yields UNKNOWN",
                LogAnalyzer.analyze("").get(0).finding() == LogAnalyzer.Finding.UNKNOWN);
        String redacted = LogAnalyzer.redact(
                "user bob@example.com at 192.168.1.5 token=abc123 path /home/bob/game");
        check("redaction strips email/ip/token/path",
                !redacted.contains("bob@example.com") && !redacted.contains("192.168.1.5")
                        && !redacted.contains("abc123") && !redacted.contains("/home/bob"));
        check("default crash policy local-only + consent",
                LogAnalyzer.defaultCrashPolicy().localFileOnly()
                        && LogAnalyzer.defaultCrashPolicy().consentBeforeShare());
        checkThrows("cloud crash upload refused (planted)", IllegalArgumentException.class,
                () -> new LogAnalyzer.CrashPolicy(false, true, Set.of("appVersion")));
        checkThrows("identifier field refused", IllegalArgumentException.class,
                () -> new LogAnalyzer.CrashPolicy(true, true, Set.of("androidId")));
        checkThrows("Sentry DSN refused (planted)", IllegalArgumentException.class,
                () -> LogAnalyzer.assertNoUploadEndpoint("https://key@sentry.io/123"));
    }

    private static void streamingTests() {
        DeviceProfile a74 = DeviceProfile.oppoA74Reference();
        check("Apollo+Artemis matched pair",
                StreamingPair.pairing(StreamingPair.HostApp.APOLLO,
                        StreamingPair.ClientApp.ARTEMIS).compatible());
        StreamingPair.VirtualDisplay vd = StreamingPair.virtualDisplayFor(a74, 2400, 1080, 120);
        check("virtual display matches phone, refresh capped on weak",
                vd.matchesPhone() && vd.width() == 2400 && vd.refreshHz() == 60);
        check("H.264 allowed on A74",
                StreamingPair.codecRejection(a74, StreamingConfig.Codec.H264, false) == null);
        check("AV1 refused on A74 (NOT TESTED)",
                StreamingPair.codecRejection(a74, StreamingConfig.Codec.AV1, false) != null);
        check("HDR refused on A74",
                StreamingPair.codecRejection(a74, StreamingConfig.Codec.H264, true) != null);
        checkThrows("input-only forbids clipboard", IllegalArgumentException.class,
                () -> StreamingPair.validatePermissions(
                        Set.of(StreamingPair.Permission.VIEW, StreamingPair.Permission.CLIPBOARD), true));
        checkThrows("absurd bitrate refused on weak", IllegalArgumentException.class,
                () -> StreamingPair.validateBitrateMbps(a74, 500));
        check("Apollo Linux host note warns SudoVDA is Windows-only",
                StreamingPair.hostNotes(StreamingPair.HostApp.APOLLO,
                        StreamingConfig.HostKind.OWN_LINUX_PC).get(0).contains("Windows-only"));
    }

    private static void transferTests() {
        String fp = "b".repeat(64);
        SaveTransfer.LocalSendPeer peer =
                new SaveTransfer.LocalSendPeer("PC", fp, true, true);
        check("pinned fingerprint accepted",
                SaveTransfer.localSendPeerRejection(peer, fp) == null);
        check("changed fingerprint refused (possible impersonator)",
                SaveTransfer.localSendPeerRejection(peer, "c".repeat(64)) != null);
        checkThrows("LocalSend encryption off refused (planted)",
                IllegalArgumentException.class,
                () -> new SaveTransfer.LocalSendPeer("PC", fp, true, false));
        check("short croc code refused", SaveTransfer.crocCodeRejection("1234") != null);
        check("long mixed croc code accepted",
                SaveTransfer.crocCodeRejection("correct-horse-42-Battery") == null);
        check("public relay warning mentions metadata",
                SaveTransfer.crocRelayWarning(false).contains("metadata"));
        checkThrows("path traversal in transfer refused (planted)",
                IllegalArgumentException.class,
                () -> SaveTransfer.validateRelativePath("../evil/save.dat"));
        checkThrows("absolute path in transfer refused", IllegalArgumentException.class,
                () -> SaveTransfer.validateRelativePath("/etc/passwd"));
        String hash = "d".repeat(64);
        List<SaveTransfer.ManifestEntry> manifest =
                List.of(new SaveTransfer.ManifestEntry("save.dat", 10, hash));
        check("manifest verifies",
                SaveTransfer.verifyManifest(manifest, Map.of("save.dat", hash)) == null);
        check("manifest mismatch reported",
                SaveTransfer.verifyManifest(manifest, Map.of("save.dat", "e".repeat(64))) != null);
        check("missing file reported",
                SaveTransfer.verifyManifest(manifest, Map.of()) != null);
    }

    private static void touchTests() {
        List<TouchOverlayPolicy.Control> controls = List.of(
                new TouchOverlayPolicy.Control("stick-l", TouchOverlayPolicy.ControlKind.STICK,
                        0.02, 0.55, 0.22, 0.4, ""),
                new TouchOverlayPolicy.Control("btn-a", TouchOverlayPolicy.ControlKind.BUTTON,
                        0.85, 0.6, 0.12, 0.2, "A"),
                new TouchOverlayPolicy.Control("look", TouchOverlayPolicy.ControlKind.FPS_LOOK_AREA,
                        0.4, 0.1, 0.5, 0.4, ""));
        TouchOverlayPolicy.Layout layout = TouchOverlayPolicy.validateLayout("game-1", controls);
        check("valid layout accepted without overlap warnings", layout.warnings().isEmpty());
        List<TouchOverlayPolicy.Control> overlapping = List.of(
                new TouchOverlayPolicy.Control("b1", TouchOverlayPolicy.ControlKind.BUTTON,
                        0.5, 0.5, 0.2, 0.2, "A"),
                new TouchOverlayPolicy.Control("b2", TouchOverlayPolicy.ControlKind.BUTTON,
                        0.55, 0.55, 0.2, 0.2, "B"));
        check("overlap warned",
                !TouchOverlayPolicy.validateLayout("game-1", overlapping).warnings().isEmpty());
        checkThrows("17 buttons refused (RetroTouch limit)", IllegalArgumentException.class, () -> {
            java.util.List<TouchOverlayPolicy.Control> many = new java.util.ArrayList<>();
            for (int i = 0; i < 17; i++)
                many.add(new TouchOverlayPolicy.Control("b" + i,
                        TouchOverlayPolicy.ControlKind.BUTTON,
                        (i % 5) * 0.18, (i / 5) * 0.22, 0.1, 0.1, ""));
            TouchOverlayPolicy.validateLayout("game-1", many);
        });
        checkThrows("trademark skin label refused (planted)", IllegalArgumentException.class,
                () -> new TouchOverlayPolicy.Control("b1", TouchOverlayPolicy.ControlKind.BUTTON,
                        0.5, 0.5, 0.1, 0.1, "PlayStation cross"));
        checkThrows("off-screen control refused", IllegalArgumentException.class,
                () -> new TouchOverlayPolicy.Control("b1", TouchOverlayPolicy.ControlKind.BUTTON,
                        0.95, 0.5, 0.2, 0.1, "A"));
        check("gamepad hides overlay", !TouchOverlayPolicy.overlayVisible(true, false, false));
        check("forced on shows overlay", TouchOverlayPolicy.overlayVisible(true, true, false));
        TouchOverlayPolicy.OverlayAsset asset = new TouchOverlayPolicy.OverlayAsset(
                "generic-pad.png", "CC-BY-4.0", "libretro contributors", true);
        check("CC-BY notice line carries attribution + modification",
                asset.noticeLine().contains("CC-BY-4.0") && asset.noticeLine().contains("modified"));
        checkThrows("CC-BY asset without attribution refused", IllegalArgumentException.class,
                () -> new TouchOverlayPolicy.OverlayAsset("x.png", "CC-BY-4.0", "", false));
        checkThrows("non-CC-BY overlay asset refused", IllegalArgumentException.class,
                () -> new TouchOverlayPolicy.OverlayAsset("x.png", "GPL-3.0", "someone", false));
    }

    private static void frameTests() {
        List<FrameMetrics.Frame> frames = List.of(
                new FrameMetrics.Frame(0, 16, "game"),
                new FrameMetrics.Frame(16, 17, "game"),
                new FrameMetrics.Frame(33, 50, "game"),
                new FrameMetrics.Frame(83, 16, "game"));
        FrameMetrics.Summary s = FrameMetrics.summarize(frames, 60);
        check("jank frame counted", s.jankFrames() == 1);
        check("honest label says not in-game FPS", s.honestLabel().contains("not in-game FPS"));
        check("median computed", s.medianMs() == 16.5);
        check("empty frames safe", FrameMetrics.summarize(List.of(), 60).frameCount() == 0);
        FrameMetrics.PowerSample power = new FrameMetrics.PowerSample(41, 55, false, -500_000);
        check("watts estimated from current", Math.abs(power.estimatedWatts(4.0) - 2.0) < 0.001);
        check("unknown current gives NaN watts, not zero",
                Double.isNaN(new FrameMetrics.PowerSample(41, 55, false, 0).estimatedWatts(4.0)));
        String plan = FrameMetrics.perfettoTracePlan("com.dreamscape.dreamplay", 30);
        check("perfetto plan is dev-only with redaction note",
                plan.contains("developer toolbox only") && plan.contains("Redact"));
        checkThrows("perfetto bad package refused", IllegalArgumentException.class,
                () -> FrameMetrics.perfettoTracePlan("not a package", 30));
    }

    private static void deltaTests() {
        DeviceProfile a74 = DeviceProfile.oppoA74Reference();
        String h = "f".repeat(64);
        long chunk = DeltaUpdate.chunkBytesFor(a74);
        check("A74 chunk size bounded", chunk == 32L * 1024 * 1024);
        DeltaUpdate.Plan plan = DeltaUpdate.plan(a74, DeltaUpdate.Engine.ZSTD_PATCH_FROM,
                chunk, chunk + 1000,
                List.of(new String[]{h, h}, new String[]{h, h}), h, h);
        check("delta plan chunked with apply steps",
                plan.chunks().size() == 2 && plan.applySteps().stream()
                        .anyMatch(s -> s.contains("mark-good")));
        checkThrows("delta without hashes refused (planted)", IllegalArgumentException.class,
                () -> DeltaUpdate.plan(a74, DeltaUpdate.Engine.BSDIFF, 10, 10,
                        List.<String[]>of(new String[]{"", ""}), h, h));
        checkThrows("over-2GiB single-manifest refused (RAUC lesson)",
                IllegalArgumentException.class,
                () -> DeltaUpdate.plan(a74, DeltaUpdate.Engine.ZSTD_PATCH_FROM,
                        DeltaUpdate.TWO_GIB, DeltaUpdate.TWO_GIB + 1,
                        List.<String[]>of(new String[]{h, h}), h, h));
        DeltaUpdate.Slots slots = new DeltaUpdate.Slots("1.0.0", "1.0.0");
        slots.stage("1.1.0");
        slots.markBad();
        check("health failure keeps active version", slots.activeVersion().equals("1.0.0"));
        slots.stage("1.1.0");
        slots.markGood();
        check("mark-good promotes pending", slots.activeVersion().equals("1.1.0"));
        check("rollback returns to previous", slots.rollback().equals("1.0.0"));
        checkThrows("stage below anti-rollback floor refused", IllegalArgumentException.class,
                () -> new DeltaUpdate.Slots("2.0.0", "1.5.0").stage("1.4.0"));
        checkThrows("downgrade as update refused", IllegalArgumentException.class,
                () -> new DeltaUpdate.Slots("2.0.0", "1.0.0").stage("1.9.0"));
        check("version compare numeric", DeltaUpdate.compareVersions("1.10.0", "1.9.0") > 0);
        DeltaUpdate.Measurement zstd = new DeltaUpdate.Measurement(
                DeltaUpdate.Engine.ZSTD_PATCH_FROM, 1000, 500, 64L * 1024 * 1024, true);
        DeltaUpdate.Measurement bsdiffUnfuzzed = new DeltaUpdate.Measurement(
                DeltaUpdate.Engine.BSDIFF, 500, 400, 64L * 1024 * 1024, false);
        check("unfuzzed bsdiff loses despite smaller patch",
                DeltaUpdate.chooseEngine(zstd, bsdiffUnfuzzed, a74)
                        == DeltaUpdate.Engine.ZSTD_PATCH_FROM);
        DeltaUpdate.Measurement bsdiffFuzzed = new DeltaUpdate.Measurement(
                DeltaUpdate.Engine.BSDIFF, 500, 400, 64L * 1024 * 1024, true);
        check("fuzzed smaller bsdiff wins",
                DeltaUpdate.chooseEngine(zstd, bsdiffFuzzed, a74) == DeltaUpdate.Engine.BSDIFF);
    }

    private static void nativeEngineTests() {
        check("ScummVM plan isolated GPL with official Android port",
                NativeEnginePolicy.plan(NativeEnginePolicy.EngineKind.SCUMMVM).isolatedProcess()
                        && NativeEnginePolicy.plan(NativeEnginePolicy.EngineKind.SCUMMVM)
                        .officialAndroidPort());
        check("OpenMW plan admits no official Android port",
                !NativeEnginePolicy.plan(NativeEnginePolicy.EngineKind.OPENMW)
                        .officialAndroidPort());
        check("clean engine pack accepted",
                NativeEnginePolicy.componentPackRejection(
                        NativeEnginePolicy.EngineKind.SCUMMVM,
                        List.of("scummvm", "LICENSES/GPL-3.0.txt")) == null);
        check("game data in pack refused (planted)",
                NativeEnginePolicy.componentPackRejection(
                        NativeEnginePolicy.EngineKind.OPENMW,
                        List.of("openmw", "LICENSE", "Morrowind.bsa")) != null);
        check("pack without licence refused",
                NativeEnginePolicy.componentPackRejection(
                        NativeEnginePolicy.EngineKind.SCUMMVM, List.of("scummvm")) != null);
        check("Morrowind data detected by markers",
                NativeEnginePolicy.looksLikeGameData(NativeEnginePolicy.EngineKind.OPENMW,
                        List.of("Morrowind.esm", "Morrowind.bsa")));
        check("random folder not detected as game data",
                !NativeEnginePolicy.looksLikeGameData(NativeEnginePolicy.EngineKind.OPENMW,
                        List.of("readme.txt")));
        checkThrows("publisher-endorsement label refused", IllegalArgumentException.class,
                () -> NativeEnginePolicy.validateStoreLabel(
                        NativeEnginePolicy.EngineKind.OPENMW, "Official Morrowind by Bethesda"));
        check("user note says bring your own files",
                NativeEnginePolicy.userNote(NativeEnginePolicy.EngineKind.SCUMMVM)
                        .contains("your own game files"));
    }
}
