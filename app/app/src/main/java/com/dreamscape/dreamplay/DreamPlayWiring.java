package com.dreamscape.dreamplay;

import com.dreamscape.dreamplay.compat2.EnginePreset;
import com.dreamscape.dreamplay.core.ContainerCloneExport;
import com.dreamscape.dreamplay.core.DeviceTier;
import com.dreamscape.dreamplay.core.DownloadManagerModel;
import com.dreamscape.dreamplay.core.DotNetMono;
import com.dreamscape.dreamplay.core.TouchOverlayLayoutModel;
import com.dreamscape.dreamplay.core.CoverCache;
import com.dreamscape.dreamplay.core.RemapModel;
import com.dreamscape.dreamplay.core.GamepadCalibration;
import com.dreamscape.dreamplay.core.PlaytimeBreaks;
import com.dreamscape.dreamplay.core.DiskGuardModel;
import com.dreamscape.dreamplay.core.ScreenshotGallery;
import com.dreamscape.dreamplay.core.TroubleshootTree;
import com.dreamscape.dreamplay.core.GraphicsProfile;
import com.dreamscape.dreamplay.core.LaunchOptionsModel;
import com.dreamscape.dreamplay.core.ManifestKeys;
import com.dreamscape.dreamplay.core.StoreAuth;
import com.dreamscape.dreamplay.core.SupplyChain;
import com.dreamscape.dreamplay.core.InputProfile;
import com.dreamscape.dreamplay.core.LinuxSurfacePolicy;
import com.dreamscape.dreamplay.diag.GameDoctor;
import com.dreamscape.dreamplay.diag.SignedFiles;
import com.dreamscape.dreamplay.diag.SmartSetup;
import com.dreamscape.dreamplay.input.InputRouter;
import com.dreamscape.dreamplay.mods.ModLayerStore;
import com.dreamscape.dreamplay.stream.SyncEngine;

import com.dreamscape.dreamplay.compat2.FileDetect;
import com.dreamscape.dreamplay.compat2.LaunchGuard;
import com.dreamscape.dreamplay.core.CommunityConfig;
import com.dreamscape.dreamplay.core.ComponentUpdates;
import com.dreamscape.dreamplay.core.DeviceProfile;
import com.dreamscape.dreamplay.core.Html5Runtime;
import com.dreamscape.dreamplay.core.LibraryUx;
import com.dreamscape.dreamplay.core.LocalModJournal;
import com.dreamscape.dreamplay.core.LogAnalyzer;
import com.dreamscape.dreamplay.core.LogSaveManager;
import com.dreamscape.dreamplay.core.RuntimeCatalog;
import com.dreamscape.dreamplay.core.SessionAnalyzer;
import com.dreamscape.dreamplay.core.SnapshotPolicy;
import com.dreamscape.dreamplay.core.StreamingConfig;
import com.dreamscape.dreamplay.core.TouchOverlayPolicy;
import com.dreamscape.dreamplay.core.WasmPluginPolicy;
import com.dreamscape.dreamplay.diag.Rollback;
import com.dreamscape.dreamplay.input.AccessibilityLayout;
import com.dreamscape.dreamplay.input.HudModel;
import com.dreamscape.dreamplay.input.ThermalBatteryGuard;
import com.dreamscape.dreamplay.mods.HostGate;
import com.dreamscape.dreamplay.mods.PluginSandbox;
import com.dreamscape.dreamplay.mods.WasmModuleInspector;
import com.dreamscape.dreamplay.stream.InMemorySyncTransport;
import com.dreamscape.dreamplay.stream.StreamSession;
import java.util.Map;
import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Composition root: the single place merged packages enter the user path.
 * Manual DI (no framework): DreamPlayActivity owns one instance and calls
 * these from real screens (Game/Auto Setup/Repair/Controls/Mods/Streaming/
 * Sync/Linux). Wiring gate requires every package below reachable from
 * DreamPlayActivity; an unused import does not pass.
 * dedupe/ duplicates (SmartSetup/Library/Preset/StorePolicy/LaunchGuard)
 * were archived 2026-12-31 after canonical-core selection (recoverable
 * from git history at app 56e0301); unique PerfHud relocated to core.
 * No second user path was ever given to the duplicates.
 */
