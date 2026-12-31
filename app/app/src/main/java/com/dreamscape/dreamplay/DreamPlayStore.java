package com.dreamscape.dreamplay;

import android.content.Context;
import android.content.SharedPreferences;

import com.dreamscape.dreamplay.core.ComponentUpdates;
import com.dreamscape.dreamplay.core.GpuVendor;
import com.dreamscape.dreamplay.core.InputProfile;
import com.dreamscape.dreamplay.core.JsonMini;
import com.dreamscape.dreamplay.core.Library;
import com.dreamscape.dreamplay.core.Mods;
import com.dreamscape.dreamplay.core.StreamingConfig;
import com.dreamscape.dreamplay.core.WasmPluginPolicy;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * On-device persistence for the DreamPlay layer: library, input profile,
 * component state, mods, plugin grants and streaming host, stored as JSON
 * (core {@link JsonMini}) in app-private storage. No account, no network.
 * Corrupt state is surfaced to the caller as an exception message, never
 * silently reset.
 */
public final class DreamPlayStore {
    private final Context context;
    private final SharedPreferences prefs;

    public DreamPlayStore(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = context.getSharedPreferences("dreamplay", Context.MODE_PRIVATE);
    }

    public SharedPreferences prefs() { return prefs; }
    public File filesDir() { return context.getFilesDir(); }

    // ---- Library ----

