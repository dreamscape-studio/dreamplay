package com.dreamscape.dreamplay.diag;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Adaptive setup: the initial plan plus a failure-driven re-setup chain.
 * Core {@code SmartSetup} picks the first profile; this lane decides what to
 * try <em>next</em> when a launch fails, using the LogAnalyzer root cause.
 *
 * <p>Invariants: a step already tried is never offered again; the chain is
 * finite and ends with an honest "no more safe steps" (empty), never a loop;
 * hard device rules hold at every step — Adreno 6xx never gets DX12/VKD3D or
 * modern DXVK, whatever the failure was; a DX12 game on a weak device is
 * unplayable from the start, not quietly downgraded.
 */
public final class SmartSetup {
    private SmartSetup() {}

    public enum Translator { BOX64, FEX, NONE }
    public enum Graphics { VKD3D, DXVK_MODERN, DXVK_SAREK, DXVK_LEGACY, WINED3D }

    /** Probe values supplied by the Android layer. Vulkan 0.0 = unknown/none. */
    public record DeviceCaps(String gpuModel, int vulkanMajor, int vulkanMinor,
                             long ramMb, int tempC, int batteryPct, boolean charging) {
        public DeviceCaps {
            if (gpuModel == null) gpuModel = "";
            if (ramMb < 0) throw new IllegalArgumentException("ramMb < 0");
        }
        boolean adreno6xx() {
            String g = gpuModel.toLowerCase(Locale.ROOT);
            return g.contains("adreno") && g.matches(".*adreno\\s*6\\d\\d.*");
        }
        boolean vulkanAtLeast(int maj, int min) {
            return vulkanMajor > maj || (vulkanMajor == maj && vulkanMinor >= min);
        }
        /** Modern DXVK: Vulkan 1.3+ and never Adreno 6xx (610 included). */
        public boolean supportsModernDxvk() {
            return !adreno6xx() && vulkanAtLeast(1, 3) && knownStrongGpu();
        }
        public boolean supportsDx12() {
            return supportsModernDxvk() && ramMb >= 8192;
        }
        private boolean knownStrongGpu() {
            String g = gpuModel.toLowerCase(Locale.ROOT);
            return g.matches(".*adreno\\s*[78]\\d\\d.*")
                    || g.matches(".*mali-g[7-9]\\d\\d.*")
                    || g.contains("xclipse 9") || g.contains("xclipse 1");
        }
        boolean hot() { return tempC >= 45; }
        boolean lowBattery() { return !charging && batteryPct > 0 && batteryPct < 15; }
    }

    /** directX 0 = unknown/none. */
    public record GameHints(String name, int directX, boolean arch64,
                            long minRamMb, boolean linuxNative) {
        public GameHints {
            if (directX < 0 || directX > 12)
                throw new IllegalArgumentException("directX out of range: " + directX);
        }
    }

    /**
     * @param stepId stable id recorded after each attempt so the chain never
     *               repeats itself ("initial", "lower-res", …)
     */
    public record Plan(boolean playable, String stepId, Translator translator,
                       Graphics graphics, int width, int height, int fpsCap,
                       List<String> reasons, List<String> warnings) {
        public Plan {
            reasons = List.copyOf(reasons);
            warnings = List.copyOf(warnings);
            if (!playable && graphics != null)
                throw new IllegalArgumentException("unplayable plan must not carry graphics");
        }
        static Plan unplayable(String reason, String warning) {
            return new Plan(false, "unplayable", Translator.NONE, null, 0, 0, 0,
                    List.of(reason), List.of(warning));
        }
    }

    public static Plan initial(DeviceCaps d, GameHints h) {
        if (h.minRamMb() > 0 && h.minRamMb() > d.ramMb())
            return Plan.unplayable("This game needs about " + h.minRamMb()
                    + " MB of RAM; this device has " + d.ramMb() + " MB.",
                    "It would very likely run out of memory and close.");
        if (h.directX() == 12 && !d.supportsDx12())
            return Plan.unplayable("This is a DirectX 12 game. " + d.gpuModel()
                    + " cannot run DirectX 12 (needs a strong GPU, Vulkan 1.3+, 8 GB RAM).",
                    "There is no safe fallback that makes a DX12 game run here.");

        List<String> reasons = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Translator tr = h.linuxNative() ? Translator.NONE : Translator.BOX64;
        reasons.add(h.linuxNative() ? "Native Linux game: no translator needed."
                : "Box64 translator (best compatibility first).");
        Graphics gfx = pickGraphics(d, h, reasons);
        int w = 1280, ht = 720, fps = 60;
        if (d.hot() || d.lowBattery() || d.ramMb() < 4096) {
            fps = 30;
            warnings.add(d.hot() ? "Device is hot (" + d.tempC() + "°C): capped at 30 FPS."
                    : d.lowBattery() ? "Battery low and unplugged: capped at 30 FPS."
                    : "Limited RAM: capped at 30 FPS.");
        }
        if (h.directX() == 0 && !h.linuxNative())
            warnings.add("DirectX version unknown; starting safe, Doctor can adjust after first launch.");
        return new Plan(true, "initial", tr, gfx, w, ht, fps, reasons, warnings);
    }

