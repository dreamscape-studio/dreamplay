package com.dreamscape.dreamplay.core;

import java.util.Objects;

/**
 * Display-path selection policy: X11 (Winlator base), X++ / DisplayX
 * (Ludashi/Bionic ideas) and WineDirect (DirectGames, LGPL-2.1-or-later
 * upstream) are candidates, not vendored code. This policy decides which
 * path a device may use; the native components enter only through the
 * SBOM/licence gate and device measurement. WineDirect and DisplayX are
 * strong-device first; the OPPO A74 class stays on X11 until measured.
 * No package-name tricks, ever.
 */
public final class DisplayPath {
    private DisplayPath() {}

    public enum Path { X11, X_PLUS_PLUS, DISPLAY_X, WINE_DIRECT }

    public record Choice(Path path, String reason, boolean deviceTested) {}

    public static Choice choose(DeviceProfile device, Path requested) {
        Objects.requireNonNull(device, "device");
        Objects.requireNonNull(requested, "requested");
        boolean strong = device.tier() == DeviceTier.STRONG;
        switch (requested) {
            case X11:
                return new Choice(Path.X11,
                        "Winlator X11 base path; the Dino Storm gate path.", false);
            case X_PLUS_PLUS:
                if (!strong) return fallback("X++ is unmeasured on weak devices; X11 kept.");
                return new Choice(Path.X_PLUS_PLUS,
                        "Native X server candidate for strong devices; NOT TESTED here.", false);
            case DISPLAY_X:
                if (!strong || !device.vulkanAtLeast(1, 1))
                    return fallback("DisplayX needs a strong Vulkan device; X11 kept.");
                return new Choice(Path.DISPLAY_X,
                        "SurfaceFlinger compositor candidate; NOT TESTED here.", false);
            case WINE_DIRECT:
                if (!strong)
                    return fallback("WineDirect is strong-device first; weak devices keep X11.");
                return new Choice(Path.WINE_DIRECT,
                        "No X11/Wayland candidate (LGPL-2.1-or-later upstream); NOT TESTED here.",
                        false);
            default:
                throw new IllegalStateException("unreachable");
        }
    }

    private static Choice fallback(String reason) {
        return new Choice(Path.X11, reason, false);
    }
}
