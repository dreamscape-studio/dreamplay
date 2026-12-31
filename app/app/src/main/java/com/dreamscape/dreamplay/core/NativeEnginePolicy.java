package com.dreamscape.dreamplay.core;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Technique 12: native re-implementation engines for open/classic titles
 * -- ScummVM first (official Android port, mostly 2D), then OpenMW
 * (clean-room Morrowind engine, no official Android port). Both are
 * GPL-3.0 and therefore isolated components with their own source,
 * never linked into DreamPlay's core.
 *
 * <p>Legal boundary encoded here (not legal advice): the engine licence
 * grants no rights in any game. The user brings their own legitimate
 * game data; DreamPlay bundles no game assets, ROMs, or keys, bypasses
 * no TPM/DRM, and distributes no code generated from a game binary.
 * DevilutionX is excluded (non-commercial licence); recompilers
 * (N64Recomp/XenonRecomp) are idea-only.
 *
 * <p>Neither engine binary is vendored yet. ScummVM on A74 and OpenMW
 * forks on Adreno 610: NOT TESTED.
 */
public final class NativeEnginePolicy {
    private NativeEnginePolicy() {}

    public enum EngineKind { SCUMMVM, OPENMW }

    public record ComponentPlan(EngineKind kind, String pinnedVersion, String spdx,
                                boolean isolatedProcess, boolean sourceMustShip,
                                boolean officialAndroidPort, String deviceGate) {}

    public static ComponentPlan plan(EngineKind kind) {
        Objects.requireNonNull(kind, "kind");
        return switch (kind) {
            case SCUMMVM -> new ComponentPlan(kind, "2026.4.0 @ ff344959", "GPL-3.0",
                    true, true, true,
                    "official Android port; classic 2D titles are light, A74 NOT TESTED");
            case OPENMW -> new ComponentPlan(kind, "0.51.0 @ 7ece92ce", "GPL-3.0",
                    true, true, false,
                    "no official Android port; community fork quality and Adreno 610 "
                            + "performance NOT TESTED");
        };
    }

    /** File extensions that indicate bundled game data: refused in any component pack. */
    private static final Set<String> GAME_DATA_EXTENSIONS = Set.of(
            "bsa", "esm", "esp", "rom", "nes", "sfc", "smc", "n64", "z64",
            "iso", "cue", "bin", "pak", "wad", "mpq", "gob", "000", "001");

    /**
     * A component pack may contain the engine and its notices only.
     * Any game-data file in the pack refuses the whole pack.
     */
    public static String componentPackRejection(EngineKind kind, List<String> fileNames) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(fileNames, "fileNames");
        boolean hasLicence = false;
        for (String name : fileNames) {
            String low = name.toLowerCase(Locale.ROOT);
            String base = low.substring(low.lastIndexOf('/') + 1);
            if (low.contains("licenses/") || base.startsWith("license") || base.startsWith("copying")
                    || base.startsWith("notice")) hasLicence = true;
            int dot = base.lastIndexOf('.');
            if (dot > 0 && GAME_DATA_EXTENSIONS.contains(base.substring(dot + 1)))
                return "component pack contains game data (" + name + "); engines ship "
                        + "without any game assets -- the user supplies their own data";
        }
        if (!hasLicence)
            return "component pack has no licence/notice file; GPL source + notices must ship";
        return null;
    }

    /**
     * Detect whether a user-supplied data directory looks like the right
     * game's data (marker files), without reading or copying assets.
     */
    public static boolean looksLikeGameData(EngineKind kind, List<String> fileNames) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(fileNames, "fileNames");
        Set<String> lower = new java.util.HashSet<>();
        for (String n : fileNames) lower.add(n.toLowerCase(Locale.ROOT));
        return switch (kind) {
            case OPENMW -> lower.stream().anyMatch(n -> n.endsWith("morrowind.esm"))
                    && lower.stream().anyMatch(n -> n.endsWith(".bsa"));
            case SCUMMVM -> lower.stream().anyMatch(n ->
                    n.endsWith(".000") || n.endsWith(".001") || n.endsWith(".sou")
                            || n.endsWith(".he0") || n.endsWith(".la0")
                            || n.endsWith(".dsk") || n.endsWith(".gob"));
        };
    }

    /** No marketing may imply the original publisher endorses DreamPlay. */
    public static String validateStoreLabel(EngineKind kind, String label) {
        Objects.requireNonNull(kind, "kind");
        if (label == null || label.isBlank())
            throw new IllegalArgumentException("store label required");
        String low = label.toLowerCase(Locale.ROOT);
        for (String marker : List.of("bethesda", "lucasarts", "official morrowind",
                "official monkey island", "blizzard"))
            if (low.contains(marker))
                throw new IllegalArgumentException(
                        "label must not imply publisher endorsement: " + marker);
        return label.trim();
    }

    /** User-facing honesty line per engine. */
    public static String userNote(EngineKind kind) {
        return switch (kind) {
            case SCUMMVM -> "ScummVM runs classic adventure games natively, without Wine. "
                    + "Bring your own game files; DreamPlay includes no games.";
            case OPENMW -> "OpenMW is a clean-room engine for Morrowind data you own. "
                    + "Bring your own game files; DreamPlay includes no game data. "
                    + "Android performance is NOT TESTED yet.";
        };
    }
}