public final class DreamPlayWiring {

    private final InputRouter inputRouter;

    public DreamPlayWiring() {
        this.inputRouter = new InputRouter(InputProfile.defaults("default", "Default"));
    }

    // compat2 -> Game/Auto Setup screen: preset + fallback chain shown to user
    public List<EnginePreset> enginePresets() {
        return List.of(EnginePreset.values());
    }

    public EnginePreset presetForDirectX(int directX, boolean oldJava) {
        if (oldJava) return EnginePreset.JAVA32;
        return switch (directX) {
            case 7, 8 -> EnginePreset.DIRECT_DRAW;
            case 11 -> EnginePreset.DX11;
            default -> EnginePreset.DX9;
        };
    }

    // diag -> Repair screen: real diagnosis, not a label
    public GameDoctor.Diagnosis diagnose(SmartSetup.DeviceCaps device,
                                         SmartSetup.GameHints game,
                                         GameDoctor.InstallState install) {
        return GameDoctor.diagnose(device, game, install, null);
    }

    public SmartSetup.Plan initialPlan(SmartSetup.DeviceCaps device,
                                       SmartSetup.GameHints game) {
        return SmartSetup.initial(device, game);
    }

    // input -> Controls/Overlay: unified frame poll + emergency release
    public InputRouter inputRouter() { return inputRouter; }

    public InputRouter.Frame pollInput() { return inputRouter.poll(); }

    public void releaseAllInput() { inputRouter.releaseAll(); }

    // stream -> Sync screen: encrypted sync over a real envelope file;
    // Streaming lifecycle lives in streamSession() below.

