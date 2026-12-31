package com.dreamscape.dreamplay.core;

import java.util.List;
import java.util.Objects;

/**
 * Library UX policy (GameHub closed-product UX lessons + GameNative
 * badges, original code): compatibility rating shown before download,
 * three named presets, per-game tabs, in-game sidebar. GameHub's
 * privacy defaults, broad permissions, channel-dependent builds,
 * analytics and membership gates are explicitly not adopted: this layer
 * has no tracking, no account, and no permission beyond the game folder.
 */
public final class LibraryUx {
    private LibraryUx() {}

    public enum Rating { GREAT, PLAYABLE, RISKY, UNKNOWN, BLOCKED }

    public enum NamedPreset { PERFORMANCE, BALANCED, BATTERY }

    public static final List<String> GAME_TABS = List.of(
            "Play", "Settings", "Mods", "Saves", "Logs", "Doctor");

    public static final List<String> SIDEBAR_ACTIONS = List.of(
            "Resume", "Controls", "Performance", "Screenshot", "Exit");

    /**
     * Pre-download rating from local signals only. Anti-cheat presence is
     * BLOCKED (honest warning, never a bypass promise); a Java title on a
     * weak device is PLAYABLE via the OldJava32 gate path, not GREAT,
     * until device-tested.
     */
    public static Rating rate(FileDetect.Result detect, DeviceProfile device,
                              boolean deviceTested) {
        Objects.requireNonNull(detect, "detect");
        Objects.requireNonNull(device, "device");
        if (detect.has(FileDetect.Signal.ANTI_CHEAT)) return Rating.BLOCKED;
        if (detect.signals().isEmpty()) return Rating.UNKNOWN;
        if (deviceTested) return Rating.GREAT;
        if (detect.has(FileDetect.Signal.JAVA)) return Rating.PLAYABLE;
        if (device.tier() == DeviceTier.WEAK
                && detect.has(FileDetect.Signal.UNREAL)) return Rating.RISKY;
        return Rating.PLAYABLE;
    }

    /** Map the three named presets onto concrete caps for a device. */
    public static int fpsCapFor(NamedPreset preset, DeviceProfile device) {
        Objects.requireNonNull(preset, "preset");
        Objects.requireNonNull(device, "device");
        boolean weak = device.tier() == DeviceTier.WEAK;
        return switch (preset) {
            case PERFORMANCE -> weak ? 30 : 60;
            case BALANCED -> weak ? 30 : 45;
            case BATTERY -> 30;
        };
    }
}
