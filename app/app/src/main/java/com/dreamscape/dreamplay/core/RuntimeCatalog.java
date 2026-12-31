package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Signed runtime catalog (Orion catalog idea + GameNative manifest lesson,
 * original code). Every entry must carry version, SHA-256, size, licence
 * expression and GPU class; an entry without a hash or licence cannot be
 * constructed, and selection refuses builds above the device class
 * (Adreno 6xx gets DXVK-Sarek / Turnip 6xx class, never modern DXVK).
 * Signature verification happens before parsing, upstream of this class.
 */
public final class RuntimeCatalog {
    private RuntimeCatalog() {}

    public enum Kind { WINE, PROTON, BOX64, FEX, DXVK, VKD3D, TURNIP, WINE_DIRECT }

    public enum GpuClass { ANY, ADRENO_6XX, ADRENO_7XX_PLUS, MALI, XCLIPSE }

    public record Entry(Kind kind, String version, String sha256, long sizeBytes,
                        String licenceSpdx, GpuClass gpuClass,
                        int minVulkanMajor, int minVulkanMinor) {
        public Entry {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(gpuClass, "gpuClass");
            if (version == null || version.isBlank())
                throw new IllegalArgumentException("version required");
            if (sha256 == null || !sha256.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException(
                        "Catalog entry without SHA-256 refused: " + kind + " " + version);
            if (sizeBytes <= 0)
                throw new IllegalArgumentException("sizeBytes must be > 0");
            if (licenceSpdx == null || licenceSpdx.isBlank()
                    || licenceSpdx.contains("NOASSERTION"))
                throw new IllegalArgumentException(
                        "Catalog entry without exact licence refused: " + kind);
        }
    }

    /** Entries usable on this device, in catalog order. */
    public static List<Entry> usableFor(List<Entry> catalog, DeviceProfile device) {
        Objects.requireNonNull(catalog, "catalog");
        Objects.requireNonNull(device, "device");
        List<Entry> out = new ArrayList<>();
        for (Entry e : catalog) if (rejectionFor(e, device) == null) out.add(e);
        return List.copyOf(out);
    }

    /** Null if usable, else the plain reason. */
    public static String rejectionFor(Entry e, DeviceProfile device) {
        Objects.requireNonNull(e, "entry");
        Objects.requireNonNull(device, "device");
        if (!device.vulkanAtLeast(e.minVulkanMajor(), e.minVulkanMinor()))
            return e.kind() + " " + e.version() + " needs Vulkan "
                    + e.minVulkanMajor() + "." + e.minVulkanMinor();
        if (device.isOldAdreno()) {
            if (e.gpuClass() == GpuClass.ADRENO_7XX_PLUS
                    || e.gpuClass() == GpuClass.MALI
                    || e.gpuClass() == GpuClass.XCLIPSE)
                return e.kind() + " " + e.version() + " is not an Adreno 6xx build";
            if (e.kind() == Kind.VKD3D)
                return "VKD3D/DX12 is not offered on Adreno 6xx";
            if (e.kind() == Kind.WINE_DIRECT && device.tier() != DeviceTier.STRONG)
                return "WineDirect is strong-device first";
        }
        return null;
    }
}
