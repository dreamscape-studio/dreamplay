package com.dreamscape.dreamplay.core;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Immutable, Android-free description of a device and the explicit rules that
 * turn it into a graphics-path decision.
 *
 * <p>Reference device: OPPO A74, Adreno 610. Hard rules for that class:
 * no DirectX 12, no VKD3D, no modern DXVK. DX9/DX11 go through DXVK-Sarek
 * (the fork aimed at old Adreno drivers); DirectDraw/old titles use WineD3D.
 *
 * <p>The Android layer is expected to fill this from real probes (GL renderer
 * string, Vulkan version, ActivityManager memory, battery/thermal sensors).
 * This class only parses plain strings/numbers so it is unit-testable on a JVM.
 */
public final class DeviceProfile {
    private static final Pattern ADRENO_MODEL = Pattern.compile("adreno\\D*(\\d{3,4})");
    private static final Pattern MALI_MODEL = Pattern.compile("mali[- ]?([a-z]?\\d{2,3})");
    private static final Pattern XCLIPSE_MODEL = Pattern.compile("xclipse\\D*(\\d{3,4})");

    private final GpuVendor vendor;
    private final String gpuModel;      // e.g. "Adreno 610"; never null, may be "Unknown"
    private final int gpuSeries;        // e.g. 610 for Adreno 610; -1 if unknown
    private final int vulkanMajor;      // 0,0 = no Vulkan
    private final int vulkanMinor;
    private final long totalRamMb;
    private final double temperatureCelsius; // NaN = unknown
    private final int batteryPercent;        // -1 = unknown, else 0..100
    private final boolean charging;

    public DeviceProfile(GpuVendor vendor, String gpuModel, int gpuSeries,
                         int vulkanMajor, int vulkanMinor, long totalRamMb,
                         double temperatureCelsius, int batteryPercent, boolean charging) {
        this.vendor = Objects.requireNonNull(vendor, "vendor");
        this.gpuModel = (gpuModel == null || gpuModel.isBlank()) ? "Unknown" : gpuModel.trim();
        this.gpuSeries = gpuSeries;
        if (vulkanMajor < 0 || vulkanMinor < 0) throw new IllegalArgumentException("Vulkan version must be >= 0");
        this.vulkanMajor = vulkanMajor;
        this.vulkanMinor = vulkanMinor;
        if (totalRamMb <= 0) throw new IllegalArgumentException("totalRamMb must be > 0");
        this.totalRamMb = totalRamMb;
        this.temperatureCelsius = temperatureCelsius;
        if (batteryPercent < -1 || batteryPercent > 100)
            throw new IllegalArgumentException("batteryPercent must be -1 (unknown) or 0..100");
        this.batteryPercent = batteryPercent;
        this.charging = charging;
    }

    /**
     * Build from probe strings, e.g. renderer "Adreno (TM) 610",
     * vulkanVersion "1.1.128" or "1.3" or null/"" for none.
     */
    public static DeviceProfile fromProbes(String gpuRenderer, String vulkanVersion, long totalRamMb,
                                           double temperatureCelsius, int batteryPercent, boolean charging) {
        String r = gpuRenderer == null ? "" : gpuRenderer.trim();
        String low = r.toLowerCase(Locale.ROOT);
        GpuVendor vendor;
        int series = -1;
        String model = r.isEmpty() ? "Unknown" : r;
        if (low.contains("adreno")) {
            vendor = GpuVendor.ADRENO;
            Matcher m = ADRENO_MODEL.matcher(low);
            if (m.find()) { series = Integer.parseInt(m.group(1)); model = "Adreno " + series; }
        } else if (low.contains("mali")) {
            vendor = GpuVendor.MALI;
            Matcher m = MALI_MODEL.matcher(low);
            if (m.find()) {
                String g = m.group(1).replaceAll("[^0-9]", "");
                if (!g.isEmpty()) series = Integer.parseInt(g);
                model = "Mali-" + m.group(1).toUpperCase(Locale.ROOT);
            }
        } else if (low.contains("xclipse")) {
            vendor = GpuVendor.XCLIPSE;
            Matcher m = XCLIPSE_MODEL.matcher(low);
            if (m.find()) { series = Integer.parseInt(m.group(1)); model = "Xclipse " + series; }
        } else {
            vendor = GpuVendor.OTHER;
        }
        int[] vk = parseVulkan(vulkanVersion);
        return new DeviceProfile(vendor, model, series, vk[0], vk[1], totalRamMb,
                temperatureCelsius, batteryPercent, charging);
    }

