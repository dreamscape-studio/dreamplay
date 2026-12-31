package com.dreamscape.dreamplay.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Per-game graphics profile editor model (staging JVM only, no Android deps).
 *
 * Rules are model rules, not device measurements: nothing here claims a real
 * GPU behaves this way; device verification is NOT TESTED. Unsafe or invalid
 * combinations are REJECTED with named error codes, never silently clamped,
 * so the UI can explain exactly what to change.
 */
public final class GraphicsProfile {

    public enum GpuTier {
        //          adreno maxW  maxH  maxPixels  maxFps maxRefresh dxvkOk
        ADRENO_610(true,  1280, 720,  1280*720,  60,    60,        true),
        ADRENO_HIGH(true, 2560, 1440, 2560*1440, 120,   120,       true),
        MALI_MID(false,   1600, 900,  1600*900,  60,    90,        false),
        MALI_HIGH(false,  2560, 1440, 2560*1440, 120,   120,       true);

        final boolean adreno; final int maxW, maxH, maxPixels, maxFps, maxRefresh;
        final boolean dxvkOk;
        GpuTier(boolean a, int w, int h, int px, int fps, int ref, boolean dxvk) {
            adreno = a; maxW = w; maxH = h; maxPixels = px;
            maxFps = fps; maxRefresh = ref; dxvkOk = dxvk;
        }
    }

    public enum Upscale { NONE, SGSR1 }        // SGSR1 = Snapdragon GSR, Adreno only
    public enum Renderer { DXVK, WINED3D }
    public enum Mode { SIMPLE, PRO }
    public enum Preset { SAFE, BALANCED, PERFORMANCE, QUALITY }

    public static final int MIN_W = 640, MIN_H = 360;
    public static final int MIN_SCALE = 50, MAX_SCALE = 100;
    private static final int[] FPS_CAPS = {0, 24, 30, 45, 60, 90, 120}; // 0 = uncapped
    private static final int[] REFRESH = {60, 90, 120};

    public final String gameId;
    public final GpuTier tier;
    public final int width, height;          // output resolution
    public final int renderScalePercent;     // render res = output * scale/100
    public final Upscale upscale;
    public final Renderer renderer;
    public final int fpsCap;                 // 0 = uncapped
    public final boolean vsync;
    public final boolean shaderCache;
    public final int refreshHz;

    private GraphicsProfile(String gameId, GpuTier tier, int w, int h, int scale,
                            Upscale up, Renderer r, int fps, boolean vsync,
                            boolean cache, int refresh) {
        this.gameId = gameId; this.tier = tier; this.width = w; this.height = h;
        this.renderScalePercent = scale; this.upscale = up; this.renderer = r;
        this.fpsCap = fps; this.vsync = vsync; this.shaderCache = cache;
        this.refreshHz = refresh;
    }

    /** Validation result: empty errors = valid. Warnings never block. */
    public static final class Verdict {
        public final List<String> errors, warnings;
        Verdict(List<String> e, List<String> w) { errors = List.copyOf(e); warnings = List.copyOf(w); }
        public boolean ok() { return errors.isEmpty(); }
    }

