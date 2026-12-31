package com.dreamscape.dreamplay.core;

import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * WASM plugin policy: deny-by-default capabilities and hard quotas.
 *
 * <p>This is policy only — there is deliberately <b>no WASM runtime</b> in
 * the core. When a runtime is added Android-side, it must run plugins under
 * exactly the grants and quotas this class computes, nothing more.
 *
 * <p>Rules: a plugin gets a capability only if it requested it, the
 * capability is grantable at all, and the user granted it. Some capabilities
 * are never grantable (process execution, native code, credentials, other
 * plugins' data, unsandboxed filesystem). Network access additionally needs
 * an explicit host allowlist — wildcards are refused. Quotas above the caps
 * are rejected, never silently clamped.
 *
 * <p>X2 fix (lane-fuzz M18/M19/M20/M21): allowlist entries must be exact
 * public hostnames. IP literals in any encoding (dotted quad, short,
 * octal/hex forms, IPv6) are refused — including public ones, so a plugin
 * can never be granted loopback, private, link-local, or cloud-metadata
 * addresses by literal. Local names ({@code localhost}, {@code *.localhost},
 * {@code *.localdomain}, {@code *.local}, {@code *.internal} and kin) and
 * the well-known metadata hostname are refused too. This is a static
 * check: a public name can still resolve or rebind to a private address,
 * so the runtime fetcher must resolve the host, refuse non-public
 * addresses, and connect to the address it checked (DNS-rebinding defence
 * belongs at fetch time, not in the manifest).
 */
public final class WasmPluginPolicy {
    private WasmPluginPolicy() {}

    public enum Capability {
        READ_GAME_METADATA, READ_SAVE_METADATA, WRITE_OWN_STORAGE,
        SHOW_NOTIFICATION, NETWORK,
        // Never grantable:
        PROCESS_EXEC, NATIVE_CODE, READ_CREDENTIALS,
        READ_OTHER_PLUGIN_DATA, FILESYSTEM_OUTSIDE_SANDBOX, MODIFY_GAME_FILES
    }

    private static final Set<Capability> NEVER_GRANTABLE = EnumSet.of(
            Capability.PROCESS_EXEC, Capability.NATIVE_CODE, Capability.READ_CREDENTIALS,
            Capability.READ_OTHER_PLUGIN_DATA, Capability.FILESYSTEM_OUTSIDE_SANDBOX,
            Capability.MODIFY_GAME_FILES);

    public static final int MAX_MEMORY_MB = 64;
    public static final long MAX_FUEL_PER_CALL = 100_000_000L;
    public static final int MAX_STORAGE_KB = 10 * 1024;
    public static final int MAX_RUNTIME_MS_PER_CALL = 5_000;
    public static final int MAX_NETWORK_HOSTS = 8;

    private static final Pattern ID_PATTERN = Pattern.compile("[a-z0-9][a-z0-9._-]{0,63}");
    private static final Pattern HOST_PATTERN =
            Pattern.compile("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+");

    /** Suffixes that name local/private infrastructure, never public egress. */
    private static final List<String> LOCAL_SUFFIXES = List.of(
            ".localhost", ".localdomain", ".local", ".internal",
            ".intranet", ".lan", ".home", ".corp", ".private");

    /** Well-known cloud metadata hostnames (link-local service by name). */
    private static final Set<String> METADATA_HOSTS = Set.of("metadata.google.com");

    /**
     * What a plugin asks for. Constructing a manifest that requests a
     * never-grantable capability is allowed (so the UI can show the denial);
     * granting it is not. Over-cap quotas are rejected here.
     */
    public record PluginManifest(String id, String name, String version,
                                 Set<Capability> requestedCapabilities,
                                 List<String> networkHosts,
                                 int memoryMb, long fuelPerCall,
                                 int storageKb, int runtimeMsPerCall) {
        public PluginManifest {
            if (id == null || !ID_PATTERN.matcher(id).matches())
                throw new IllegalArgumentException("Invalid plugin id: " + id);
            if (name == null || name.isBlank() || name.length() > 80)
                throw new IllegalArgumentException("Plugin name must be 1..80 chars");
            if (version == null || version.isBlank() || version.length() > 32)
                throw new IllegalArgumentException("Plugin version must be 1..32 chars");
            Objects.requireNonNull(requestedCapabilities, "requestedCapabilities");
            requestedCapabilities = Set.copyOf(requestedCapabilities);
            networkHosts = networkHosts == null ? List.of() : List.copyOf(networkHosts);
            if (networkHosts.size() > MAX_NETWORK_HOSTS)
                throw new IllegalArgumentException(
                        "At most " + MAX_NETWORK_HOSTS + " network hosts");
            for (String host : networkHosts) {
                if (!isAllowedNetworkHost(host))
                    throw new IllegalArgumentException(
                            "Network host must be an exact public hostname "
                            + "(no wildcards, IP literals, or local/metadata names): "
                            + host);
            }
            if (requestedCapabilities.contains(Capability.NETWORK) && networkHosts.isEmpty())
                throw new IllegalArgumentException(
                        "NETWORK capability requires an explicit host allowlist");
            if (memoryMb < 1 || memoryMb > MAX_MEMORY_MB)
                throw new IllegalArgumentException(
                        "memoryMb must be 1.." + MAX_MEMORY_MB + ": " + memoryMb);
            if (fuelPerCall < 1 || fuelPerCall > MAX_FUEL_PER_CALL)
                throw new IllegalArgumentException(
                        "fuelPerCall must be 1.." + MAX_FUEL_PER_CALL + ": " + fuelPerCall);
            if (storageKb < 0 || storageKb > MAX_STORAGE_KB)
                throw new IllegalArgumentException(
                        "storageKb must be 0.." + MAX_STORAGE_KB + ": " + storageKb);
            if (runtimeMsPerCall < 1 || runtimeMsPerCall > MAX_RUNTIME_MS_PER_CALL)
                throw new IllegalArgumentException(
                        "runtimeMsPerCall must be 1.." + MAX_RUNTIME_MS_PER_CALL
                        + ": " + runtimeMsPerCall);
        }
    }

    public record Denial(Capability capability, String reason) {}

    /** Granted = requested ∩ grantable ∩ user-granted. Everything else denied with a reason. */
    public record Decision(Set<Capability> granted, List<Denial> denied) {
        public Decision {
            granted = Set.copyOf(granted);
            denied = List.copyOf(denied);
        }
        public boolean mayUse(Capability c) { return granted.contains(c); }
    }

    public static Decision evaluate(PluginManifest manifest, Set<Capability> userGrants) {
        Objects.requireNonNull(manifest, "manifest");
        Objects.requireNonNull(userGrants, "userGrants");
        Set<Capability> granted = EnumSet.noneOf(Capability.class);
        List<Denial> denied = new java.util.ArrayList<>();
        for (Capability c : manifest.requestedCapabilities()) {
            if (NEVER_GRANTABLE.contains(c)) {
                denied.add(new Denial(c, c + " is never granted to plugins."));
            } else if (!userGrants.contains(c)) {
                denied.add(new Denial(c, "You have not granted " + c + " to this plugin."));
            } else {
                granted.add(c);
            }
        }
        return new Decision(granted, denied);
    }

    /**
     * True only for an exact public hostname a plugin may be granted:
     * lowercase DNS name, at least two labels, label/total length within
     * DNS limits, not an IP literal in any encoding, and not a local or
     * metadata name. The runtime fetch gate should re-check with this
     * before resolving, then refuse non-public resolved addresses.
     */
    public static boolean isAllowedNetworkHost(String host) {
        if (host == null || host.length() > 253 || host.contains("*")
                || !HOST_PATTERN.matcher(host).matches())
            return false;
        if (host.equals("localhost") || METADATA_HOSTS.contains(host))
            return false;
        for (String suffix : LOCAL_SUFFIXES)
            if (host.endsWith(suffix)) return false;
        String[] labels = host.split("\\.");
        boolean allNumericLabels = true;
        for (String label : labels) {
            if (label.length() > 63) return false;
            if (!isNumericLabel(label)) allNumericLabels = false;
        }
        // All-numeric labels = an IP literal in some encoding: dotted quad
        // (127.0.0.1, 169.254.169.254, 192.168.1.1), short form (127.1),
        // octal (0177.0.0.1) or hex (0x7f.0.0.1). A numeric TLD is never a
        // public hostname. Mixed names (123.example.com) stay allowed.
        return !allNumericLabels && !isNumericLabel(labels[labels.length - 1]);
    }

    /** Decimal or 0x-hex label, as used by inet_aton-style IP encodings. */
    private static boolean isNumericLabel(String label) {
        if (label.startsWith("0x"))
            return label.length() > 2
                    && label.substring(2).chars().allMatch(c ->
                            (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'));
        return label.chars().allMatch(c -> c >= '0' && c <= '9');
    }

    public static boolean isGrantable(Capability c) {
        return !NEVER_GRANTABLE.contains(Objects.requireNonNull(c, "capability"));
    }

    /** Measured usage of one plugin call, checked against its manifest quotas. */
    public record Usage(int peakMemoryMb, long fuelUsed, int storageKbUsed, int runtimeMs) {}

    /** Quota violations for one call; empty means within quota. */
    public static List<String> quotaViolations(PluginManifest manifest, Usage usage) {
        Objects.requireNonNull(manifest, "manifest");
        Objects.requireNonNull(usage, "usage");
        List<String> out = new java.util.ArrayList<>();
        if (usage.peakMemoryMb() > manifest.memoryMb())
            out.add("Memory " + usage.peakMemoryMb() + " MB exceeds quota "
                    + manifest.memoryMb() + " MB; call must be stopped.");
        if (usage.fuelUsed() > manifest.fuelPerCall())
            out.add("Fuel " + usage.fuelUsed() + " exceeds quota "
                    + manifest.fuelPerCall() + "; call must be stopped.");
        if (usage.storageKbUsed() > manifest.storageKb())
            out.add("Storage " + usage.storageKbUsed() + " KB exceeds quota "
                    + manifest.storageKb() + " KB.");
        if (usage.runtimeMs() > manifest.runtimeMsPerCall())
            out.add("Runtime " + usage.runtimeMs() + " ms exceeds quota "
                    + manifest.runtimeMsPerCall() + " ms; call must be stopped.");
        return List.copyOf(out);
    }
}
