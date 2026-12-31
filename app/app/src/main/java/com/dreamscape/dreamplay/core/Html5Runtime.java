package com.dreamscape.dreamplay.core;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * HTML5 / NW.js / Electron-shaped game policy (GameNative HTML5 runtime
 * idea, original code). Local files only, WebView sandbox flags fixed by
 * policy, and telemetry/fingerprinting/remote origins are refused by
 * construction — there is no switch to turn them on.
 */
public final class Html5Runtime {
    private Html5Runtime() {}

    public enum Kind { HTML5, NWJS, ELECTRON_ASAR, NOT_HTML5 }

    public record Plan(Kind kind, boolean javaScriptEnabled, boolean fileAccess,
                       boolean remoteOriginsAllowed, boolean telemetryAllowed,
                       boolean fingerprintingAllowed, String saveProfileId) {}

    public static Kind classify(List<String> relativePaths) {
        Objects.requireNonNull(relativePaths, "relativePaths");
        boolean html = false, nw = false, asar = false;
        for (String raw : relativePaths) {
            if (raw == null) continue;
            String p = raw.replace('\\', '/').toLowerCase(Locale.ROOT);
            String name = p.substring(p.lastIndexOf('/') + 1);
            if (name.endsWith(".asar")) asar = true;
            if (name.equals("package.json") || name.equals("nw.exe")
                    || name.equals("nw.dll")) nw = true;
            if (name.equals("index.html")) html = true;
        }
        if (asar) return Kind.ELECTRON_ASAR;
        if (nw && html) return Kind.NWJS;
        if (html) return Kind.HTML5;
        return Kind.NOT_HTML5;
    }

    /** Sandbox plan for a local game; remote entry points are refused. */
    public static Plan plan(String gameId, String entryPath, Kind kind) {
        if (gameId == null || !gameId.matches("[a-z0-9][a-z0-9._-]{0,63}"))
            throw new IllegalArgumentException("gameId must be a safe slug");
        Objects.requireNonNull(kind, "kind");
        if (kind == Kind.NOT_HTML5)
            throw new IllegalArgumentException("Not an HTML5-shaped game");
        if (entryPath == null || entryPath.isBlank())
            throw new IllegalArgumentException("entryPath required");
        String e = entryPath.trim().toLowerCase(Locale.ROOT);
        if (e.startsWith("http://") || e.startsWith("https://") || e.startsWith("//"))
            throw new IllegalArgumentException(
                    "Remote HTML5 entry points are refused; import local files you own.");
        if (e.contains(".."))
            throw new IllegalArgumentException("Entry path must stay inside the game folder");
        return new Plan(kind, true, true, false, false, false,
                "html5-" + gameId);
    }
}