    /** Reference weak device used across tests and presets: OPPO A74 class. */
    public static DeviceProfile oppoA74Reference() {
        return fromProbes("Adreno (TM) 610", "1.1", 6144, 36.0, 80, false);
    }

    private static int[] parseVulkan(String v) {
        if (v == null || v.isBlank()) return new int[]{0, 0};
        String[] p = v.trim().split("\\.");
        try {
            int major = Integer.parseInt(p[0].replaceAll("[^0-9]", ""));
            int minor = p.length > 1 ? Integer.parseInt(p[1].replaceAll("[^0-9]", "")) : 0;
            return new int[]{major, minor};
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Unparseable Vulkan version: " + v, e);
        }
    }

    public GpuVendor vendor() { return vendor; }
    public String gpuModel() { return gpuModel; }
    public int gpuSeries() { return gpuSeries; }
    public int vulkanMajor() { return vulkanMajor; }
    public int vulkanMinor() { return vulkanMinor; }
    public long totalRamMb() { return totalRamMb; }
    public double temperatureCelsius() { return temperatureCelsius; }
    public int batteryPercent() { return batteryPercent; }
    public boolean charging() { return charging; }

    public boolean hasVulkan() { return vulkanMajor > 0; }

    public boolean vulkanAtLeast(int major, int minor) {
        return vulkanMajor > major || (vulkanMajor == major && vulkanMinor >= minor);
    }

    /** Old Adreno (6xx and below, incl. 610): Sarek territory, never modern DXVK. */
    public boolean isOldAdreno() {
        return vendor == GpuVendor.ADRENO && gpuSeries > 0 && gpuSeries < 700;
    }

    public boolean isThermallyThrottled() {
        return !Double.isNaN(temperatureCelsius) && temperatureCelsius >= 45.0;
    }

    public boolean isBatteryCritical() {
        return batteryPercent >= 0 && batteryPercent < 15 && !charging;
    }

    /**
     * Hardware tier, ignoring momentary heat/battery. STRONG requires all of:
     * Vulkan 1.3+, at least 8 GB RAM, and a GPU that can run modern DXVK.
     * Everything else (incl. every Adreno 6xx) is WEAK. Deliberately strict:
     * misclassifying weak as strong breaks games; the reverse only costs FPS.
     */
    public DeviceTier tier() {
        if (totalRamMb < 8192) return DeviceTier.WEAK;
        if (!vulkanAtLeast(1, 3)) return DeviceTier.WEAK;
        if (!supportsModernDxvk()) return DeviceTier.WEAK;
        return DeviceTier.STRONG;
    }

    /** Tier right now: heat or a dying battery demotes a strong device to weak. */
    public DeviceTier effectiveTier() {
        if (isThermallyThrottled() || isBatteryCritical()) return DeviceTier.WEAK;
        return tier();
    }

    /**
     * Modern DXVK (2.x) needs Vulkan 1.3 and a driver that is not old Adreno.
     * Adreno 610 is excluded explicitly, even if a probe claims Vulkan 1.3.
     */
    public boolean supportsModernDxvk() {
        if (!vulkanAtLeast(1, 3)) return false;
        if (isOldAdreno()) return false;
        return switch (vendor) {
            case ADRENO -> gpuSeries >= 730;
            case MALI -> gpuSeries >= 710;   // Mali-G710 class and up
            case XCLIPSE -> gpuSeries >= 920;
            case OTHER -> false;             // unknown GPU: never assume modern
        };
    }