    public SyncEngine syncEngine(String deviceId, File envelopeFile,
                                 byte[] localData, long localRevision) {
        SyncEngine.Transport transport = new SyncEngine.Transport() {
            public Optional<String> fetchEnvelopeJson() {
                try {
                    return envelopeFile.isFile()
                            ? Optional.of(new String(java.nio.file.Files.readAllBytes(
                                    envelopeFile.toPath()), java.nio.charset.StandardCharsets.UTF_8))
                            : Optional.empty();
                } catch (java.io.IOException e) {
                    throw new SyncEngine.SyncException("Could not read sync envelope", e);
                }
            }
            public void storeEnvelopeJson(String json) {
                try {
                    java.nio.file.Files.write(envelopeFile.toPath(),
                            json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                } catch (java.io.IOException e) {
                    throw new SyncEngine.SyncException("Could not store sync envelope", e);
                }
            }
        };
        return new SyncEngine(deviceId, transport, localData);
    }

    // mods -> Mods screen: reversible layer store rooted in app storage
    public ModLayerStore modStore(Path gameDir, Path stateDir)
            throws java.io.IOException {
        return new ModLayerStore(gameDir, stateDir);
    }

    // core LinuxSurfacePolicy -> Linux screen: surface/runtime decision
    public LinuxSurfacePolicy.Plan linuxPlan(LinuxSurfacePolicy.Request request,
                                             DeviceTier tier) {
        return LinuxSurfacePolicy.decide(request, tier);
    }

    // core GraphicsProfile -> Auto Setup: tier-safe preset, never silent clamp
    public GraphicsProfile graphicsPreset(String gameId, boolean adreno610) {
        return GraphicsProfile.preset(gameId,
                adreno610 ? GraphicsProfile.GpuTier.ADRENO_610
                        : GraphicsProfile.GpuTier.ADRENO_HIGH,
                GraphicsProfile.Preset.BALANCED);
    }

    // core LaunchOptionsModel -> Game screen: argv-only, env allowlist
    public LaunchOptionsModel.Validation validateLaunchOptions(
            LaunchOptionsModel.LaunchOptions options) {
        return LaunchOptionsModel.validate(options, LaunchOptionsModel.Mode.SIMPLE, false,
                "/game", "/container");
    }

    public LaunchOptionsModel.LaunchOptions safeLaunchOptions() {
        return LaunchOptionsModel.presetOptions(LaunchOptionsModel.Preset.SAFE);
    }

    // core ContainerCloneExport -> Library: clone plan refuses overwrite/running
    public ContainerCloneExport.ClonePlan clonePlan(String sourceId, String name,
            String newId, long freeBytes, Set<String> existingIds) {
        return ContainerCloneExport.planClone(
                new ContainerCloneExport.Container(sourceId, name, false, List.of()),
                newId, name + " copy", freeBytes, existingIds, Set.of(name), false);
    }

    // core DiskGuardModel -> Repair/Library: safe-clean plan, never saves/games
    public DiskGuardModel.SimpleView diskGuard(long capacityBytes, long freeBytes) {
        DiskGuardModel guard = DiskGuardModel.withDefaults(
                DiskGuardModel.Mode.SIMPLE, capacityBytes);
        guard.refreshFreeSpace(freeBytes);
        return guard.simpleView();
    }

    // core TroubleshootTree -> Repair: offline first-aid, reversible first
    public List<String> troubleshootErrors() {
        return TroubleshootTree.defaultTree().validate();
    }

    public TroubleshootTree.Session troubleshootSession() {
        return TroubleshootTree.defaultTree().newSession();
    }

    // core ScreenshotGallery -> Game screen: capped, confirm-before-share/delete
    public ScreenshotGallery screenshotGallery(long capBytes) {
        return new ScreenshotGallery(capBytes);
    }

    // core PlaytimeBreaks -> Overlay: break reminders, never forced stop
    public PlaytimeBreaks playtimeBreaks() { return new PlaytimeBreaks(); }

    // core GamepadCalibration -> Controls: deadzone/curve presets
    public GamepadCalibration.Profile gamepadProfile(String controllerId) {
        return GamepadCalibration.Profile.preset(controllerId,
                GamepadCalibration.Preset.DEFAULT);
    }

    // core DownloadManagerModel -> Downloads: queue/resume/quarantine policy
    public DownloadManagerModel downloadManager() { return new DownloadManagerModel(); }

    // core TouchOverlayLayoutModel -> Controls: default layout + a11y warnings
    public TouchOverlayLayoutModel.Layout touchLayout(String gameId) {
        return TouchOverlayLayoutModel.defaultLayout(gameId);
    }

    // core CoverCache -> Library: capped cover cache, user covers protected
    public CoverCache coverCache() { return new CoverCache(64L << 20, 512); }

    // core RemapModel -> Controls: preset profile, hard conflicts detected
    public RemapModel.Profile remapProfile(String gameId) {
        return RemapModel.preset("DEFAULT", gameId);
    }

    // core ManifestKeys -> Profiles/Repair/Downloads: pinned-key verification.
    // No caller supplies a key; the pin is the trust root, fail closed.
    public com.dreamscape.dreamplay.core.CompatProfile verifySignedProfile(
            com.dreamscape.dreamplay.core.SignedProfile.Envelope envelope) {
        return ManifestKeys.verifyProfile(envelope);
    }

    public SignedFiles.TreeReport verifySignedTree(
            Path root, SignedFiles.SignedManifest signed) throws java.io.IOException {
        return SignedFiles.verifyTree(root, signed, ManifestKeys.publicKey());
    }

    public boolean verifySupplyChainManifest(SupplyChain.Manifest manifest,
                                             String signatureB64) {
        return ManifestKeys.verifySupplyChainDigest(manifest, signatureB64);
    }

    public String manifestKeyFingerprint() { return ManifestKeys.SPKI_SHA256; }

    // Integrations.StoreVault -> Stores screen: Keystore-only token vault.
    // Activity passes its Context; tokens never reach plain preferences and
    // every save/logout passes StoreAuth's Keystore-only gate.
    public Integrations.StoreVault storeVault(android.content.Context context) {
        return new Integrations.StoreVault(context);
    }

    public void saveStoreSession(android.content.Context context,
                                 StoreAuth.Session session) {
        StoreAuth.saveSession(storeVault(context), session);
    }

    public StoreAuth.Session storeSession(android.content.Context context,
                                          StoreAuth.Store store) {
        return storeVault(context).get(store);
    }

    public StoreAuth.LogoutPlan logoutStore(android.content.Context context,
                                            StoreAuth.Store store) {
        return StoreAuth.logout(storeVault(context), store);
    }

    // core DotNetMono -> Auto Setup/Repair: licence-gated .NET/Mono plan
    public DotNetMono.RepairPlan dotNetMonoPlan() {
        return DotNetMono.plan(new DotNetMono.Snapshot(
                DotNetMono.PrefixArch.WIN64, Set.of(), Set.of(), "", false, false),
                false, Set.of());
    }

    // ---- Deep screen wiring (2026-12-31): real inputs / honest empty
    // states per wire-screens snippets (core/input/mods-stream). Core
    // GameDoctor/LaunchGuard/FileDetect stay fully-qualified:
    // diag.GameDoctor and compat2.LaunchGuard/FileDetect are imported. ----

    private HudModel hud = new HudModel(60);
    private int hudTargetFps = 60;
    private final ThermalBatteryGuard thermalGuard = new ThermalBatteryGuard();

    // compat2/FileDetect -> Install: detect from real bytes, bounded read.
    // Manual loop, not InputStream.readNBytes (API 33+, minSdk is 26).
    public FileDetect.Detection detectGameFile(File file)
            throws java.io.IOException {
        byte[] head = new byte[FileDetect.MAX_SCAN_BYTES];
        int n = 0;
        try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
            int r;
            while (n < head.length && (r = in.read(head, n, head.length - n)) > 0)
                n += r;
        }
        return FileDetect.detect(java.util.Arrays.copyOf(head, n), file.getName());
    }

