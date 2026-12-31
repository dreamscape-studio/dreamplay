package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Runtime component updates (Wine, Box64/FEX, DXVK variants, VKD3D, GPU
 * driver layer) with per-vendor applicability and rollback.
 *
 * <p>Rules: a component build declares which GPU vendors it applies to
 * (empty = all) and a minimum Vulkan version; the device rules from
 * {@link DeviceProfile} still bind — a modern-DXVK component is refused on
 * Adreno 6xx and a VKD3D component is refused without DX12 support, whatever
 * the manifest claims. Updates are all-or-nothing across a bundle, the
 * previous version of every component is kept for instant rollback, and a
 * downgrade is only possible through the rollback path, never as an
 * "update". Hash verification itself lives in {@link SupplyChain}; an
 * update plan requires the manifest digest it was verified against.
 */
public final class ComponentUpdates {
    private ComponentUpdates() {}

    public enum Component {
        WINE, BOX64, FEX, DXVK_SAREK, DXVK_LEGACY, DXVK_MODERN, VKD3D, GPU_DRIVER_LAYER
    }

    private static final Pattern VERSION_PATTERN =
            Pattern.compile("[0-9]+(\\.[0-9]+){0,3}([-+][0-9A-Za-z.-]+)?");
    private static final Pattern SHA256_PATTERN = Pattern.compile("[0-9a-f]{64}");

    /**
     * @param vendors applicable GPU vendors; empty means all vendors
     * @param manifestDigest SHA-256 canonical digest of the verified bundle
     *        manifest (see {@link SupplyChain.Manifest#canonicalDigest()})
     */
    public record ComponentVersion(Component component, String version,
                                   Set<GpuVendor> vendors,
                                   int minVulkanMajor, int minVulkanMinor,
                                   String manifestDigest, long sizeBytes) {
        public ComponentVersion {
            Objects.requireNonNull(component, "component");
            if (version == null || !VERSION_PATTERN.matcher(version).matches())
                throw new IllegalArgumentException("Invalid component version: " + version);
            vendors = vendors == null ? Set.of() : Set.copyOf(vendors);
            if (minVulkanMajor < 0 || minVulkanMinor < 0)
                throw new IllegalArgumentException("Minimum Vulkan version must be >= 0");
            if (manifestDigest == null || !SHA256_PATTERN.matcher(manifestDigest).matches())
                throw new IllegalArgumentException(
                        "manifestDigest must be a SHA-256 hex digest (verified bundle required)");
            if (sizeBytes < 0) throw new IllegalArgumentException("sizeBytes must be >= 0");
        }

        /** Null if this build may run on the device, else the plain reason. */
        public String rejectionFor(DeviceProfile device) {
            Objects.requireNonNull(device, "device");
            if (!vendors.isEmpty() && !vendors.contains(device.vendor()))
                return component + " " + version + " is built for " + vendors
                        + ", not " + device.vendor() + " (" + device.gpuModel() + ").";
            if (!device.vulkanAtLeast(minVulkanMajor, minVulkanMinor))
                return component + " " + version + " needs Vulkan "
                        + minVulkanMajor + "." + minVulkanMinor + "; this device reports "
                        + device.vulkanMajor() + "." + device.vulkanMinor() + ".";
            // Device graphics rules bind regardless of manifest claims.
            return switch (component) {
                case DXVK_MODERN -> device.supportsModernDxvk() ? null
                        : "Modern DXVK does not run on " + device.gpuModel()
                          + " (Adreno 6xx uses DXVK-Sarek).";
                case VKD3D -> device.supportsDx12() ? null
                        : "VKD3D (DirectX 12) does not run on " + device.gpuModel() + ".";
                case DXVK_SAREK -> device.vendor() == GpuVendor.ADRENO ? null
                        : "DXVK-Sarek is the Adreno build; " + device.gpuModel()
                          + " uses DXVK-legacy.";
                case DXVK_LEGACY -> device.vendor() != GpuVendor.ADRENO ? null
                        : "DXVK-legacy is for Mali/Xclipse; Adreno uses DXVK-Sarek.";
                default -> null;
            };
        }
    }

