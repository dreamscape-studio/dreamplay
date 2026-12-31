package com.dreamscape.dreamplay.core;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Declarative compatibility profile for one game on one device class.
 *
 * <p>Security contract: a profile is data, never code. The JSON schema is a
 * strict whitelist; unknown fields are rejected, and executable-shaped fields
 * (script / command / dll / shell / exec / ...) are rejected by name at any
 * nesting level, before any other validation. There is deliberately no field
 * for a command line, DLL override, environment variable, or file path.
 */
public final class CompatProfile {
    public static final int SCHEMA_VERSION = 1;

    private static final Pattern ID_PATTERN = Pattern.compile("[a-z0-9][a-z0-9._-]{0,63}");
    private static final Set<Integer> ALLOWED_DIRECTX = Set.of(0, 7, 8, 9, 10, 11, 12);
    private static final Set<String> ALLOWED_KEYS = Set.of(
            "schemaVersion", "id", "gameName", "preset", "engine", "graphicsPath",
            "directX", "width", "height", "fpsCap", "ramLimitMb", "notes");
    /** Rejected by name wherever they appear, even nested inside other values. */
    private static final Set<String> FORBIDDEN_KEYS = Set.of(
            "script", "command", "cmd", "shell", "exec", "executable", "dll",
            "dlloverride", "dlloverrides", "env", "environment", "path", "args",
            "arguments", "postinstall", "preinstall", "hook", "hooks", "winecfg",
            "registry", "reg", "url", "download");

    private final String id;
    private final String gameName;
    private final Preset preset;          // nullable: fully custom profile
    private final Engine engine;
    private final GraphicsPath graphicsPath;
    private final int directX;
    private final int width;
    private final int height;
    private final int fpsCap;             // 0 = uncapped
    private final long ramLimitMb;        // 0 = no explicit limit
    private final String notes;

    public CompatProfile(String id, String gameName, Preset preset, Engine engine,
                         GraphicsPath graphicsPath, int directX, int width, int height,
                         int fpsCap, long ramLimitMb, String notes) {
        if (id == null || !ID_PATTERN.matcher(id).matches())
            throw new IllegalArgumentException("Invalid profile id (lowercase letters/digits/._-, max 64): " + id);
        if (gameName == null || gameName.isBlank() || gameName.length() > 128)
            throw new IllegalArgumentException("gameName must be 1..128 chars");
        this.id = id;
        this.gameName = gameName.trim();
        this.preset = preset;
        this.engine = Objects.requireNonNull(engine, "engine");
        this.graphicsPath = Objects.requireNonNull(graphicsPath, "graphicsPath");
        if (!ALLOWED_DIRECTX.contains(directX))
            throw new IllegalArgumentException("directX must be one of " + ALLOWED_DIRECTX + ": " + directX);
        this.directX = directX;
        if (width < 320 || width > 3840 || height < 200 || height > 2160)
            throw new IllegalArgumentException("Resolution out of range (320x200 .. 3840x2160): " + width + "x" + height);
        this.width = width;
        this.height = height;
        if (fpsCap != 0 && (fpsCap < 15 || fpsCap > 120))
            throw new IllegalArgumentException("fpsCap must be 0 (uncapped) or 15..120: " + fpsCap);
        this.fpsCap = fpsCap;
        if (ramLimitMb < 0 || ramLimitMb > 32768)
            throw new IllegalArgumentException("ramLimitMb must be 0..32768: " + ramLimitMb);
        this.ramLimitMb = ramLimitMb;
        this.notes = notes == null ? "" : notes;
        if (this.notes.length() > 512) throw new IllegalArgumentException("notes max 512 chars");
        String inconsistency = pathDirectXInconsistency(graphicsPath, directX);
        if (inconsistency != null) throw new IllegalArgumentException(inconsistency);
    }