    // compat2/LaunchGuard -> Install: decision only, never a command line.
    // Real device facts; temperature/battery unknowns stay NaN/-1.
    public LaunchGuard.Decision launchDecision(FileDetect.Detection detection,
            EnginePreset chosen, DeviceProbe.Reading reading,
            boolean supports32Bit) {
        int vulkanMajor = 0, vulkanMinor = 0;
        try {
            String[] parts = reading.vulkanVersion().split("\\.");
            vulkanMajor = Integer.parseInt(parts[0]);
            if (parts.length > 1) vulkanMinor = Integer.parseInt(parts[1]);
        } catch (RuntimeException ignored) {}
        return LaunchGuard.check(detection, chosen, new LaunchGuard.DeviceFacts(
                vulkanMajor, vulkanMinor, Math.max(1, reading.totalRamMb()),
                supports32Bit, reading.temperatureCelsius(),
                reading.batteryPercent(), reading.charging()));
    }

    // diag/Rollback -> Repair: snapshot/verify/restore/prune a real tree.
    public Rollback.Snapshot snapshotTree(Path source, Path store, String label)
            throws java.io.IOException {
        return Rollback.create(source, store, label);
    }

    public List<Rollback.Snapshot> snapshots(Path store)
            throws java.io.IOException {
        return Rollback.list(store);
    }

    public SignedFiles.TreeReport verifySnapshot(Path snapshotDir)
            throws java.io.IOException {
        return Rollback.verify(snapshotDir);
    }

    public void restoreSnapshot(Path snapshotDir, Path target)
            throws java.io.IOException {
        Rollback.restore(snapshotDir, target);
    }

    public int pruneSnapshots(Path store, int keep) throws java.io.IOException {
        return Rollback.prune(store, keep);
    }

