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
import com.dreamscape.dreamplay.stream.PairingManager;
import com.dreamscape.dreamplay.stream.SyncEngine;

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

    private final PairingManager pairing = new PairingManager();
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

    // stream -> Streaming/Sync screens: pairing lifecycle + encrypted sync
    public PairingManager pairing() { return pairing; }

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
}
