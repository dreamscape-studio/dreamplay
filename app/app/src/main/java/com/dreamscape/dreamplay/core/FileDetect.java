package com.dreamscape.dreamplay.core;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Filename-based detection of engine / anti-cheat / Java / HTML5 shape
 * before launch. Rules are original DreamPlay rules written from public
 * product behaviour; no competitor rule file is copied (the SteamDB
 * filedetect origin is MIT, but we ship our own small rule set so every
 * rule is auditable here). Detection only warns and presets — it never
 * bypasses anti-cheat or protection.
 */
public final class FileDetect {
    private FileDetect() {}

    public enum Signal {
        JAVA, UNITY, UNREAL, GODOT, RPG_MAKER, HTML5, ELECTRON,
        ANTI_CHEAT, STEAM_API, DIRECT_DRAW_ERA
    }

    public record Result(Set<Signal> signals, List<String> evidence) {
        public Result {
            signals = signals.isEmpty() ? Set.of() : EnumSet.copyOf(signals);
            evidence = List.copyOf(evidence);
        }
        public boolean has(Signal s) { return signals.contains(s); }
        /** Optimize/autotune must refuse when anti-cheat is present. */
        public boolean optimizeAllowed() { return !has(Signal.ANTI_CHEAT); }
        public Preset suggestedPreset() {
            if (has(Signal.JAVA)) return Preset.OLD_JAVA_32;
            if (has(Signal.DIRECT_DRAW_ERA)) return Preset.DIRECT_DRAW;
            return Preset.DX9;
        }
    }

    public static Result detect(List<String> relativePaths) {
        Objects.requireNonNull(relativePaths, "relativePaths");
        EnumSet<Signal> signals = EnumSet.noneOf(Signal.class);
        java.util.List<String> evidence = new java.util.ArrayList<>();
        for (String raw : relativePaths) {
            if (raw == null || raw.isBlank()) continue;
            String p = raw.replace('\\', '/').toLowerCase(Locale.ROOT);
            String name = p.substring(p.lastIndexOf('/') + 1);
            if (name.endsWith(".jar") || name.equals("java.exe")
                    || name.equals("javaw.exe") || p.contains("/jre/")
                    || p.contains("/jvm/") || name.endsWith(".class"))
                add(signals, evidence, Signal.JAVA, raw);
            if (name.equals("unityplayer.dll") || p.endsWith("_data/globalgamemanagers")
                    || name.equals("gameassembly.dll"))
                add(signals, evidence, Signal.UNITY, raw);
            if (name.startsWith("ue4-") || name.startsWith("ue5-")
                    || p.contains("/engine/binaries/") || name.endsWith("-shipping.exe"))
                add(signals, evidence, Signal.UNREAL, raw);
            if (name.endsWith(".pck") || name.contains("godot"))
                add(signals, evidence, Signal.GODOT, raw);
            if (name.equals("rpg_rt.exe") || p.contains("/www/js/")
                    || name.equals("game.rgss3a"))
                add(signals, evidence, Signal.RPG_MAKER, raw);
            if (name.equals("index.html") || name.endsWith(".html"))
                add(signals, evidence, Signal.HTML5, raw);
            if (name.endsWith(".asar") || name.equals("electron.exe")
                    || p.contains("/resources/app/"))
                add(signals, evidence, Signal.ELECTRON, raw);
            if (name.contains("easyanticheat") || name.contains("battleye")
                    || name.equals("beservice.exe") || name.contains("vanguard")
                    || name.contains("eaanticheat") || name.contains("xigncode")
                    || name.contains("nprotect") || name.contains("gameguard"))
                add(signals, evidence, Signal.ANTI_CHEAT, raw);
            if (name.startsWith("steam_api"))
                add(signals, evidence, Signal.STEAM_API, raw);
            if (name.equals("ddraw.dll") || name.equals("d3drm.dll"))
                add(signals, evidence, Signal.DIRECT_DRAW_ERA, raw);
        }
        return new Result(signals, evidence);
    }

    private static void add(EnumSet<Signal> s, List<String> ev, Signal sig, String path) {
        if (s.add(sig)) ev.add(sig + " <- " + path);
    }
}