    // input/AccessibilityLayout -> Controls: problems + one-tap fix scale.
    public List<AccessibilityLayout.Problem> accessibilityProblems(
            InputProfile profile, double widthDp, double heightDp,
            double safeInsetFraction) {
        return AccessibilityLayout.validate(profile, widthDp, heightDp,
                safeInsetFraction);
    }

    public double suggestedTouchScale(InputProfile profile) {
        return AccessibilityLayout.suggestedTouchScale(profile);
    }

    // input/HudModel -> Overlay: real frame timestamps in, honest lines out.
    public void ensureHud(int targetFps) {
        int fps = Math.max(10, Math.min(240, targetFps));
        if (fps != hudTargetFps) { hudTargetFps = fps; hud = new HudModel(fps); }
    }

    public void hudFrame(long epochMilli) { hud.onFrame(epochMilli); }

    public HudModel.FrameStats hudStats() { return hud.stats(); }

    public List<String> hudLines(HudModel.Settings settings,
            HudModel.Sensors sensors, long nowMilli) {
        return hud.lines(settings, sensors, nowMilli);
    }

    public void resetHud() { hud.reset(); }

    // input/ThermalBatteryGuard -> Overlay/Home: advice only, never applied.
    public ThermalBatteryGuard.Reading thermalSample(long epochMilli,
            double temperatureCelsius, int batteryPercent, boolean charging) {
        return thermalGuard.onSample(epochMilli, temperatureCelsius,
                batteryPercent, charging);
    }

    public ThermalBatteryGuard.Level thermalLevel() {
        return thermalGuard.level();
    }

    // mods -> Plugins screen: last admission + its live host gate.
    // Admission is inspection only; no WASM runtime is bundled, so
    // nothing here executes plugin code.
    private PluginSandbox.Admission lastAdmission;
    private HostGate hostGate;
    private String hostGatePluginId;

    // mods/WasmModuleInspector -> Plugins: structural inspection.
    // Throws WasmModuleInspector.Rejected on anything malformed/oversized.
    public WasmModuleInspector.ModuleInfo inspectPlugin(byte[] wasm) {
        return WasmModuleInspector.inspect(wasm);
    }

    /**
     * Full admission: policy decision + import/memory/start/export gate
     * (PluginSandbox), then a live HostGate bound to that exact decision.
     * The fetcher is null on purpose: HostGate's default refuses, so a
     * granted NETWORK capability still has no transport in this build.
     * Any previous gate is revoked first; at most one plugin is admitted.
     * Admission is NOT execution: no WASM runtime is bundled.
     */
    public synchronized PluginSandbox.Admission admitPlugin(
            byte[] wasm, WasmPluginPolicy.PluginManifest manifest,
            Set<WasmPluginPolicy.Capability> userGrants, Path storageRoot,
            Map<String, String> gameMetadata,
            Map<String, String> saveMetadata) throws java.io.IOException {
        PluginSandbox.Admission admission =
                PluginSandbox.admit(wasm, manifest, userGrants);
        if (hostGate != null) hostGate.revoke();
        hostGate = new HostGate(manifest, admission.decision(), storageRoot,
                gameMetadata, saveMetadata, null);
        hostGatePluginId = manifest.id();
        lastAdmission = admission;
        return admission;
    }

    public synchronized PluginSandbox.Admission lastAdmission() {
        return lastAdmission;
    }

    public synchronized HostGate hostGate() { return hostGate; }

    public synchronized String hostGatePluginId() { return hostGatePluginId; }

    /**
     * Immediate revocation on any grant change / Revoke button. The gate
     * object stays readable (strikes/notifications) but every further
     * host call is refused; re-admission requires re-importing.
     */
    public synchronized void revokeHostGate(String pluginId) {
        if (hostGate != null && (pluginId == null
                || pluginId.equals(hostGatePluginId))) {
            hostGate.revoke();
        }
    }

