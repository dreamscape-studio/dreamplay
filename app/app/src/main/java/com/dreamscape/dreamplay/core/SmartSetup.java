package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Smart setup: pick a starting compat profile from what is known about a
 * game and the device, explain why in plain words, and — when a launch
 * fails — walk an ordered diagnostics fallback chain of safer profiles.
 *
 * <p>Honesty rules inherited from {@link DeviceProfile}: a DX12 game on a
 * device without DX12 yields {@code playable=false} with the reason, never a
 * quietly downgraded fake profile. Every fallback step is validated for the
 * device before it is offered, so the chain can never suggest modern DXVK
 * on an Adreno 610.
 */
public final class SmartSetup {
    private SmartSetup() {}

    public enum GameKind { GAME, OLD_JAVA, OFFICE }

    /** What the importer/probe knows about a game. DirectX 0 = unknown/none. */
    public record GameHints(String gameId, String gameName, Library.Platform platform,
                            GameKind kind, int directX, long minRamMb) {
        public GameHints {
            Objects.requireNonNull(platform, "platform");
            Objects.requireNonNull(kind, "kind");
            if (directX < 0 || directX > 12)
                throw new IllegalArgumentException("directX out of range: " + directX);
            if (minRamMb < 0) throw new IllegalArgumentException("minRamMb must be >= 0");
        }
    }

    /**
     * @param profile chosen profile, null iff {@code playable} is false
     * @param reasons plain-language explanation of every choice made
     * @param warnings things the user should know (heat, battery, RAM)
     */
    public record SetupPlan(boolean playable, CompatProfile profile, Preset preset,
                            List<String> reasons, List<String> warnings) {
        public SetupPlan {
            reasons = List.copyOf(reasons);
            warnings = List.copyOf(warnings);
            if (playable && profile == null)
                throw new IllegalArgumentException("playable plan needs a profile");
            if (!playable && profile != null)
                throw new IllegalArgumentException("unplayable plan must not carry a profile");
        }
    }

    /** One step of a fallback chain: a safer profile plus why it might help. */
    public record FallbackStep(String action, CompatProfile profile, String explanation) {}