    public Library loadLibrary() {
        Library library = new Library();
        String json = prefs.getString("library_json", "");
        if (json == null || json.isBlank()) return library;
        Object parsed = JsonMini.parse(json);
        if (!(parsed instanceof List<?> list)) throw new IllegalStateException("Library data is corrupt");
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> m)) throw new IllegalStateException("Library entry is corrupt");
            library.add(new Library.Entry(
                    str(m, "id"), str(m, "title"),
                    Library.Source.valueOf(str(m, "source")),
                    Library.Platform.valueOf(str(m, "platform")),
                    bool(m, "owned", true),
                    Library.InstallState.valueOf(str(m, "installState")),
                    lng(m, "sizeMb"), lng(m, "lastPlayed"), lng(m, "playtimeMinutes"),
                    strOrNull(m, "storeId"), strOrNull(m, "compatProfileId")));
        }
        return library;
    }

    public void saveLibrary(Library library) {
        List<Object> out = new ArrayList<>();
        for (Library.Entry e : library.entries()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", e.id());
            m.put("title", e.title());
            m.put("source", e.source().name());
            m.put("platform", e.platform().name());
            m.put("owned", e.owned());
            m.put("installState", e.installState().name());
            m.put("sizeMb", e.sizeMb());
            m.put("lastPlayed", e.lastPlayedEpochMilli());
            m.put("playtimeMinutes", e.playtimeMinutes());
            if (e.storeId() != null) m.put("storeId", e.storeId());
            if (e.compatProfileId() != null) m.put("compatProfileId", e.compatProfileId());
            out.add(m);
        }
        prefs.edit().putString("library_json", JsonMini.stringify(out)).apply();
    }

    public String libraryJson() {
        return prefs.getString("library_json", "[]");
    }

    public void replaceLibraryJson(String json) {
        // Validate by loading before committing the replacement.
        String old = prefs.getString("library_json", "");
        prefs.edit().putString("library_json", json).commit();
        try {
            loadLibrary();
        } catch (RuntimeException e) {
            prefs.edit().putString("library_json", old).commit();
            throw e;
        }
    }

    // ---- Input profile ----

    public InputProfile loadInputProfile() {
        String json = prefs.getString("input_profile_json", "");
        if (json == null || json.isBlank())
            return InputProfile.defaults("default", "Default controls");
        Map<String, Object> m = JsonMini.parseObject(json);
        InputProfile base = InputProfile.defaults(str(m, "id"), str(m, "name"));
        Map<InputProfile.GamepadButton, InputProfile.GameAction> gp =
                new EnumMap<>(InputProfile.GamepadButton.class);
        if (m.get("gamepad") instanceof Map<?, ?> gm)
            gm.forEach((k, v) -> gp.put(
                    InputProfile.GamepadButton.valueOf(String.valueOf(k)),
                    InputProfile.GameAction.valueOf(String.valueOf(v))));
        Map<String, InputProfile.GameAction> kb = new LinkedHashMap<>();
        if (m.get("keyboard") instanceof Map<?, ?> km)
            km.forEach((k, v) -> kb.put(String.valueOf(k),
                    InputProfile.GameAction.valueOf(String.valueOf(v))));
        InputProfile.Accessibility acc = InputProfile.Accessibility.defaults();
        if (m.get("accessibility") instanceof Map<?, ?> am) {
            acc = new InputProfile.Accessibility(
                    dbl(am, "touchScale", 1.0), dbl(am, "touchOpacity", 0.85),
                    bool(am, "highContrast", false), bool(am, "reduceMotion", false),
                    InputProfile.OneHanded.valueOf(strOr(am, "oneHanded", "OFF")),
                    bool(am, "stickyButtons", false),
                    dbl(am, "vibrationIntensity", 0.5), dbl(am, "stickDeadzone", 0.12),
                    dbl(am, "stickSensitivity", 1.0), bool(am, "largeText", false));
        }
        return new InputProfile(base.id(), base.name(), base.touchControls(),
                gp.isEmpty() ? base.gamepad() : gp,
                kb.isEmpty() ? base.keyboard() : kb, acc);
    }

    public void saveInputProfile(InputProfile p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.id());
        m.put("name", p.name());
        Map<String, Object> gp = new LinkedHashMap<>();
        p.gamepad().forEach((k, v) -> gp.put(k.name(), v.name()));
        m.put("gamepad", gp);
        Map<String, Object> kb = new LinkedHashMap<>();
        p.keyboard().forEach((k, v) -> kb.put(k, v.name()));
        m.put("keyboard", kb);
        InputProfile.Accessibility a = p.accessibility();
        Map<String, Object> am = new LinkedHashMap<>();
        am.put("touchScale", a.touchScale());
        am.put("touchOpacity", a.touchOpacity());
        am.put("highContrast", a.highContrast());
        am.put("reduceMotion", a.reduceMotion());
        am.put("oneHanded", a.oneHanded().name());
        am.put("stickyButtons", a.stickyButtons());
        am.put("vibrationIntensity", a.vibrationIntensity());
        am.put("stickDeadzone", a.stickDeadzone());
        am.put("stickSensitivity", a.stickSensitivity());
        am.put("largeText", a.largeText());
        m.put("accessibility", am);
        prefs.edit().putString("input_profile_json", JsonMini.stringify(m)).apply();
    }

    // ---- Component updates state ----

    public ComponentUpdates.InstalledState loadComponents() {
        ComponentUpdates.InstalledState state = new ComponentUpdates.InstalledState();
        String json = prefs.getString("components_json", "");
        if (json == null || json.isBlank()) return state;
        Map<String, Object> m = JsonMini.parseObject(json);
        if (m.get("current") instanceof Map<?, ?> cm)
            cm.forEach((k, v) -> {
                if (v instanceof Map<?, ?> vm) state.installInitial(componentVersion(vm));
            });
        // Previous kept versions live in side records (see previousVersion):
        // InstalledState deliberately has no public "set previous" back door.
        if (m.get("previous") instanceof Map<?, ?> pm)
            pm.forEach((k, v) -> {
                if (v instanceof Map<?, ?> vm) recordPrevious(componentVersion(vm));
            });
        return state;
    }

    /** Previous kept version recorded for rollback display, or null. */
    public ComponentUpdates.ComponentVersion previousVersion(
            ComponentUpdates.InstalledState state, ComponentUpdates.Component c) {
        ComponentUpdates.ComponentVersion inState = state.previous(c);
        if (inState != null) return inState;
        String json = prefs.getString("component_previous_" + c.name(), "");
        if (json == null || json.isBlank()) return null;
        return componentVersion(JsonMini.parseObject(json));
    }

    public void saveComponents(ComponentUpdates.InstalledState state) {
        Map<String, Object> m = new LinkedHashMap<>();
        Map<String, Object> current = new LinkedHashMap<>();
        state.currentAll().forEach((k, v) -> current.put(k.name(), componentMap(v)));
        m.put("current", current);
        Map<String, Object> previous = new LinkedHashMap<>();
        for (ComponentUpdates.Component c : ComponentUpdates.Component.values()) {
            ComponentUpdates.ComponentVersion prev = previousVersion(state, c);
            if (prev != null) previous.put(c.name(), componentMap(prev));
        }
        m.put("previous", previous);
        prefs.edit().putString("components_json", JsonMini.stringify(m)).apply();
    }

    public void recordPrevious(ComponentUpdates.ComponentVersion v) {
        prefs.edit().putString("component_previous_" + v.component().name(),
                JsonMini.stringify(componentMap(v))).apply();
    }

    private static Map<String, Object> componentMap(ComponentUpdates.ComponentVersion v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("component", v.component().name());
        m.put("version", v.version());
        List<Object> vendors = new ArrayList<>();
        v.vendors().forEach(x -> vendors.add(x.name()));
        m.put("vendors", vendors);
        m.put("minVulkanMajor", (long) v.minVulkanMajor());
        m.put("minVulkanMinor", (long) v.minVulkanMinor());
        m.put("manifestDigest", v.manifestDigest());
        m.put("sizeBytes", v.sizeBytes());
        return m;
    }

    private static ComponentUpdates.ComponentVersion componentVersion(Map<?, ?> m) {
        Set<GpuVendor> vendors = EnumSet.noneOf(GpuVendor.class);
        if (m.get("vendors") instanceof List<?> list)
            list.forEach(x -> vendors.add(GpuVendor.valueOf(String.valueOf(x))));
        return new ComponentUpdates.ComponentVersion(
                ComponentUpdates.Component.valueOf(str(m, "component")),
                str(m, "version"), vendors,
                (int) lng(m, "minVulkanMajor"), (int) lng(m, "minVulkanMinor"),
                str(m, "manifestDigest"), lng(m, "sizeBytes"));
    }

    // ---- Mods ----

    public List<Mods.ModManifest> loadMods() {
        List<Mods.ModManifest> out = new ArrayList<>();
        String json = prefs.getString("mods_json", "");
        if (json == null || json.isBlank()) return out;
        Object parsed = JsonMini.parse(json);
        if (!(parsed instanceof List<?> list)) throw new IllegalStateException("Mods data is corrupt");
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> m)) continue;
            List<Mods.ModFile> files = new ArrayList<>();
            if (m.get("files") instanceof List<?> fl)
                for (Object fo : fl)
                    if (fo instanceof Map<?, ?> fm)
                        files.add(new Mods.ModFile(str(fm, "relativePath"),
                                lng(fm, "sizeBytes"), str(fm, "sha256")));
            out.add(new Mods.ModManifest(str(m, "id"), str(m, "name"), str(m, "version"),
                    str(m, "targetGameId"), files, (int) lng(m, "loadOrder"),
                    stringList(m.get("dependencies")), stringList(m.get("conflictsWith"))));
        }
        return out;
    }

    public void saveMods(List<Mods.ModManifest> mods) {
        List<Object> out = new ArrayList<>();
        for (Mods.ModManifest mod : mods) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", mod.id());
            m.put("name", mod.name());
            m.put("version", mod.version());
            m.put("targetGameId", mod.targetGameId());
            m.put("loadOrder", (long) mod.loadOrder());
            m.put("dependencies", new ArrayList<>(mod.dependencies()));
            m.put("conflictsWith", new ArrayList<>(mod.conflictsWith()));
            List<Object> files = new ArrayList<>();
            for (Mods.ModFile f : mod.files()) {
                Map<String, Object> fm = new LinkedHashMap<>();
                fm.put("relativePath", f.relativePath());
                fm.put("sizeBytes", f.sizeBytes());
                fm.put("sha256", f.sha256());
                files.add(fm);
            }
            m.put("files", files);
            out.add(m);
        }
        prefs.edit().putString("mods_json", JsonMini.stringify(out)).apply();
    }

    // ---- WASM plugin grants ----

    public Set<WasmPluginPolicy.Capability> pluginGrants(String pluginId) {
        Set<WasmPluginPolicy.Capability> out =
                EnumSet.noneOf(WasmPluginPolicy.Capability.class);
        String csv = prefs.getString("plugin_grants_" + pluginId, "");
        if (csv != null && !csv.isBlank())
            for (String s : csv.split(",")) out.add(WasmPluginPolicy.Capability.valueOf(s));
        return out;
    }

    public void savePluginGrants(String pluginId, Set<WasmPluginPolicy.Capability> grants) {
        List<String> names = new ArrayList<>();
        grants.forEach(g -> names.add(g.name()));
        prefs.edit().putString("plugin_grants_" + pluginId, String.join(",", names)).apply();
    }

    // ---- Streaming host ----

    public StreamingConfig loadStreaming() {
        String json = prefs.getString("streaming_json", "");
        if (json == null || json.isBlank()) return null;
        Map<String, Object> m = JsonMini.parseObject(json);
        return new StreamingConfig(str(m, "hostName"),
                StreamingConfig.HostKind.valueOf(str(m, "hostKind")),
                str(m, "address"), (int) lng(m, "port"), true,
                StreamingConfig.PairingState.valueOf(strOr(m, "pairingState", "UNPAIRED")),
                (int) lng(m, "width"), (int) lng(m, "height"), (int) lng(m, "fps"),
                (int) lng(m, "bitrateMbps"),
                StreamingConfig.Codec.valueOf(strOr(m, "codec", "H264")),
                bool(m, "hdr", false), bool(m, "audio", true));
    }

    public void saveStreaming(StreamingConfig c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("hostName", c.hostName());
        m.put("hostKind", c.hostKind().name());
        m.put("address", c.address());
        m.put("port", (long) c.port());
        m.put("pairingState", c.pairingState().name());
        m.put("width", (long) c.width());
        m.put("height", (long) c.height());
        m.put("fps", (long) c.fps());
        m.put("bitrateMbps", (long) c.bitrateMbps());
        m.put("codec", c.codec().name());
        m.put("hdr", c.hdr());
        m.put("audio", c.audio());
        prefs.edit().putString("streaming_json", JsonMini.stringify(m)).apply();
    }

    // ---- Files ----

    public File profileDir(String gameId) {
        File dir = new File(filesDir(), "profiles/" + gameId);
        dir.mkdirs();
        return dir;
    }

    public static long directorySize(File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        long total = 0;
        File[] children = f.listFiles();
        if (children != null) for (File c : children) total += directorySize(c);
        return total;
    }

    public static String readText(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    // ---- JSON helpers ----

    static String str(Map<?, ?> m, String key) {
        Object v = m.get(key);
        if (!(v instanceof String s)) throw new IllegalStateException("Missing field " + key);
        return s;
    }

    static String strOr(Map<?, ?> m, String key, String fallback) {
        Object v = m.get(key);
        return v instanceof String s ? s : fallback;
    }

    static String strOrNull(Map<?, ?> m, String key) {
        Object v = m.get(key);
        return v instanceof String s ? s : null;
    }

    static long lng(Map<?, ?> m, String key) {
        Object v = m.get(key);
        if (v instanceof Number n) return n.longValue();
        return 0;
    }

    static double dbl(Map<?, ?> m, String key, double fallback) {
        Object v = m.get(key);
        if (v instanceof Number n) return n.doubleValue();
        return fallback;
    }

    static boolean bool(Map<?, ?> m, String key, boolean fallback) {
        Object v = m.get(key);
        return v instanceof Boolean b ? b : fallback;
    }

    static List<String> stringList(Object v) {
        List<String> out = new ArrayList<>();
        if (v instanceof List<?> list) list.forEach(x -> out.add(String.valueOf(x)));
        return out;
    }
}