    // stream -> Streaming screen: lifecycle wrapper over the saved host
    // config. Fingerprint detects saved-config changes (StreamingConfig
    // has no equals()).
    private StreamSession streamSession;
    private String streamFingerprint;

    /**
     * Streaming lifecycle for the saved host config, or null if no host
     * is saved and none was created yet. Recreates the session when the
     * saved config changes (e.g. attemptPairing saved PAIRED), except
     * while EMERGENCY_STOPPED: the latch must survive refresh and only
     * resetEmergency(ownerConfirmed=true) clears it.
     */
    public synchronized StreamSession streamSession(StreamingConfig saved) {
        if (saved == null) return streamSession;
        String fingerprint = saved.hostName() + "|" + saved.address() + "|"
                + saved.port() + "|" + saved.pairingState() + "|"
                + saved.bitrateMbps();
        if (streamSession == null) {
            streamSession = new StreamSession(saved);
            streamFingerprint = fingerprint;
        } else if (!fingerprint.equals(streamFingerprint)) {
            if (streamSession.state()
                    == StreamSession.State.EMERGENCY_STOPPED) {
                // Saved config already carries the revoked pairing;
                // keep the latched session, just track the new config.
                streamFingerprint = fingerprint;
            } else {
                streamSession = new StreamSession(saved);
                streamFingerprint = fingerprint;
            }
        }
        return streamSession;
    }

    /** Local sync self-check result: engine + its ephemeral transport. */
    public record SyncSelfCheck(SyncEngine engine,
                                InMemorySyncTransport transport) {}

    /**
     * Local self-check ONLY: a SyncEngine over an in-memory transport.
     * Nothing leaves the phone and nothing is persisted; the envelope
     * dies with the returned object. Never present as a sync/backup.
     */
    public SyncSelfCheck syncSelfCheck(String deviceId, byte[] payload) {
        InMemorySyncTransport transport = new InMemorySyncTransport();
        return new SyncSelfCheck(
                new SyncEngine(deviceId, transport, payload), transport);
    }

    // CommunityConfig -> Game/Auto Setup: diff shown first, merge only
    // after pinned-key verification upstream (verifySignedProfile).
    public CommunityConfig.Diff communityDiff(Map<String, String> local,
            Map<String, String> incoming) {
        return CommunityConfig.diff(local, incoming);
    }

    public CommunityConfig.MergeResult communityMerge(
            Map<String, String> local, Map<String, String> incoming,
            Set<String> pinnedKeys, boolean signatureVerified) {
        return CommunityConfig.merge(local, incoming, pinnedKeys,
                signatureVerified);
    }

    public Map<String, String> communityUndo(Map<String, String> merged,
            Map<String, String> undo) {
        return CommunityConfig.undo(merged, undo);
    }

    // core GameDoctor -> Repair: log + current config + real device.
    public com.dreamscape.dreamplay.core.GameDoctor.Plan coreDoctor(
            String logText, Map<String, String> config,
            DeviceProfile device) {
        return com.dreamscape.dreamplay.core.GameDoctor.examine(
                logText, config, device);
    }

    public Map<String, String> doctorApply(Map<String, String> config,
            com.dreamscape.dreamplay.core.GameDoctor.Fix fix) {
        return com.dreamscape.dreamplay.core.GameDoctor.apply(config, fix);
    }

    public Map<String, String> doctorRevert(Map<String, String> config,
            com.dreamscape.dreamplay.core.GameDoctor.Fix fix) {
        return com.dreamscape.dreamplay.core.GameDoctor.revert(config, fix);
    }

    // Html5Runtime -> Game: classify real folder paths, sandbox plan.
    public Html5Runtime.Kind classifyHtml5(List<String> paths) {
        return Html5Runtime.classify(paths);
    }

    public Html5Runtime.Plan html5Plan(String gameId, String entry,
            Html5Runtime.Kind kind) {
        return Html5Runtime.plan(gameId, entry, kind);
    }