    public static Verdict validate(String gameId, GpuTier tier, int w, int h, int scale,
                                   Upscale up, Renderer r, int fps, boolean vsync,
                                   boolean cache, int refresh) {
        List<String> e = new ArrayList<>(), warn = new ArrayList<>();
        if (!validGameId(gameId)) e.add("GAME_ID_INVALID");
        if (tier == null) { e.add("TIER_NULL"); return new Verdict(e, warn); }
        if (up == null) e.add("UPSCALE_NULL");
        if (r == null) e.add("RENDERER_NULL");

        if (w < MIN_W || h < MIN_H) e.add("RESOLUTION_BELOW_MIN");
        if (w > tier.maxW || h > tier.maxH) e.add("RESOLUTION_ABOVE_TIER_MAX");
        if ((long) w * h > tier.maxPixels) e.add("PIXELS_ABOVE_TIER_MAX");
        if (w % 4 != 0 || h % 4 != 0) e.add("RESOLUTION_NOT_MULTIPLE_OF_4");
        // Aspect between 4:3 and 21:9 (integer cross-multiplication, no float).
        if (h > 0 && (3L * w < 4L * h || 9L * w > 21L * h)) e.add("ASPECT_OUT_OF_RANGE");

        if (scale < MIN_SCALE || scale > MAX_SCALE) e.add("RENDER_SCALE_OUT_OF_RANGE");
        if (up == Upscale.SGSR1) {
            if (!tier.adreno) e.add("SGSR1_REQUIRES_ADRENO");
            if (scale >= 100) e.add("SGSR1_REQUIRES_SCALE_BELOW_100");
            if (tier == GpuTier.ADRENO_610 && scale < 60) e.add("SGSR1_SCALE_BELOW_610_FLOOR");
        }
        if (up == Upscale.NONE && scale != 100) e.add("SCALE_BELOW_100_REQUIRES_UPSCALE");

        if (r == Renderer.DXVK && !tier.dxvkOk) e.add("DXVK_UNSUPPORTED_ON_TIER");
        if (r == Renderer.DXVK && !cache) warn.add("DXVK_WITHOUT_SHADER_CACHE_STUTTER_RISK");
        if (r == Renderer.WINED3D && tier == GpuTier.ADRENO_HIGH) warn.add("WINED3D_ON_HIGH_TIER_DXVK_PREFERRED");

        boolean fpsKnown = false;
        for (int f : FPS_CAPS) if (f == fps) fpsKnown = true;
        if (!fpsKnown) e.add("FPS_CAP_NOT_ALLOWED_VALUE");
        if (fps > tier.maxFps) e.add("FPS_CAP_ABOVE_TIER_MAX");
        if (fps == 0 && tier == GpuTier.ADRENO_610) e.add("UNCAPPED_FPS_NOT_ALLOWED_ON_610");

        boolean refKnown = false;
        for (int f : REFRESH) if (f == refresh) refKnown = true;
        if (!refKnown) e.add("REFRESH_NOT_ALLOWED_VALUE");
        if (refresh > tier.maxRefresh) e.add("REFRESH_ABOVE_TIER_MAX");
        if (vsync && fps != 0 && fps > refresh) e.add("VSYNC_FPS_CAP_ABOVE_REFRESH");
        if (!vsync && fps == 0) warn.add("NO_VSYNC_UNCAPPED_TEARING_RISK");

        // Render resolution floor: upscaling from below 480p-wide is mush.
        if (up == Upscale.SGSR1 && (long) w * scale / 100 < 640) e.add("RENDER_WIDTH_BELOW_UPSCALE_FLOOR");
        return new Verdict(e, warn);
    }