    /** Numeric dotted-version comparison; suffixes (-rc1, +build) ignored. */
    public static int compareVersions(String a, String b) {
        int[] pa = numericParts(a), pb = numericParts(b);
        for (int i = 0; i < Math.max(pa.length, pb.length); i++) {
            int x = i < pa.length ? pa[i] : 0;
            int y = i < pb.length ? pb[i] : 0;
            if (x != y) return Integer.compare(x, y);
        }
        return 0;
    }

    private static int[] numericParts(String version) {
        String core = version.split("[-+]", 2)[0];
        String[] parts = core.split("\\.");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) out[i] = Integer.parseInt(parts[i]);
        return out;
    }

    /** Installed components plus the kept previous version of each. */
    public static final class InstalledState {
        private final Map<Component, ComponentVersion> current = new EnumMap<>(Component.class);
        private final Map<Component, ComponentVersion> previous = new EnumMap<>(Component.class);

        public synchronized ComponentVersion current(Component c) { return current.get(c); }
        public synchronized ComponentVersion previous(Component c) { return previous.get(c); }
        public synchronized Map<Component, ComponentVersion> currentAll() {
            return Map.copyOf(current);
        }

        /** First install of a component (no previous version kept). */
        public synchronized void installInitial(ComponentVersion v) {
            Objects.requireNonNull(v, "version");
            if (current.putIfAbsent(v.component(), v) != null)
                throw new IllegalArgumentException(
                        v.component() + " already installed; use an update plan.");
        }

        synchronized void applyUpdate(ComponentVersion v) {
            ComponentVersion old = current.put(v.component(), v);
            if (old != null) previous.put(v.component(), old);
        }

        synchronized ComponentVersion applyRollback(Component c) {
            ComponentVersion prev = previous.remove(c);
            if (prev == null)
                throw new IllegalStateException(
                        "No previous " + c + " version kept; cannot roll back.");
            ComponentVersion displaced = current.put(c, prev);
            if (displaced != null) previous.put(c, displaced); // rollback is itself reversible
            return prev;
        }
    }

    public record UpdatePlan(List<ComponentVersion> updates, long totalSizeBytes) {
        public UpdatePlan { updates = List.copyOf(updates); }
    }

    /**
     * Validate a whole update bundle for this device. All-or-nothing: if
     * any component is inapplicable, not newer than installed, or duplicated
     * in the bundle, the entire plan is refused with every reason listed.
     */
    public static UpdatePlan planUpdate(InstalledState state,
                                        List<ComponentVersion> bundle,
                                        DeviceProfile device) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(bundle, "bundle");
        Objects.requireNonNull(device, "device");
        if (bundle.isEmpty()) throw new IllegalArgumentException("Update bundle is empty");
        List<String> problems = new ArrayList<>();
        Set<Component> seen = new java.util.HashSet<>();
        long total = 0;
        for (ComponentVersion v : bundle) {
            if (!seen.add(v.component()))
                problems.add("Bundle contains " + v.component() + " twice.");
            String rejection = v.rejectionFor(device);
            if (rejection != null) problems.add(rejection);
            ComponentVersion installed = state.current(v.component());
            if (installed != null && compareVersions(v.version(), installed.version()) <= 0)
                problems.add(v.component() + " " + v.version() + " is not newer than installed "
                        + installed.version()
                        + " (downgrades only happen through rollback).");
            total += v.sizeBytes();
        }
        if (!problems.isEmpty())
            throw new IllegalArgumentException(
                    "Update refused; nothing will be installed. " + String.join(" ", problems));
        return new UpdatePlan(bundle, total);
    }

    /** Apply a validated plan, keeping every replaced version for rollback. */
    public static void applyUpdate(InstalledState state, UpdatePlan plan) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(plan, "plan");
        synchronized (state) {
            plan.updates().forEach(state::applyUpdate);
        }
    }

    /**
     * Roll one component back to its kept previous version. The displaced
     * version becomes the new "previous", so rollback can be undone.
     * Throws if no previous version is kept — never invents one.
     */
    public static ComponentVersion rollback(InstalledState state, Component component) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(component, "component");
        synchronized (state) {
            return state.applyRollback(component);
        }
    }
}