    // core LaunchGuard -> Game: ranked real executables + A: check.
    public List<com.dreamscape.dreamplay.core.LaunchGuard.Candidate>
            rankLaunch(List<com.dreamscape.dreamplay.core.LaunchGuard
                    .Candidate> candidates, boolean javaTitle) {
        return com.dreamscape.dreamplay.core.LaunchGuard.rank(
                candidates, javaTitle);
    }

    public com.dreamscape.dreamplay.core.LaunchGuard.LaunchPlan launchPlan(
            com.dreamscape.dreamplay.core.LaunchGuard.Candidate exe,
            boolean javaTitle) {
        return com.dreamscape.dreamplay.core.LaunchGuard.plan(exe, javaTitle);
    }

    /** Null = A: correct; caller passes "" target when not recorded. */
    public String driveABlock(String mappedTarget, String gameFolder) {
        return com.dreamscape.dreamplay.core.LaunchGuard.driveAMismatch(
                mappedTarget, gameFolder);
    }

    // LibraryUx -> Library/Game: rating from scanned files + device.
    public LibraryUx.Rating libraryRating(
            com.dreamscape.dreamplay.core.FileDetect.Result detect,
            DeviceProfile device, boolean deviceTested) {
        return LibraryUx.rate(detect, device, deviceTested);
    }

    public int libraryFpsCap(LibraryUx.NamedPreset preset,
            DeviceProfile device) {
        return LibraryUx.fpsCapFor(preset, device);
    }

    public List<String> libraryGameTabs() { return LibraryUx.GAME_TABS; }

    public List<String> librarySidebarActions() {
        return LibraryUx.SIDEBAR_ACTIONS;
    }

    // LocalModJournal -> Mods: conflict-checked deployment + rollback.
    public LocalModJournal.Deployment modJournalPlan(
            List<LocalModJournal.Entry> current,
            List<LocalModJournal.Entry> incoming) {
        return LocalModJournal.plan(current, incoming);
    }

    public List<String> modRollbackSteps(
            List<LocalModJournal.Entry> journal, String modId) {
        return LocalModJournal.rollbackSteps(journal, modId);
    }

    // core LogAnalyzer -> Repair: findings, redaction, crash policy.
    public List<LogAnalyzer.Result> analyzeLog(String logText) {
        return LogAnalyzer.analyze(logText);
    }

    public String redactLog(String logText) {
        return LogAnalyzer.redact(logText);
    }

    public LogAnalyzer.CrashPolicy crashPolicy() {
        return LogAnalyzer.defaultCrashPolicy();
    }

    public void assertNoCrashUpload(String endpoint) {
        LogAnalyzer.assertNoUploadEndpoint(endpoint);
    }

    // LogSaveManager -> Game/Repair: per-game log files, save backup.
    public String logFolderFor(String gameId) {
        return LogSaveManager.logFolder(gameId);
    }

    public String logFileFor(String gameId, LogSaveManager.Channel channel,
            long epochMilli) {
        return LogSaveManager.logFile(gameId, channel, epochMilli);
    }

    public String exportLog(String rawLog, int maxChars) {
        return LogSaveManager.exportText(rawLog, maxChars);
    }

    public List<LogSaveManager.SaveCandidate> scanSaves(List<String> paths) {
        return LogSaveManager.scanSaves(paths);
    }

    public List<String> saveBackupPlan(String gameId,
            List<LogSaveManager.SaveCandidate> saves) {
        return LogSaveManager.backupPlan(gameId, saves);
    }

    // RuntimeCatalog -> Downloads: only entries with exact licence +
    // hash + size can be constructed; see runtimeEntry() null cases.
    public List<RuntimeCatalog.Entry> usableRuntimes(
            List<RuntimeCatalog.Entry> catalog, DeviceProfile device) {
        return RuntimeCatalog.usableFor(catalog, device);
    }

    public String runtimeRejection(RuntimeCatalog.Entry entry,
            DeviceProfile device) {
        return RuntimeCatalog.rejectionFor(entry, device);
    }