    public static boolean validGameId(String id) {
        if (id == null || id.isEmpty() || id.length() > 64) return false;
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-';
            if (!ok) return false;
        }
        return id.charAt(0) != '-' && id.charAt(id.length() - 1) != '-'
                && !id.contains("--");
    }

    /** Factory: throws IllegalArgumentException listing every error code. */
    public static GraphicsProfile of(String gameId, GpuTier tier, int w, int h, int scale,
                                     Upscale up, Renderer r, int fps, boolean vsync,
                                     boolean cache, int refresh) {
        Verdict v = validate(gameId, tier, w, h, scale, up, r, fps, vsync, cache, refresh);
        if (!v.ok()) throw new IllegalArgumentException(String.join(",", v.errors));
        return new GraphicsProfile(gameId, tier, w, h, scale, up, r, fps, vsync, cache, refresh);
    }

    public Verdict verdict() {
        return validate(gameId, tier, width, height, renderScalePercent, upscale,
                renderer, fpsCap, vsync, shaderCache, refreshHz);
    }

    /** Render (internal) resolution after scale, rounded down to multiple of 4. */
    public int renderWidth()  { return (width * renderScalePercent / 100) & ~3; }
    public int renderHeight() { return (height * renderScalePercent / 100) & ~3; }

    // ---- Presets: always inside the tier's safe range by construction. ----
    public static GraphicsProfile preset(String gameId, GpuTier tier, Preset p) {
        Objects.requireNonNull(tier); Objects.requireNonNull(p);
        boolean adreno = tier.adreno;
        Renderer dxvkOrFallback = tier.dxvkOk ? Renderer.DXVK : Renderer.WINED3D;
        switch (p) {
            case SAFE:
                return of(gameId, tier, 1280, 720, adreno ? 75 : 100,
                        adreno ? Upscale.SGSR1 : Upscale.NONE,
                        dxvkOrFallback, 30, true, true, 60);
            case BALANCED:
                if (tier == GpuTier.ADRENO_610)
                    return of(gameId, tier, 1280, 720, 75, Upscale.SGSR1,
                            Renderer.DXVK, 60, true, true, 60);
                return of(gameId, tier, 1600, 900, adreno ? 75 : 100,
                        adreno ? Upscale.SGSR1 : Upscale.NONE,
                        dxvkOrFallback, 60, true, true, 60);
            case PERFORMANCE:
                return of(gameId, tier, 1280, 720, adreno ? 60 : 100,
                        adreno ? Upscale.SGSR1 : Upscale.NONE,
                        dxvkOrFallback, Math.min(60, tier.maxFps), false, true, 60);
            case QUALITY:
                if (tier == GpuTier.ADRENO_610 || tier == GpuTier.MALI_MID)
                    return of(gameId, tier, 1280, 720, 100, Upscale.NONE,
                            dxvkOrFallback, 30, true, true, 60);
                return of(gameId, tier, 1920, 1080, 100, Upscale.NONE,
                        dxvkOrFallback, 60, true, true, 60);
            default: throw new AssertionError(p);
        }
    }

    public boolean isPresetOf(Preset p) {
        return equals(preset(gameId, tier, p));
    }
    public boolean isAnyPreset() {
        for (Preset p : Preset.values()) if (isPresetOf(p)) return true;
        return false;
    }

    // ---- Diff ----
    /** Ordered "field: old -> new" lines; empty when identical. */
    public static List<String> diff(GraphicsProfile a, GraphicsProfile b) {
        List<String> d = new ArrayList<>();
        cmp(d, "gameId", a.gameId, b.gameId);
        cmp(d, "tier", a.tier, b.tier);
        cmp(d, "width", a.width, b.width);
        cmp(d, "height", a.height, b.height);
        cmp(d, "renderScalePercent", a.renderScalePercent, b.renderScalePercent);
        cmp(d, "upscale", a.upscale, b.upscale);
        cmp(d, "renderer", a.renderer, b.renderer);
        cmp(d, "fpsCap", a.fpsCap, b.fpsCap);
        cmp(d, "vsync", a.vsync, b.vsync);
        cmp(d, "shaderCache", a.shaderCache, b.shaderCache);
        cmp(d, "refreshHz", a.refreshHz, b.refreshHz);
        return List.copyOf(d);
    }
    private static void cmp(List<String> d, String f, Object x, Object y) {
        if (!Objects.equals(x, y)) d.add(f + ": " + x + " -> " + y);
    }

    // ---- Editor: Simple locked-safe vs Pro editable, bounded undo/redo. ----
    public static final class Editor {
        public static final int HISTORY_MAX = 32;
        private Mode mode;
        private GraphicsProfile current;
        private final Deque<GraphicsProfile> undo = new ArrayDeque<>();
        private final Deque<GraphicsProfile> redo = new ArrayDeque<>();

        public Editor(Mode mode, GraphicsProfile start) {
            this.mode = Objects.requireNonNull(mode);
            this.current = Objects.requireNonNull(start);
            if (mode == Mode.SIMPLE && !start.isAnyPreset())
                throw new IllegalArgumentException("SIMPLE_REQUIRES_PRESET_PROFILE");
        }
        public Mode mode() { return mode; }
        public GraphicsProfile current() { return current; }
        public int undoDepth() { return undo.size(); }
        public int redoDepth() { return redo.size(); }

        /** Simple->Pro always allowed; Pro->Simple only on a preset profile. */
        public void setMode(Mode m) {
            if (m == Mode.SIMPLE && !current.isAnyPreset())
                throw new IllegalArgumentException("SIMPLE_REQUIRES_PRESET_PROFILE");
            mode = m;
        }

        private void push(GraphicsProfile next) {
            undo.push(current);
            while (undo.size() > HISTORY_MAX) undo.removeLast();
            redo.clear();
            current = next;
        }

        /** Preset choice: the only edit Simple allows; also allowed in Pro. */
        public List<String> applyPreset(Preset p) {
            GraphicsProfile next = preset(current.gameId, current.tier, p);
            List<String> d = diff(current, next);
            if (!d.isEmpty()) push(next);
            return d;
        }

        /** Direct field edit: Pro only, fully re-validated, same game+tier. */
        public List<String> edit(GraphicsProfile next) {
            if (mode == Mode.SIMPLE)
                throw new IllegalStateException("SIMPLE_LOCKED_SAFE_PRESET_ONLY");
            Objects.requireNonNull(next);
            if (!next.gameId.equals(current.gameId) || next.tier != current.tier)
                throw new IllegalArgumentException("EDIT_CANNOT_CHANGE_GAME_OR_TIER");
            List<String> d = diff(current, next);
            if (!d.isEmpty()) push(next);
            return d;
        }

        public boolean undo() {
            if (undo.isEmpty()) return false;
            redo.push(current);
            current = undo.pop();
            return true;
        }
        public boolean redo() {
            if (redo.isEmpty()) return false;
            undo.push(current);
            current = redo.pop();
            return true;
        }
    }

    // ---- Export / import: canonical, strict, no paths, no secrets. ----
    public static final int EXPORT_MAX_BYTES = 2048;
    private static final String[] KEYS = {
        "version", "gameId", "tier", "width", "height", "renderScalePercent",
        "upscale", "renderer", "fpsCap", "vsync", "shaderCache", "refreshHz"};

    public String export() {
        StringBuilder sb = new StringBuilder();
        sb.append("version=1\n");
        sb.append("gameId=").append(gameId).append('\n');
        sb.append("tier=").append(tier).append('\n');
        sb.append("width=").append(width).append('\n');
        sb.append("height=").append(height).append('\n');
        sb.append("renderScalePercent=").append(renderScalePercent).append('\n');
        sb.append("upscale=").append(upscale).append('\n');
        sb.append("renderer=").append(renderer).append('\n');
        sb.append("fpsCap=").append(fpsCap).append('\n');
        sb.append("vsync=").append(vsync).append('\n');
        sb.append("shaderCache=").append(shaderCache).append('\n');
        sb.append("refreshHz=").append(refreshHz).append('\n');
        return sb.toString();
    }

    /**
     * Strict import. Rejects: oversize, CR/NUL/non-ASCII, path or secret
     * material anywhere, unknown/duplicate/missing keys, non-canonical
     * numbers/booleans/enums, wrong version, tier mismatch with the target
     * device tier, any profile the validator rejects, and (in Simple mode)
     * any non-preset profile.
     */
    public static GraphicsProfile importProfile(String text, GpuTier targetTier, Mode mode) {
        if (text == null) throw new IllegalArgumentException("IMPORT_NULL");
        if (text.length() > EXPORT_MAX_BYTES) throw new IllegalArgumentException("IMPORT_OVERSIZE");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\r' || c == 0 || c > 126) throw new IllegalArgumentException("IMPORT_NON_CANONICAL_CHAR");
            if (c < 32 && c != '\n') throw new IllegalArgumentException("IMPORT_CONTROL_CHAR");
        }
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        for (String bad : new String[]{"/", "\\", ":", "~", "..", "http", "password",
                "secret", "token", "credential", "api_key", "apikey", "bearer", ".exe", ".dll"})
            if (lower.contains(bad)) throw new IllegalArgumentException("IMPORT_PATH_OR_SECRET_MATERIAL");

        Map<String, String> m = new LinkedHashMap<>();
        String body = text.endsWith("\n") ? text.substring(0, text.length() - 1) : text;
        if (body.isEmpty()) throw new IllegalArgumentException("IMPORT_EMPTY");
        for (String line : body.split("\n", -1)) {
            int eq = line.indexOf('=');
            if (eq <= 0 || eq != line.lastIndexOf('='))
                throw new IllegalArgumentException("IMPORT_MALFORMED_LINE");
            String k = line.substring(0, eq), v = line.substring(eq + 1);
            boolean known = false;
            for (String key : KEYS) if (key.equals(k)) known = true;
            if (!known) throw new IllegalArgumentException("IMPORT_UNKNOWN_KEY:" + k);
            if (m.put(k, v) != null) throw new IllegalArgumentException("IMPORT_DUPLICATE_KEY:" + k);
            if (v.isEmpty() || !v.equals(v.trim())) throw new IllegalArgumentException("IMPORT_NON_CANONICAL_VALUE");
        }
        for (String key : KEYS)
            if (!m.containsKey(key)) throw new IllegalArgumentException("IMPORT_MISSING_KEY:" + key);
        if (!"1".equals(m.get("version"))) throw new IllegalArgumentException("IMPORT_VERSION_UNSUPPORTED");

        GpuTier tier = parseEnum(GpuTier.class, m.get("tier"));
        if (targetTier != null && tier != targetTier)
            throw new IllegalArgumentException("IMPORT_TIER_MISMATCH");
        GraphicsProfile p = of(m.get("gameId"), tier,
                parseCanonicalInt(m.get("width")), parseCanonicalInt(m.get("height")),
                parseCanonicalInt(m.get("renderScalePercent")),
                parseEnum(Upscale.class, m.get("upscale")),
                parseEnum(Renderer.class, m.get("renderer")),
                parseCanonicalInt(m.get("fpsCap")),
                parseCanonicalBool(m.get("vsync")),
                parseCanonicalBool(m.get("shaderCache")),
                parseCanonicalInt(m.get("refreshHz")));
        if (mode == Mode.SIMPLE && !p.isAnyPreset())
            throw new IllegalArgumentException("SIMPLE_IMPORT_REQUIRES_PRESET");
        return p;
    }

    private static int parseCanonicalInt(String s) {
        // Canonical: digits only, no sign, no leading zero unless "0" itself.
        if (s.isEmpty() || s.length() > 6) throw new IllegalArgumentException("IMPORT_BAD_INT");
        for (int i = 0; i < s.length(); i++)
            if (s.charAt(i) < '0' || s.charAt(i) > '9')
                throw new IllegalArgumentException("IMPORT_BAD_INT");
        if (s.length() > 1 && s.charAt(0) == '0')
            throw new IllegalArgumentException("IMPORT_BAD_INT_LEADING_ZERO");
        return Integer.parseInt(s);
    }
    private static boolean parseCanonicalBool(String s) {
        if ("true".equals(s)) return true;
        if ("false".equals(s)) return false;
        throw new IllegalArgumentException("IMPORT_BAD_BOOL");
    }
    private static <E extends Enum<E>> E parseEnum(Class<E> type, String s) {
        for (E e : type.getEnumConstants()) if (e.name().equals(s)) return e;
        throw new IllegalArgumentException("IMPORT_BAD_ENUM:" + s);
    }

    @Override public boolean equals(Object o) {
        if (!(o instanceof GraphicsProfile)) return false;
        GraphicsProfile p = (GraphicsProfile) o;
        return gameId.equals(p.gameId) && tier == p.tier && width == p.width
                && height == p.height && renderScalePercent == p.renderScalePercent
                && upscale == p.upscale && renderer == p.renderer && fpsCap == p.fpsCap
                && vsync == p.vsync && shaderCache == p.shaderCache && refreshHz == p.refreshHz;
    }
    @Override public int hashCode() {
        return Objects.hash(gameId, tier, width, height, renderScalePercent, upscale,
                renderer, fpsCap, vsync, shaderCache, refreshHz);
    }
    @Override public String toString() {
        return gameId + "@" + tier + " " + width + "x" + height + " scale" + renderScalePercent
                + " " + upscale + " " + renderer + " fps" + fpsCap
                + " vsync=" + vsync + " cache=" + shaderCache + " " + refreshHz + "Hz";
    }
}