    private static String pathDirectXInconsistency(GraphicsPath path, int directX) {
        if (path == GraphicsPath.VKD3D && directX != 12) return "VKD3D requires directX=12";
        if (directX == 12 && path != GraphicsPath.VKD3D) return "directX=12 requires VKD3D";
        // DXVK-Sarek implements D3D3/5/6/7 via D7VK (Vulkan 1.1), so it is a
        // legal DirectDraw fallback; legacy/modern DXVK start at D3D8.
        if (path == GraphicsPath.DXVK_SAREK && directX > 11)
            return path + " requires directX <= 11";
        if ((path == GraphicsPath.DXVK_LEGACY || path == GraphicsPath.DXVK_MODERN)
                && (directX < 8 || directX > 11))
            return path + " requires directX 8..11";
        if (path != GraphicsPath.WINE_D3D && path != GraphicsPath.DXVK_SAREK
                && directX > 0 && directX <= 7)
            return "DirectDraw/DX7 requires WINE_D3D or DXVK-Sarek (D7VK)";
        return null;
    }

    /** Profile built from a preset's defaults; caller may then derive variants. */
    public static CompatProfile fromPreset(String id, String gameName, Preset preset) {
        Objects.requireNonNull(preset, "preset");
        return new CompatProfile(id, gameName, preset, preset.engine(), preset.graphicsPath(),
                preset.directX(), preset.width(), preset.height(), preset.fpsCap(), 0, "");
    }

    public String id() { return id; }
    public String gameName() { return gameName; }
    public Preset preset() { return preset; }
    public Engine engine() { return engine; }
    public GraphicsPath graphicsPath() { return graphicsPath; }
    public int directX() { return directX; }
    public int width() { return width; }
    public int height() { return height; }
    public int fpsCap() { return fpsCap; }
    public long ramLimitMb() { return ramLimitMb; }
    public String notes() { return notes; }

    public CompatProfile withGraphicsPath(GraphicsPath path) {
        return new CompatProfile(id, gameName, preset, engine, path, directX,
                width, height, fpsCap, ramLimitMb, notes);
    }

    public CompatProfile withResolution(int w, int h) {
        return new CompatProfile(id, gameName, preset, engine, graphicsPath, directX,
                w, h, fpsCap, ramLimitMb, notes);
    }

    /** Throws if this profile cannot run on the device (e.g. DX12 on Adreno 610). */
    public void validateForDevice(DeviceProfile device) {
        Objects.requireNonNull(device, "device");
        String rejection = device.graphicsPathRejection(graphicsPath, directX);
        if (rejection != null)
            throw new UnsupportedGraphicsException(
                    "Profile '" + id + "' cannot run on " + device.gpuModel() + ": " + rejection);
        if (ramLimitMb > 0 && ramLimitMb > device.totalRamMb())
            throw new IllegalArgumentException(
                    "Profile '" + id + "' needs " + ramLimitMb + " MB RAM, device has " + device.totalRamMb() + " MB");
    }

    /**
     * Same profile with the graphics path re-chosen for this device.
     * Upgrades Sarek/legacy to modern DXVK on strong devices, and downgrades
     * an unsupported modern-DXVK request to the device's safe path — but a
     * DX12 profile on a device without DX12 still throws (no silent fake).
     */
    public CompatProfile resolvedFor(DeviceProfile device) {
        Objects.requireNonNull(device, "device");
        GraphicsPath chosen = device.chooseGraphicsPath(directX); // throws for DX12 on weak
        CompatProfile resolved = (chosen == graphicsPath) ? this : withGraphicsPath(chosen);
        resolved.validateForDevice(device);
        return resolved;
    }

    // ---- JSON ----