    public static SetupPlan choose(DeviceProfile device, GameHints hints) {
        Objects.requireNonNull(device, "device");
        Objects.requireNonNull(hints, "hints");
        List<String> reasons = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        if (hints.minRamMb() > 0 && hints.minRamMb() > device.totalRamMb()) {
            return new SetupPlan(false, null, null,
                    List.of("This game needs about " + hints.minRamMb() + " MB of RAM; "
                            + "this device has " + device.totalRamMb() + " MB."),
                    List.of("It would very likely run out of memory and close."));
        }
        if (hints.directX() == 12 && !device.supportsDx12()) {
            return new SetupPlan(false, null, null,
                    List.of("This is a DirectX 12 game. " + device.gpuModel()
                            + " cannot run DirectX 12 (that needs a strong device "
                            + "with Vulkan 1.3+)."),
                    List.of("There is no safe fallback that makes a DX12 game run here."));
        }

        Preset preset = pickPreset(hints, reasons);
        CompatProfile base = CompatProfile.fromPreset(hints.gameId(), hints.gameName(), preset);
        // Record the game's real DirectX level, not the preset's: a DX8 game
        // on the DX9/Sarek preset is still a DX8 game (Sarek supports D3D8).
        if ((hints.directX() == 8 || hints.directX() == 10)
                && base.directX() != hints.directX()) {
            base = new CompatProfile(base.id(), base.gameName(), base.preset(),
                    base.engine(), base.graphicsPath(), hints.directX(),
                    base.width(), base.height(), base.fpsCap(), 0, base.notes());
        }
        // Linux Light on a weak tier: FEX there is unproven/heavy; Box64 is
        // the safer weak-tier engine. Labelled, never silent.
        if (preset == Preset.LINUX_LIGHT && device.effectiveTier() == DeviceTier.WEAK) {
            base = new CompatProfile(base.id(), base.gameName(), base.preset(),
                    Engine.BOX64, base.graphicsPath(), base.directX(),
                    base.width(), base.height(), base.fpsCap(), 0, base.notes());
            warnings.add("FEX on a weak-tier device is NOT VERIFIED yet; "
                    + "Box64 is used for Linux Light here.");
        }
        if (hints.directX() == 12) {
            base = new CompatProfile(hints.gameId(), hints.gameName(), null, Engine.BOX64,
                    GraphicsPath.VKD3D, 12, 1280, 720, 30, 0, "");
            reasons.add("DirectX 12 on a strong device: VKD3D at 1280x720, 30 FPS cap.");
        }

        // Device-shaped tuning. Weak or currently-throttled devices stay at
        // 720p-class / 30 FPS; strong cool devices may go to 1080p / 60.
        boolean weakNow = device.effectiveTier() == DeviceTier.WEAK;
        int width = base.width(), height = base.height(), fps = base.fpsCap();
        if (weakNow) {
            if (width > 1280) { width = 1280; height = 720; }
            if (fps == 0 || fps > 30) fps = 30;
            reasons.add(device.gpuModel() + " is a weak-tier GPU here: resolution capped "
                    + "at 1280x720 and FPS at 30 for stable frame times.");
        } else if (hints.directX() >= 9 && hints.kind() == GameKind.GAME) {
            width = 1920; height = 1080; fps = 60;
            reasons.add("Strong device: 1920x1080 with a 60 FPS cap.");
        }
        if (device.isThermallyThrottled())
            warnings.add("The phone is hot (" + Math.round(device.temperatureCelsius())
                    + "°C). Let it cool down, or expect slowdowns.");
        if (device.isBatteryCritical())
            warnings.add("Battery is below 15% and not charging. Plug in before playing.");

        CompatProfile tuned = new CompatProfile(base.id(), base.gameName(), base.preset(),
                base.engine(), base.graphicsPath(), base.directX(), width, height, fps,
                hints.minRamMb(), base.notes());
        CompatProfile resolved = tuned.resolvedFor(device);
        if (resolved.graphicsPath() != tuned.graphicsPath())
            reasons.add("Graphics path set to " + resolved.graphicsPath()
                    + " for " + device.gpuModel() + ".");
        else
            reasons.add("Graphics path " + resolved.graphicsPath()
                    + " suits " + device.gpuModel() + ".");
        reasons.add("Engine " + resolved.engine() + " for "
                + (hints.platform() == Library.Platform.LINUX ? "Linux" : "Windows") + " games.");
        return new SetupPlan(true, resolved, preset, reasons, warnings);
    }

    private static Preset pickPreset(GameHints hints, List<String> reasons) {
        if (hints.kind() == GameKind.OLD_JAVA) {
            reasons.add("Old Java game: Old Java 32-bit preset (WineD3D, 1024x768).");
            return Preset.OLD_JAVA_32;
        }
        if (hints.kind() == GameKind.OFFICE) {
            reasons.add("Office app: Office preset (WineD3D, 1280x800, 60 FPS).");
            return Preset.OFFICE;
        }
        if (hints.platform() == Library.Platform.LINUX) {
            reasons.add("Linux game: Linux Light preset (FEX engine).");
            return Preset.LINUX_LIGHT;
        }
        return switch (hints.directX()) {
            case 0, 7 -> {
                reasons.add("DirectDraw/old DirectX: DirectDraw preset on WineD3D "
                        + "(DXVK-Sarek/D7VK is the fallback if WineD3D fails).");
                yield Preset.DIRECT_DRAW;
            }
            case 8 -> {
                reasons.add("DirectX 8 game: DX9 preset on DXVK-Sarek, which supports D3D8.");
                yield Preset.DX9;
            }
            case 9, 10 -> {
                reasons.add("DirectX " + hints.directX() + " game: DX9 preset.");
                yield Preset.DX9;
            }
            case 11 -> {
                reasons.add("DirectX 11 game: DX11 Light preset.");
                yield Preset.DX11_LIGHT;
            }
            default -> {
                reasons.add("DirectX 12 game on a device that supports it.");
                yield Preset.DX11_LIGHT; // replaced by the VKD3D profile in choose()
            }
        };
    }

