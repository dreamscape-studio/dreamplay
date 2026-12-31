package com.dreamscape.dreamplay.core;

import java.util.List;

public final class GraphicsProfileTest {
    static int tests, probes, failures;
    static void t(String name, boolean cond) {
        tests++; if (!cond) { failures++; System.out.println("FAIL test: " + name); }
    }
    static void probe(String name, boolean cond) {
        probes++; if (!cond) { failures++; System.out.println("FAIL probe: " + name); }
    }
    static boolean rejects(Runnable r, String code) {
        try { r.run(); return false; }
        catch (RuntimeException ex) { return ex.getMessage() != null && ex.getMessage().contains(code); }
    }
    static GraphicsProfile base610() {
        return GraphicsProfile.of("dino-storm", GraphicsProfile.GpuTier.ADRENO_610, 1280, 720, 75,
                GraphicsProfile.Upscale.SGSR1, GraphicsProfile.Renderer.DXVK, 60, true, true, 60);
    }

    public static void main(String[] args) {
        // --- presets valid on every tier, inside safe ranges ---
        for (GraphicsProfile.GpuTier tier : GraphicsProfile.GpuTier.values())
            for (GraphicsProfile.Preset p : GraphicsProfile.Preset.values()) {
                GraphicsProfile g = GraphicsProfile.preset("game-1", tier, p);
                t("preset valid " + tier + "/" + p, g.verdict().ok() && g.isPresetOf(p));
            }
        GraphicsProfile b = base610();
        t("610 SGSR1 render res 960x540", b.renderWidth() == 960 && b.renderHeight() == 540);
        t("610 balanced == base", b.equals(GraphicsProfile.preset("dino-storm", GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Preset.BALANCED)));
        t("mali preset never SGSR1", GraphicsProfile.preset("g", GraphicsProfile.GpuTier.MALI_MID, GraphicsProfile.Preset.PERFORMANCE).upscale == GraphicsProfile.Upscale.NONE);
        t("mali-mid preset never DXVK", GraphicsProfile.preset("g", GraphicsProfile.GpuTier.MALI_MID, GraphicsProfile.Preset.QUALITY).renderer == GraphicsProfile.Renderer.WINED3D);
        t("quality capped on 610", GraphicsProfile.preset("g", GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Preset.QUALITY).width == 1280);
        t("quality 1080p on high", GraphicsProfile.preset("g", GraphicsProfile.GpuTier.ADRENO_HIGH, GraphicsProfile.Preset.QUALITY).width == 1920);

        // --- invalid combos rejected with named codes (not clamped) ---
        probe("1080p on 610 rejected", rejects(() -> GraphicsProfile.of("g", GraphicsProfile.GpuTier.ADRENO_610,
                1920, 1080, 100, GraphicsProfile.Upscale.NONE, GraphicsProfile.Renderer.DXVK, 30, true, true, 60), "RESOLUTION_ABOVE_TIER_MAX"));
        probe("SGSR1 on Mali rejected", rejects(() -> GraphicsProfile.of("g", GraphicsProfile.GpuTier.MALI_HIGH,
                1280, 720, 75, GraphicsProfile.Upscale.SGSR1, GraphicsProfile.Renderer.DXVK, 60, true, true, 60), "SGSR1_REQUIRES_ADRENO"));
        probe("SGSR1 at scale100 rejected", rejects(() -> GraphicsProfile.of("g", GraphicsProfile.GpuTier.ADRENO_610,
                1280, 720, 100, GraphicsProfile.Upscale.SGSR1, GraphicsProfile.Renderer.DXVK, 60, true, true, 60), "SGSR1_REQUIRES_SCALE_BELOW_100"));
        probe("scale<100 without upscale rejected", rejects(() -> GraphicsProfile.of("g", GraphicsProfile.GpuTier.ADRENO_610,
                1280, 720, 75, GraphicsProfile.Upscale.NONE, GraphicsProfile.Renderer.DXVK, 60, true, true, 60), "SCALE_BELOW_100_REQUIRES_UPSCALE"));
        probe("SGSR1 scale50 on 610 below floor", rejects(() -> GraphicsProfile.of("g", GraphicsProfile.GpuTier.ADRENO_610,
                1280, 720, 50, GraphicsProfile.Upscale.SGSR1, GraphicsProfile.Renderer.DXVK, 60, true, true, 60), "SGSR1_SCALE_BELOW_610_FLOOR"));
        probe("DXVK on MALI_MID rejected", rejects(() -> GraphicsProfile.of("g", GraphicsProfile.GpuTier.MALI_MID,
                1280, 720, 100, GraphicsProfile.Upscale.NONE, GraphicsProfile.Renderer.DXVK, 60, true, true, 60), "DXVK_UNSUPPORTED_ON_TIER"));
        probe("fps 120 on 610 rejected", rejects(() -> GraphicsProfile.of("g", GraphicsProfile.GpuTier.ADRENO_610,
                1280, 720, 100, GraphicsProfile.Upscale.NONE, GraphicsProfile.Renderer.DXVK, 120, true, true, 60), "FPS_CAP_ABOVE_TIER_MAX"));
        probe("fps 37 not allowed value", rejects(() -> GraphicsProfile.of("g", GraphicsProfile.GpuTier.ADRENO_HIGH,
                1280, 720, 100, GraphicsProfile.Upscale.NONE, GraphicsProfile.Renderer.DXVK, 37, true, true, 60), "FPS_CAP_NOT_ALLOWED_VALUE"));
        probe("uncapped on 610 rejected", rejects(() -> GraphicsProfile.of("g", GraphicsProfile.GpuTier.ADRENO_610,
                1280, 720, 100, GraphicsProfile.Upscale.NONE, GraphicsProfile.Renderer.DXVK, 0, false, true, 60), "UNCAPPED_FPS_NOT_ALLOWED_ON_610"));
        probe("vsync cap above refresh rejected", rejects(() -> GraphicsProfile.of("g", GraphicsProfile.GpuTier.ADRENO_HIGH,
                1280, 720, 100, GraphicsProfile.Upscale.NONE, GraphicsProfile.Renderer.DXVK, 120, true, true, 60), "VSYNC_FPS_CAP_ABOVE_REFRESH"));
        probe("refresh 120 on 610 rejected", rejects(() -> GraphicsProfile.of("g", GraphicsProfile.GpuTier.ADRENO_610,
                1280, 720, 100, GraphicsProfile.Upscale.NONE, GraphicsProfile.Renderer.DXVK, 60, true, true, 120), "REFRESH_ABOVE_TIER_MAX"));
        probe("odd resolution rejected", rejects(() -> GraphicsProfile.of("g", GraphicsProfile.GpuTier.ADRENO_HIGH,
                1281, 720, 100, GraphicsProfile.Upscale.NONE, GraphicsProfile.Renderer.DXVK, 60, true, true, 60), "RESOLUTION_NOT_MULTIPLE_OF_4"));
        probe("below-min resolution rejected", rejects(() -> GraphicsProfile.of("g", GraphicsProfile.GpuTier.ADRENO_HIGH,
                320, 240, 100, GraphicsProfile.Upscale.NONE, GraphicsProfile.Renderer.DXVK, 60, true, true, 60), "RESOLUTION_BELOW_MIN"));
        probe("portrait aspect rejected", rejects(() -> GraphicsProfile.of("g", GraphicsProfile.GpuTier.ADRENO_HIGH,
                720, 1280, 100, GraphicsProfile.Upscale.NONE, GraphicsProfile.Renderer.DXVK, 60, true, true, 60), "ASPECT_OUT_OF_RANGE"));
        probe("scale 49 rejected", rejects(() -> GraphicsProfile.of("g", GraphicsProfile.GpuTier.ADRENO_HIGH,
                1280, 720, 49, GraphicsProfile.Upscale.SGSR1, GraphicsProfile.Renderer.DXVK, 60, true, true, 60), "RENDER_SCALE_OUT_OF_RANGE"));
        probe("scale 101 rejected", rejects(() -> GraphicsProfile.of("g", GraphicsProfile.GpuTier.ADRENO_HIGH,
                1280, 720, 101, GraphicsProfile.Upscale.NONE, GraphicsProfile.Renderer.DXVK, 60, true, true, 60), "RENDER_SCALE_OUT_OF_RANGE"));
        probe("upscale from tiny render rejected", rejects(() -> GraphicsProfile.of("g", GraphicsProfile.GpuTier.ADRENO_HIGH,
                800, 600, 50, GraphicsProfile.Upscale.SGSR1, GraphicsProfile.Renderer.DXVK, 60, true, true, 60), "RENDER_WIDTH_BELOW_UPSCALE_FLOOR"));
        probe("path gameId rejected", rejects(() -> GraphicsProfile.of("../etc/passwd", GraphicsProfile.GpuTier.ADRENO_610,
                1280, 720, 100, GraphicsProfile.Upscale.NONE, GraphicsProfile.Renderer.DXVK, 30, true, true, 60), "GAME_ID_INVALID"));
        probe("uppercase gameId rejected", rejects(() -> GraphicsProfile.of("Game", GraphicsProfile.GpuTier.ADRENO_610,
                1280, 720, 100, GraphicsProfile.Upscale.NONE, GraphicsProfile.Renderer.DXVK, 30, true, true, 60), "GAME_ID_INVALID"));
        probe("null tier rejected", rejects(() -> GraphicsProfile.of("g", null,
                1280, 720, 100, GraphicsProfile.Upscale.NONE, GraphicsProfile.Renderer.DXVK, 30, true, true, 60), "TIER_NULL"));
        // warnings do not block
        GraphicsProfile warn = GraphicsProfile.of("g", GraphicsProfile.GpuTier.ADRENO_610, 1280, 720, 75,
                GraphicsProfile.Upscale.SGSR1, GraphicsProfile.Renderer.DXVK, 60, true, false, 60);
        t("DXVK no-cache warning only", warn.verdict().ok()
                && warn.verdict().warnings.contains("DXVK_WITHOUT_SHADER_CACHE_STUTTER_RISK"));
        t("multi-error verdict lists all", GraphicsProfile.validate("BAD ID", GraphicsProfile.GpuTier.ADRENO_610,
                1920, 1080, 100, GraphicsProfile.Upscale.SGSR1, GraphicsProfile.Renderer.DXVK, 120, true, true, 120).errors.size() >= 4);

        // --- diff / undo / redo ---
        GraphicsProfile.Editor ed = new GraphicsProfile.Editor(GraphicsProfile.Mode.PRO, b);
        GraphicsProfile perf = GraphicsProfile.preset("dino-storm", GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Preset.PERFORMANCE);
        List<String> d = ed.applyPreset(GraphicsProfile.Preset.PERFORMANCE);
        t("preset diff names changed fields", d.contains("fpsCap: 60 -> 60") == false
                && d.stream().anyMatch(s -> s.startsWith("vsync:")) && ed.current().equals(perf));
        t("diff identical empty", GraphicsProfile.diff(perf, perf).isEmpty());
        t("undo restores", ed.undo() && ed.current().equals(b));
        t("redo reapplies", ed.redo() && ed.current().equals(perf));
        ed.undo();
        ed.applyPreset(GraphicsProfile.Preset.SAFE);
        t("new edit clears redo", ed.redoDepth() == 0 && !ed.redo());
        GraphicsProfile.Editor fresh = new GraphicsProfile.Editor(GraphicsProfile.Mode.PRO, b);
        t("undo past start refused", !fresh.undo() && fresh.current().equals(b));
        t("no-op preset pushes no history", fresh.applyPreset(GraphicsProfile.Preset.BALANCED).isEmpty() && fresh.undoDepth() == 0);
        // history bounded
        GraphicsProfile.Editor hist = new GraphicsProfile.Editor(GraphicsProfile.Mode.PRO, b);
        for (int i = 0; i < 50; i++) hist.applyPreset(i % 2 == 0 ? GraphicsProfile.Preset.SAFE : GraphicsProfile.Preset.BALANCED);
        t("history bounded at 32", hist.undoDepth() == GraphicsProfile.Editor.HISTORY_MAX);

        // --- Simple locked-safe vs Pro ---
        GraphicsProfile.Editor simple = new GraphicsProfile.Editor(GraphicsProfile.Mode.SIMPLE,
                GraphicsProfile.preset("dino-storm", GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Preset.SAFE));
        simple.applyPreset(GraphicsProfile.Preset.BALANCED);
        t("simple preset choice allowed", simple.current().equals(b));
        probe("simple direct edit locked", rejects(() -> simple.edit(perf), "SIMPLE_LOCKED_SAFE"));
        probe("simple start non-preset rejected", rejects(() -> new GraphicsProfile.Editor(GraphicsProfile.Mode.SIMPLE, warn),
                "SIMPLE_REQUIRES_PRESET_PROFILE"));
        GraphicsProfile.Editor pro = new GraphicsProfile.Editor(GraphicsProfile.Mode.PRO, warn);
        probe("pro->simple on non-preset rejected", rejects(() -> pro.setMode(GraphicsProfile.Mode.SIMPLE),
                "SIMPLE_REQUIRES_PRESET_PROFILE"));
        pro.applyPreset(GraphicsProfile.Preset.SAFE); pro.setMode(GraphicsProfile.Mode.SIMPLE);
        t("pro->simple on preset allowed", pro.mode() == GraphicsProfile.Mode.SIMPLE);
        probe("pro edit cannot change game", rejects(() -> new GraphicsProfile.Editor(GraphicsProfile.Mode.PRO, b)
                .edit(GraphicsProfile.preset("other-game", GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Preset.SAFE)),
                "EDIT_CANNOT_CHANGE_GAME_OR_TIER"));
        probe("pro edit cannot change tier", rejects(() -> new GraphicsProfile.Editor(GraphicsProfile.Mode.PRO, b)
                .edit(GraphicsProfile.preset("dino-storm", GraphicsProfile.GpuTier.ADRENO_HIGH, GraphicsProfile.Preset.SAFE)),
                "EDIT_CANNOT_CHANGE_GAME_OR_TIER"));

        // --- export/import round-trip + strict rejection ---
        String exp = b.export();
        t("export round-trip identity", GraphicsProfile.importProfile(exp, GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Mode.PRO).equals(b));
        t("export has no path/secret chars", !exp.contains("/") && !exp.contains("\\") && !exp.contains(":"));
        t("simple import of preset ok", GraphicsProfile.importProfile(exp, GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Mode.SIMPLE).equals(b));
        probe("simple import non-preset rejected", rejects(() ->
                GraphicsProfile.importProfile(warn.export(), GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Mode.SIMPLE),
                "SIMPLE_IMPORT_REQUIRES_PRESET"));
        probe("tier mismatch import rejected", rejects(() ->
                GraphicsProfile.importProfile(exp, GraphicsProfile.GpuTier.ADRENO_HIGH, GraphicsProfile.Mode.PRO), "IMPORT_TIER_MISMATCH"));
        probe("unknown key rejected", rejects(() ->
                GraphicsProfile.importProfile(exp + "extra=1\n", GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Mode.PRO), "IMPORT_UNKNOWN_KEY"));
        probe("duplicate key rejected", rejects(() ->
                GraphicsProfile.importProfile(exp + "width=1280\n", GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Mode.PRO), "IMPORT_DUPLICATE_KEY"));
        probe("missing key rejected", rejects(() ->
                GraphicsProfile.importProfile(exp.replace("vsync=true\n", ""), GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Mode.PRO), "IMPORT_MISSING_KEY"));
        probe("path injection rejected", rejects(() ->
                GraphicsProfile.importProfile(exp.replace("gameId=dino-storm", "gameId=/sdcard/game"),
                        GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Mode.PRO), "IMPORT_PATH_OR_SECRET_MATERIAL"));
        probe("secret injection rejected", rejects(() ->
                GraphicsProfile.importProfile(exp.replace("gameId=dino-storm", "gameId=token-abc"),
                        GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Mode.PRO), "IMPORT_PATH_OR_SECRET_MATERIAL"));
        probe("windows path rejected", rejects(() ->
                GraphicsProfile.importProfile(exp.replace("width=1280", "width=C:\\games"),
                        GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Mode.PRO), "IMPORT_PATH_OR_SECRET_MATERIAL"));
        probe("leading-zero int rejected", rejects(() ->
                GraphicsProfile.importProfile(exp.replace("width=1280", "width=01280"),
                        GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Mode.PRO), "IMPORT_BAD_INT_LEADING_ZERO"));
        probe("signed int rejected", rejects(() ->
                GraphicsProfile.importProfile(exp.replace("fpsCap=60", "fpsCap=+60"),
                        GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Mode.PRO), "IMPORT_BAD_INT"));
        probe("lowercase enum rejected", rejects(() ->
                GraphicsProfile.importProfile(exp.replace("renderer=DXVK", "renderer=dxvk"),
                        GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Mode.PRO), "IMPORT_BAD_ENUM"));
        probe("bool variant rejected", rejects(() ->
                GraphicsProfile.importProfile(exp.replace("vsync=true", "vsync=yes"),
                        GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Mode.PRO), "IMPORT_BAD_BOOL"));
        probe("version 2 rejected", rejects(() ->
                GraphicsProfile.importProfile(exp.replace("version=1", "version=2"),
                        GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Mode.PRO), "IMPORT_VERSION_UNSUPPORTED"));
        probe("CRLF rejected", rejects(() ->
                GraphicsProfile.importProfile(exp.replace("\n", "\r\n"),
                        GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Mode.PRO), "IMPORT_NON_CANONICAL_CHAR"));
        probe("unsafe imported combo revalidated", rejects(() ->
                GraphicsProfile.importProfile(exp.replace("width=1280", "width=1920")
                        .replace("height=720", "height=1080"), GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Mode.PRO),
                "RESOLUTION_ABOVE_TIER_MAX"));
        probe("oversize import rejected", rejects(() ->
                GraphicsProfile.importProfile(exp + "x".repeat(3000), GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Mode.PRO),
                "IMPORT_OVERSIZE"));
        probe("empty import rejected", rejects(() ->
                GraphicsProfile.importProfile("", GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Mode.PRO), "IMPORT_EMPTY"));
        probe("null import rejected", rejects(() ->
                GraphicsProfile.importProfile(null, GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Mode.PRO), "IMPORT_NULL"));
        probe("whitespace-padded value rejected", rejects(() ->
                GraphicsProfile.importProfile(exp.replace("width=1280", "width= 1280"),
                        GraphicsProfile.GpuTier.ADRENO_610, GraphicsProfile.Mode.PRO), "IMPORT_NON_CANONICAL_VALUE"));
        // every preset round-trips on its tier
        for (GraphicsProfile.GpuTier tier : GraphicsProfile.GpuTier.values())
            for (GraphicsProfile.Preset p : GraphicsProfile.Preset.values()) {
                GraphicsProfile g = GraphicsProfile.preset("rt-game", tier, p);
                t("round-trip " + tier + "/" + p,
                        GraphicsProfile.importProfile(g.export(), tier, GraphicsProfile.Mode.SIMPLE).equals(g));
            }

        System.out.println("tests=" + tests + " probes=" + probes
                + " total=" + (tests + probes) + " failures=" + failures);
        System.out.println(failures == 0 ? "ALL PASS" : "FAILURES PRESENT");
        if (failures != 0) System.exit(1);
    }
}