    /**
     * Catalog entry from a real installed/verified component, or null
     * when it cannot be stated honestly: size unknown (0), or licence
     * not exact in docs/THIRD_PARTY_NOTICES.md (VKD3D "LGPL-2.1 mostly",
     * GPU driver layer/Turnip "mostly MIT, per-file exceptions").
     * sha256 field carries the verified manifest digest (label it so).
     * gpuClass ANY: ComponentVersion records vendors, not GPU class;
     * min-Vulkan + old-Adreno kind rules still gate in rejectionFor().
     */
    public RuntimeCatalog.Entry runtimeEntry(
            ComponentUpdates.ComponentVersion v) {
        if (v == null || v.sizeBytes() <= 0) return null;
        RuntimeCatalog.Kind kind;
        String licence;
        switch (v.component()) {
            case WINE -> { kind = RuntimeCatalog.Kind.WINE;
                    licence = "LGPL-2.1-or-later"; }
            case BOX64 -> { kind = RuntimeCatalog.Kind.BOX64;
                    licence = "MIT"; }
            case FEX -> { kind = RuntimeCatalog.Kind.FEX;
                    licence = "MIT"; }
            case DXVK_SAREK, DXVK_LEGACY, DXVK_MODERN -> {
                    kind = RuntimeCatalog.Kind.DXVK; licence = "Zlib"; }
            default -> { return null; } // VKD3D, GPU_DRIVER_LAYER
        }
        return new RuntimeCatalog.Entry(kind, v.version(),
                v.manifestDigest(), v.sizeBytes(), licence,
                RuntimeCatalog.GpuClass.ANY,
                v.minVulkanMajor(), v.minVulkanMinor());
    }

    public List<RuntimeCatalog.Entry> runtimeCatalog(
            java.util.Collection<ComponentUpdates.ComponentVersion> versions) {
        List<RuntimeCatalog.Entry> out = new java.util.ArrayList<>();
        for (ComponentUpdates.ComponentVersion v : versions) {
            RuntimeCatalog.Entry e = runtimeEntry(v);
            if (e != null) out.add(e);
        }
        return List.copyOf(out);
    }

    // SessionAnalyzer -> Game/Overlay: measured session only.
    public SessionAnalyzer.Report sessionReport(
            SessionAnalyzer.Session session) {
        return SessionAnalyzer.analyze(session);
    }

    public String redactSessionText(String text) {
        return SessionAnalyzer.redact(text);
    }

    // SnapshotPolicy -> Game/Repair: retention, key ref, standby slot.
    public List<String> snapshotPrunePlan(
            List<SnapshotPolicy.Snapshot> snapshots, int keepNewest) {
        return SnapshotPolicy.prunePlan(snapshots, keepNewest);
    }

    public String snapshotKeyReference(String ref) {
        return SnapshotPolicy.validateKeyReference(ref);
    }

    public void assertSnapshotMethod(String method) {
        SnapshotPolicy.assertSnapshotMethodAllowed(method);
    }

    public boolean snapshotExcluded(String relativePath) {
        return SnapshotPolicy.isExcludedFromSnapshot(relativePath);
    }

    public SnapshotPolicy.StandbySlot standbySlot(Path containerRoot) {
        return new SnapshotPolicy.StandbySlot(containerRoot);
    }

    // TouchOverlayPolicy -> Controls/Overlay: exact layout geometry.
    public TouchOverlayPolicy.Layout touchOverlayLayout(String gameId,
            List<TouchOverlayPolicy.Control> controls) {
        return TouchOverlayPolicy.validateLayout(gameId, controls);
    }

    public boolean touchOverlayVisible(boolean gamepadConnected,
            boolean userForcedOn, boolean userForcedOff) {
        return TouchOverlayPolicy.overlayVisible(gamepadConnected,
                userForcedOn, userForcedOff);
    }

    public String validateOverlayLabel(String label) {
        return TouchOverlayPolicy.validateLabel(label);
    }
}
