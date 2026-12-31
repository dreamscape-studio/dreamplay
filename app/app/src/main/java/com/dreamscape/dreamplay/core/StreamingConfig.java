package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Streaming from the <b>user's own device</b> (their PC on their network).
 * Config model only: no cloud service integration, no account, no relay.
 *
 * <p>Enforced here: the host must be attested as the user's own device and
 * addressed on a private/local network (RFC1918, CGNAT/Tailscale range,
 * {@code .local}, localhost). Public IPs, URLs, embedded credentials, and
 * cloud hostnames are rejected — DreamPlay does not stream from rented
 * cloud machines or third-party services. Pairing secrets are never stored
 * in this model; only the pairing state is.
 */
public final class StreamingConfig {

    public enum HostKind { OWN_WINDOWS_PC, OWN_LINUX_PC }
    public enum Codec { H264, H265, AV1 }
    public enum PairingState { UNPAIRED, PAIRED }

    private static final Pattern HOSTNAME =
            Pattern.compile("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*");
    private static final List<String> CLOUD_MARKERS = List.of(
            "amazonaws", "azure", "googleusercontent", "cloudfront", "geforce",
            "stadia", "xcloud", "shadow.tech", "paperspace", "vortex");

    private final String hostName;
    private final HostKind hostKind;
    private final String address;
    private final int port;
    private final boolean userOwnsHost;
    private final PairingState pairingState;
    private final int width;
    private final int height;
    private final int fps;
    private final int bitrateMbps;
    private final Codec codec;
    private final boolean hdr;
    private final boolean audio;

    public StreamingConfig(String hostName, HostKind hostKind, String address, int port,
                           boolean userOwnsHost, PairingState pairingState,
                           int width, int height, int fps, int bitrateMbps,
                           Codec codec, boolean hdr, boolean audio) {
        if (hostName == null || hostName.isBlank() || hostName.length() > 80)
            throw new IllegalArgumentException("hostName must be 1..80 chars");
        this.hostName = hostName.trim();
        this.hostKind = Objects.requireNonNull(hostKind, "hostKind");
        this.address = validateAddress(address);
        if (port < 1 || port > 65535)
            throw new IllegalArgumentException("port must be 1..65535: " + port);
        this.port = port;
        if (!userOwnsHost)
            throw new IllegalArgumentException(
                    "Streaming is only from a device you own. Cloud/rented hosts are not supported.");
        this.userOwnsHost = true;
        this.pairingState = Objects.requireNonNull(pairingState, "pairingState");
        if (width < 320 || width > 3840 || height < 200 || height > 2160)
            throw new IllegalArgumentException("Stream resolution out of range: " + width + "x" + height);
        this.width = width;
        this.height = height;
        if (fps < 15 || fps > 120)
            throw new IllegalArgumentException("fps must be 15..120: " + fps);
        this.fps = fps;
        if (bitrateMbps < 1 || bitrateMbps > 150)
            throw new IllegalArgumentException("bitrateMbps must be 1..150: " + bitrateMbps);
        this.bitrateMbps = bitrateMbps;
        this.codec = Objects.requireNonNull(codec, "codec");
        this.hdr = hdr;
        this.audio = audio;
    }

    /**
     * Private/local addresses only. Rejects schemes, paths, credentials,
     * public IPs, and known cloud-service hostnames.
     */
    /** Public wrapper: throws unless the address is private/local. */
    public static String validateAddressForSync(String address) {
        return validateAddress(address);
    }

    static String validateAddress(String address) {
        if (address == null || address.isBlank() || address.length() > 253)
            throw new IllegalArgumentException("address must be 1..253 chars");
        String a = address.trim().toLowerCase(Locale.ROOT);
        if (a.contains("://") || a.contains("/") || a.contains("@") || a.contains(":")
                || a.contains(" ") || a.contains("?") || a.contains("#"))
            throw new IllegalArgumentException(
                    "address must be a plain private IP or local hostname, not a URL: " + address);
        for (String marker : CLOUD_MARKERS)
            if (a.contains(marker))
                throw new IllegalArgumentException(
                        "Cloud streaming services are not supported: " + address);
        if (a.equals("localhost") || a.endsWith(".local")) return a;
        if (isIpv4(a)) {
            if (isPrivateIpv4(a)) return a;
            throw new IllegalArgumentException(
                    "Only private/local network addresses are allowed, not public IP: " + address);
        }
        if (HOSTNAME.matcher(a).matches() && !a.contains("."))
            return a; // bare LAN hostname, e.g. "gaming-pc"
        throw new IllegalArgumentException(
                "address must be a private IP, a .local name, or a LAN hostname: " + address);
    }

    private static boolean isIpv4(String a) {
        String[] parts = a.split("\\.");
        if (parts.length != 4) return false;
        for (String p : parts) {
            if (p.isEmpty() || p.length() > 3) return false;
            for (char c : p.toCharArray()) if (!Character.isDigit(c)) return false;
            if (Integer.parseInt(p) > 255) return false;
        }
        return true;
    }

    private static boolean isPrivateIpv4(String a) {
        String[] p = a.split("\\.");
        int o1 = Integer.parseInt(p[0]), o2 = Integer.parseInt(p[1]);
        return o1 == 10
                || (o1 == 172 && o2 >= 16 && o2 <= 31)
                || (o1 == 192 && o2 == 168)
                || (o1 == 100 && o2 >= 64 && o2 <= 127)  // CGNAT / Tailscale
                || o1 == 127;
    }

    public String hostName() { return hostName; }
    public HostKind hostKind() { return hostKind; }
    public String address() { return address; }
    public int port() { return port; }
    public boolean userOwnsHost() { return userOwnsHost; }
    public PairingState pairingState() { return pairingState; }
    public int width() { return width; }
    public int height() { return height; }
    public int fps() { return fps; }
    public int bitrateMbps() { return bitrateMbps; }
    public Codec codec() { return codec; }
    public boolean hdr() { return hdr; }
    public boolean audio() { return audio; }

    public StreamingConfig withPairingState(PairingState state) {
        return new StreamingConfig(hostName, hostKind, address, port, userOwnsHost,
                state, width, height, fps, bitrateMbps, codec, hdr, audio);
    }

    /**
     * Warnings for this device (empty = fine). Weak devices decode 720p30
     * comfortably; asking for more is warned about, never silently changed.
     */
    public List<String> warningsFor(DeviceProfile device) {
        Objects.requireNonNull(device, "device");
        List<String> out = new ArrayList<>();
        if (pairingState == PairingState.UNPAIRED)
            out.add("This PC is not paired yet. Pair it on your home network first.");
        if (device.effectiveTier() == DeviceTier.WEAK) {
            if (width > 1280 || height > 720)
                out.add(device.gpuModel() + " may struggle to decode " + width + "x" + height
                        + "; 1280x720 is recommended.");
            if (fps > 30)
                out.add("Above 30 FPS can overheat this device while streaming.");
            if (bitrateMbps > 20)
                out.add("Bitrate above 20 Mbps is wasted on this screen and drains battery.");
            if (codec == Codec.AV1)
                out.add("AV1 decode is not reliable on " + device.gpuModel() + "; use H.264/H.265.");
            if (hdr)
                out.add("HDR streaming is not recommended on this device.");
        }
        if (device.isBatteryCritical())
            out.add("Battery is below 15% and not charging; streaming drains it fast.");
        return List.copyOf(out);
    }

    /** A pairing PIN is 4-6 digits, entered once, never stored in the model. */
    public static boolean isValidPairingPin(String pin) {
        return pin != null && pin.matches("[0-9]{4,6}");
    }
}