    private static Graphics pickGraphics(DeviceCaps d, GameHints h, List<String> reasons) {
        if (h.directX() == 12) { reasons.add("DX12 on a strong device: VKD3D."); return Graphics.VKD3D; }
        if (h.directX() >= 9) {
            if (d.supportsModernDxvk()) { reasons.add("DX" + h.directX() + ": modern DXVK."); return Graphics.DXVK_MODERN; }
            if (d.adreno6xx() && d.vulkanAtLeast(1, 1)) {
                reasons.add("DX" + h.directX() + " on Adreno 6xx: DXVK-Sarek (modern DXVK is not supported here).");
                return Graphics.DXVK_SAREK;
            }
            if (d.vulkanAtLeast(1, 1)) { reasons.add("DX" + h.directX() + ": DXVK-legacy."); return Graphics.DXVK_LEGACY; }
            reasons.add("No usable Vulkan: WineD3D."); return Graphics.WINED3D;
        }
        reasons.add(h.directX() == 0 ? "Unknown graphics API: WineD3D is the safe start."
                : "Old DirectX: WineD3D.");
        return Graphics.WINED3D;
    }

    /**
     * Next untried step after a failed launch, ordered by failure category:
     * memory/thermal → shrink first; Vulkan/shader → graphics downgrade
     * first; segfault → translator swap first. Empty = chain exhausted or
     * the game cannot run here at all; the UI must say so, not retry.
     */
    public static Optional<Plan> nextAfterFailure(DeviceCaps d, GameHints h,
            Set<String> triedStepIds, LogAnalyzer.Category failure) {
        Plan base = initial(d, h);
        if (!base.playable()) return Optional.empty();
        List<Plan> chain = chain(d, h, base, failure);
        for (Plan p : chain)
            if (!triedStepIds.contains(p.stepId())) return Optional.of(p);
        return Optional.empty();
    }

    private static List<Plan> chain(DeviceCaps d, GameHints h, Plan b,
                                    LogAnalyzer.Category failure) {
        Plan lowerRes = variant(b, "lower-res", b.translator(), b.graphics(),
                960, 540, Math.min(b.fpsCap(), 30),
                "Lower resolution (960x540) and 30 FPS cap: less memory and heat.");
        Plan gfxDown = null;
        Graphics down = downgrade(b.graphics());
        if (down != null && h.directX() != 12)
            gfxDown = variant(b, "graphics-downgrade", b.translator(), down,
                    b.width(), b.height(), b.fpsCap(),
                    "Graphics path " + b.graphics() + " → " + down + ": older, safer driver path.");
        Plan trSwap = null;
        if (!h.linuxNative())
            trSwap = variant(b, "translator-swap",
                    b.translator() == Translator.BOX64 ? Translator.FEX : Translator.BOX64,
                    b.graphics(), b.width(), b.height(), b.fpsCap(),
                    "Other translator (" + (b.translator() == Translator.BOX64 ? "FEX" : "Box64")
                            + "): some games crash on one and run on the other.");
        Plan safe = variant(b, "safe-mode", b.translator(), Graphics.WINED3D,
                800, 600, 30, "Safe mode: WineD3D at 800x600, 30 FPS. Slowest, most compatible.");
        if (h.directX() == 12) safe = null; // WineD3D cannot run DX12; never pretend.

        List<Plan> ordered = new ArrayList<>();
        if (failure == null) {
            addAll(ordered, lowerRes, gfxDown, trSwap, safe);
        } else switch (failure) {
            case OUT_OF_MEMORY, THERMAL, DISK_FULL -> addAll(ordered, lowerRes, safe, gfxDown, trSwap);
            case VULKAN, SHADER -> addAll(ordered, gfxDown, safe, lowerRes, trSwap);
            case SEGFAULT, UNKNOWN_FATAL -> addAll(ordered, trSwap, gfxDown, lowerRes, safe);
            default -> addAll(ordered, lowerRes, gfxDown, trSwap, safe);
        }
        // Hard-rule sweep: no step may exceed what the device supports.
        ordered.removeIf(p -> (p.graphics() == Graphics.DXVK_MODERN && !d.supportsModernDxvk())
                || (p.graphics() == Graphics.VKD3D && !d.supportsDx12()));
        return ordered;
    }

    private static void addAll(List<Plan> out, Plan... plans) {
        for (Plan p : plans) if (p != null) out.add(p);
    }

    private static Graphics downgrade(Graphics g) {
        return switch (g) {
            case DXVK_MODERN -> Graphics.DXVK_SAREK;
            case DXVK_SAREK, DXVK_LEGACY -> Graphics.WINED3D;
            case VKD3D, WINED3D -> null;
        };
    }

    private static Plan variant(Plan b, String step, Translator tr, Graphics gfx,
                                int w, int h, int fps, String reason) {
        return new Plan(true, step, tr, gfx, w, h, fps, List.of(reason), b.warnings());
    }
}