    /**
     * Ordered safer profiles to try after a failed launch, cheapest first.
     * Every step is validated for {@code device}; steps that would not run
     * on it are omitted rather than offered. An empty list means "no profile
     * change fixes this" (e.g. missing DLL, login failure) — the diagnosis
     * itself carries the fix for those.
     */
    public static List<FallbackStep> fallbackChain(CompatProfile current,
                                                   Diagnostics.Diagnosis diagnosis,
                                                   DeviceProfile device) {
        Objects.requireNonNull(current, "current");
        Objects.requireNonNull(diagnosis, "diagnosis");
        Objects.requireNonNull(device, "device");
        List<FallbackStep> steps = new ArrayList<>();
        switch (diagnosis.category()) {
            case VULKAN -> {
                if (current.directX() > 0 && current.directX() <= 7
                        && current.graphicsPath() == GraphicsPath.WINE_D3D)
                    addIfValid(steps, device, "Switch to DXVK-Sarek (D7VK)",
                            variant(current, GraphicsPath.DXVK_SAREK,
                                    current.width(), current.height(), current.fpsCap()),
                            "DXVK-Sarek implements DirectDraw/D3D7 via D7VK on Vulkan 1.1.");
                if (current.directX() <= 11
                        && current.graphicsPath() != GraphicsPath.WINE_D3D)
                    addIfValid(steps, device, "Switch to WineD3D",
                            variant(current, GraphicsPath.WINE_D3D,
                                    Math.min(current.width(), 1280),
                                    Math.min(current.height(), 720), 30),
                            "WineD3D needs no Vulkan, so it bypasses the Vulkan/DXVK failure.");
                if (device.vendor() == GpuVendor.ADRENO && device.isOldAdreno()
                        && current.graphicsPath() == GraphicsPath.DXVK_MODERN
                        && current.directX() >= 8 && current.directX() <= 11)
                    addIfValid(steps, device, "Switch to DXVK-Sarek",
                            variant(current, GraphicsPath.DXVK_SAREK,
                                    current.width(), current.height(), current.fpsCap()),
                            "Modern DXVK does not run on Adreno 6xx; Sarek is built for it.");
                addResolutionSteps(steps, current, device,
                        "Lower resolution to reduce GPU/driver load.");
            }
            case MEMORY, THERMAL -> {
                addResolutionSteps(steps, current, device,
                        diagnosis.category() == Diagnostics.Category.THERMAL
                                ? "Lower resolution and cap FPS to cut heat."
                                : "Lower resolution to cut memory use.");
                if (current.fpsCap() != 30)
                    addIfValid(steps, device, "Cap FPS at 30",
                            variant(current, current.graphicsPath(),
                                    current.width(), current.height(), 30),
                            "A 30 FPS cap cuts CPU/GPU load and heat.");
            }
            case JNI_JAVA -> {
                CompatProfile oldJava = CompatProfile.fromPreset(
                        current.id(), current.gameName(), Preset.OLD_JAVA_32);
                addIfValid(steps, device, "Use Old Java 32-bit preset", oldJava,
                        "Old Java games need the 32-bit WineD3D setup for JNI to load.");
            }
            case MISSING_DLL, NETWORK_LOGIN, UNKNOWN -> {
                // No profile change repairs a missing DLL or a login failure.
            }
        }
        // De-duplicate identical profiles, keep order.
        List<FallbackStep> out = new ArrayList<>();
        for (FallbackStep s : steps)
            if (out.stream().noneMatch(o -> o.profile().equals(s.profile()))) out.add(s);
        return List.copyOf(out);
    }

    private static void addResolutionSteps(List<FallbackStep> steps, CompatProfile current,
                                           DeviceProfile device, String why) {
        int[][] ladder = {{1280, 720}, {1024, 768}, {800, 600}};
        for (int[] r : ladder) {
            if (current.width() > r[0] || current.height() > r[1]) {
                addIfValid(steps, device, "Lower resolution to " + r[0] + "x" + r[1],
                        variant(current, current.graphicsPath(), r[0], r[1], 30), why);
                return; // one step down at a time; re-diagnose before going lower
            }
        }
    }

    private static CompatProfile variant(CompatProfile c, GraphicsPath path,
                                         int w, int h, int fps) {
        return new CompatProfile(c.id(), c.gameName(), c.preset(), c.engine(), path,
                c.directX(), w, h, fps, c.ramLimitMb(), c.notes());
    }

    private static void addIfValid(List<FallbackStep> steps, DeviceProfile device,
                                   String action, CompatProfile profile, String why) {
        try {
            profile.validateForDevice(device);
            steps.add(new FallbackStep(action, profile, why));
        } catch (IllegalArgumentException notRunnableHere) {
            // Never offer a fallback that cannot run on this device.
        }
    }
}