    public Map<String, Object> toJsonMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("schemaVersion", (long) SCHEMA_VERSION);
        m.put("id", id);
        m.put("gameName", gameName);
        if (preset != null) m.put("preset", preset.name());
        m.put("engine", engine.name());
        m.put("graphicsPath", graphicsPath.name());
        m.put("directX", (long) directX);
        m.put("width", (long) width);
        m.put("height", (long) height);
        m.put("fpsCap", (long) fpsCap);
        m.put("ramLimitMb", ramLimitMb);
        if (!notes.isEmpty()) m.put("notes", notes);
        return m;
    }

    public String toJson() { return JsonMini.stringify(toJsonMap()); }

    public static CompatProfile fromJson(String json) {
        return fromJsonMap(JsonMini.parseObject(json));
    }

    static CompatProfile fromJsonMap(Map<String, Object> map) {
        rejectForbiddenKeys(map, "$");
        for (String key : map.keySet())
            if (!ALLOWED_KEYS.contains(key))
                throw new IllegalArgumentException("Unknown field in compat profile: \"" + key + "\"");
        long schema = requireLong(map, "schemaVersion");
        if (schema != SCHEMA_VERSION)
            throw new IllegalArgumentException("Unsupported schemaVersion: " + schema + " (expected " + SCHEMA_VERSION + ")");
        String presetName = optionalString(map, "preset");
        Preset preset = presetName == null ? null : parseEnum(Preset.class, presetName, "preset");
        return new CompatProfile(
                requireString(map, "id"),
                requireString(map, "gameName"),
                preset,
                parseEnum(Engine.class, requireString(map, "engine"), "engine"),
                parseEnum(GraphicsPath.class, requireString(map, "graphicsPath"), "graphicsPath"),
                Math.toIntExact(requireLong(map, "directX")),
                Math.toIntExact(requireLong(map, "width")),
                Math.toIntExact(requireLong(map, "height")),
                Math.toIntExact(optionalLong(map, "fpsCap", 0)),
                optionalLong(map, "ramLimitMb", 0),
                optionalString(map, "notes"));
    }

    private static void rejectForbiddenKeys(Object value, String where) {
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                String key = String.valueOf(e.getKey());
                String normalized = key.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
                if (FORBIDDEN_KEYS.contains(normalized))
                    throw new IllegalArgumentException(
                            "Forbidden executable field in compat profile: \"" + key + "\" at " + where
                            + ". Profiles are declarative data only; scripts/commands/DLLs are not allowed.");
                rejectForbiddenKeys(e.getValue(), where + "." + key);
            }
        } else if (value instanceof List<?> list) {
            for (int i = 0; i < list.size(); i++) rejectForbiddenKeys(list.get(i), where + "[" + i + "]");
        }
    }

    private static String requireString(Map<String, Object> map, String key) {
        Object v = map.get(key);
        if (!(v instanceof String s)) throw new IllegalArgumentException("Field \"" + key + "\" must be a string");
        return s;
    }

    private static String optionalString(Map<String, Object> map, String key) {
        Object v = map.get(key);
        if (v == null) return null;
        if (!(v instanceof String s)) throw new IllegalArgumentException("Field \"" + key + "\" must be a string");
        return s;
    }

    private static long requireLong(Map<String, Object> map, String key) {
        Object v = map.get(key);
        if (!(v instanceof Long n)) throw new IllegalArgumentException("Field \"" + key + "\" must be an integer");
        return n;
    }

    private static long optionalLong(Map<String, Object> map, String key, long fallback) {
        Object v = map.get(key);
        if (v == null) return fallback;
        if (!(v instanceof Long n)) throw new IllegalArgumentException("Field \"" + key + "\" must be an integer");
        return n;
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String value, String field) {
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid value for \"" + field + "\": \"" + value + "\"", e);
        }
    }

    @Override public boolean equals(Object o) {
        if (!(o instanceof CompatProfile other)) return false;
        return id.equals(other.id) && gameName.equals(other.gameName) && preset == other.preset
                && engine == other.engine && graphicsPath == other.graphicsPath
                && directX == other.directX && width == other.width && height == other.height
                && fpsCap == other.fpsCap && ramLimitMb == other.ramLimitMb && notes.equals(other.notes);
    }

    @Override public int hashCode() {
        return Objects.hash(id, gameName, preset, engine, graphicsPath, directX,
                width, height, fpsCap, ramLimitMb, notes);
    }

    @Override public String toString() {
        return id + " (" + gameName + ") " + engine + "/" + graphicsPath
                + " DX" + directX + " " + width + "x" + height + " fpsCap=" + fpsCap;
    }
}
