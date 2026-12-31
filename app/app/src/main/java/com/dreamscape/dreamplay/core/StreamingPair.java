package com.dreamscape.dreamplay.core;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Technique 7: streaming from the user's own PC with Apollo (host) +
 * Artemis (client) as an optional second pair beside Sunshine/Moonlight.
 * Both are GPL-3.0 and therefore external optional apps, never linked
 * into DreamPlay; this class is the configuration/policy layer only.
 *
 * <p>Apollo value taken: virtual display matching the phone's resolution
 * and refresh rate, stable per-client identity, per-client permissions,
 * input-only mode. Artemis value taken: per-game touch-button profiles,
 * custom resolutions/bitrates, mouse modes. On the OPPO A74 only H.264
 * at phone resolution may be promised, and even that is NOT TESTED;
 * AV1/HDR are refused until measured. LAN/private addressing rules from
 * {@link StreamingConfig} still bind (own device, own network).
 */
public final class StreamingPair {
    private StreamingPair() {}

    public enum HostApp { SUNSHINE, APOLLO }
    public enum ClientApp { MOONLIGHT, ARTEMIS }
    public enum Permission { VIEW, INPUT, CLIPBOARD, FILE_TRANSFER }

    public record Pairing(HostApp host, ClientApp client, boolean compatible,
                          String note) {}

    /** Known-good pairings; Apollo/Artemis declare possible future incompatibility. */
    public static Pairing pairing(HostApp host, ClientApp client) {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(client, "client");
        boolean apolloPair = host == HostApp.APOLLO && client == ClientApp.ARTEMIS;
        boolean sunshinePair = host == HostApp.SUNSHINE && client == ClientApp.MOONLIGHT;
        if (apolloPair)
            return new Pairing(host, client, true,
                    "Apollo + Artemis: virtual display, per-client permissions, touch profiles.");
        if (sunshinePair)
            return new Pairing(host, client, true, "Sunshine + Moonlight: the established pair.");
        return new Pairing(host, client, true,
                "Cross-pairing speaks the Moonlight protocol today, but Apollo declares "
                        + "possible future incompatibility; prefer a matched pair.");
    }

    public record VirtualDisplay(int width, int height, int refreshHz,
                                 boolean matchesPhone) {
        public VirtualDisplay {
            if (width <= 0 || height <= 0) throw new IllegalArgumentException("display size must be positive");
            if (refreshHz < 24 || refreshHz > 240)
                throw new IllegalArgumentException("refreshHz out of range: " + refreshHz);
        }
    }

    /** Apollo virtual display plan: exactly the phone panel, capped for weak decoders. */
    public static VirtualDisplay virtualDisplayFor(DeviceProfile device,
                                                   int phoneWidth, int phoneHeight,
                                                   int phoneRefreshHz) {
        Objects.requireNonNull(device, "device");
        int hz = device.tier() == DeviceTier.WEAK ? Math.min(phoneRefreshHz, 60) : phoneRefreshHz;
        return new VirtualDisplay(phoneWidth, phoneHeight, hz, true);
    }

    /**
     * Codec gate: weak devices get H.264 only. AV1/HDR need measurement
     * evidence this project does not have yet (NOT TESTED on A74).
     */
    public static String codecRejection(DeviceProfile device, StreamingConfig.Codec codec,
                                        boolean hdr) {
        Objects.requireNonNull(device, "device");
        Objects.requireNonNull(codec, "codec");
        if (device.tier() == DeviceTier.WEAK && codec != StreamingConfig.Codec.H264)
            return codec + " decode is NOT TESTED on " + device.gpuModel()
                    + "; H.264 at phone resolution is the only promised path";
        if (hdr && device.tier() == DeviceTier.WEAK)
            return "HDR streaming is NOT TESTED on " + device.gpuModel();
        return null;
    }

    /** Per-client permission set; input-only mode is view+input with nothing else. */
    public static Set<Permission> validatePermissions(Set<Permission> requested,
                                                      boolean inputOnlyMode) {
        Objects.requireNonNull(requested, "requested");
        if (requested.isEmpty())
            throw new IllegalArgumentException("a streaming client needs at least VIEW permission");
        if (inputOnlyMode && requested.stream()
                .anyMatch(p -> p == Permission.CLIPBOARD || p == Permission.FILE_TRANSFER))
            throw new IllegalArgumentException(
                    "input-only mode forbids clipboard and file transfer permissions");
        return Set.copyOf(requested);
    }

    /** Bitrate sanity for LAN streaming; refuses absurd values that stall weak Wi-Fi. */
    public static int validateBitrateMbps(DeviceProfile device, int mbps) {
        Objects.requireNonNull(device, "device");
        int max = device.tier() == DeviceTier.WEAK ? 50 : 150;
        if (mbps < 1 || mbps > max)
            throw new IllegalArgumentException("bitrate must be 1.." + max + " Mbps on this device");
        return mbps;
    }

    /** Host OS note: Apollo's virtual display is Windows-only (SudoVDA driver). */
    public static List<String> hostNotes(HostApp host, StreamingConfig.HostKind kind) {
        Objects.requireNonNull(host, "host");
        Objects.requireNonNull(kind, "kind");
        if (host == HostApp.APOLLO && kind == StreamingConfig.HostKind.OWN_LINUX_PC)
            return List.of("Apollo virtual display is Windows-only (SudoVDA); on Linux the "
                    + "physical display is streamed. Sunshine is the safer Linux host.");
        if (host == HostApp.APOLLO)
            return List.of("Apollo on Windows uses the SudoVDA virtual-display driver; "
                    + "install it from the Apollo release, pinned and hash-checked.");
        return List.of("Sunshine host: established Moonlight-protocol path.");
    }

    /** GPL isolation reminder used by UI/docs; both apps stay external. */
    public static String licenceNote() {
        return "Apollo and Artemis are GPL-3.0 optional separate apps. DreamPlay does not "
                + "bundle or link them; it only prepares configuration and launches them.";
    }

    static boolean isPrivateAddress(String address) {
        if (address == null) return false;
        String a = address.trim().toLowerCase(Locale.ROOT);
        return a.startsWith("192.168.") || a.startsWith("10.")
                || a.matches("172\\.(1[6-9]|2[0-9]|3[0-1])\\..*")
                || a.endsWith(".local") || a.equals("localhost");
    }
}