    /** DX12 via VKD3D: strong tier only. Adreno 610 can never satisfy this. */
    public boolean supportsDx12() {
        return tier() == DeviceTier.STRONG && supportsModernDxvk() && vulkanAtLeast(1, 3);
    }

    /**
     * Choose a graphics path for a DirectX level (0 = no/unknown D3D,
     * 7/8/9/10/11/12). Throws instead of silently downgrading DX12, so the UI
     * can tell the user the game cannot run on this device.
     */
    public GraphicsPath chooseGraphicsPath(int directX) {
        if (directX < 0 || directX > 12) throw new IllegalArgumentException("directX out of range: " + directX);
        if (directX == 12) {
            if (!supportsDx12())
                throw new UnsupportedGraphicsException(
                        "DirectX 12 is not supported on " + gpuModel
                        + " (needs a strong device with Vulkan 1.3+; this device is "
                        + tier() + ", Vulkan " + vulkanMajor + "." + vulkanMinor + ")");
            return GraphicsPath.VKD3D;
        }
        if (directX <= 7) return GraphicsPath.WINE_D3D; // DirectDraw / very old D3D
        // DX8..DX11
        if (!vulkanAtLeast(1, 1)) return GraphicsPath.WINE_D3D;
        if (supportsModernDxvk() && effectiveTier() == DeviceTier.STRONG) return GraphicsPath.DXVK_MODERN;
        if (vendor == GpuVendor.ADRENO) return GraphicsPath.DXVK_SAREK; // incl. 610
        return GraphicsPath.DXVK_LEGACY; // old Mali / Xclipse / unknown with Vulkan 1.1+
    }

    /** Validate an explicitly requested path; returns null if allowed, else the reason. */
    public String graphicsPathRejection(GraphicsPath path, int directX) {
        Objects.requireNonNull(path, "path");
        if (directX == 12 && path != GraphicsPath.VKD3D)
            return "DirectX 12 requires VKD3D, not " + path;
        if (path == GraphicsPath.VKD3D) {
            if (directX != 12) return "VKD3D is only for DirectX 12";
            if (!supportsDx12()) return "DirectX 12 / VKD3D is not supported on " + gpuModel;
        }
        if (path == GraphicsPath.DXVK_MODERN && !supportsModernDxvk())
            return "Modern DXVK is not supported on " + gpuModel
                    + " (needs Vulkan 1.3+ and a modern GPU; Adreno 6xx uses DXVK-Sarek)";
        if ((path == GraphicsPath.DXVK_SAREK || path == GraphicsPath.DXVK_LEGACY
                || path == GraphicsPath.DXVK_MODERN) && !vulkanAtLeast(1, 1))
            return path + " needs Vulkan 1.1+, this device reports "
                    + vulkanMajor + "." + vulkanMinor;
        if (path != GraphicsPath.WINE_D3D && path != GraphicsPath.DXVK_SAREK
                && directX > 0 && directX <= 7)
            return "DirectDraw/DX7 titles use WineD3D or DXVK-Sarek (D7VK), not " + path;
        if (path == GraphicsPath.DXVK_SAREK && vendor != GpuVendor.ADRENO && directX <= 7)
            return "D7VK via DXVK-Sarek is the Adreno build; " + gpuModel
                    + " uses WineD3D for DirectDraw/DX7";
        return null;
    }

    public boolean allowsGraphicsPath(GraphicsPath path, int directX) {
        return graphicsPathRejection(path, directX) == null;
    }

    @Override public String toString() {
        return gpuModel + " [" + vendor + "], Vulkan " + vulkanMajor + "." + vulkanMinor
                + ", RAM " + totalRamMb + " MB, tier " + tier()
                + (isThermallyThrottled() ? ", THROTTLED " + temperatureCelsius + "C" : "")
                + (batteryPercent >= 0 ? ", battery " + batteryPercent + "%" + (charging ? " charging" : "") : "");
    }
}
