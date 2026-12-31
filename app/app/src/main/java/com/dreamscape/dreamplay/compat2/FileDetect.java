package com.dreamscape.dreamplay.compat2;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * File-type / graphics-API detection from bytes, never from the extension.
 * A renamed file must not change its verdict (planted tests pin this).
 *
 * <p>Read-only and bounded: at most {@link #MAX_SCAN_BYTES} are scanned for
 * marker strings; ZIP entry names are listed without decompressing anything.
 * Detection is a hint for preset choice, not proof a game will run.
 * <b>Device status: NOT RUN</b> — no real game file has been through this yet.
 */
public final class FileDetect {
    private FileDetect() {}

    public static final int MAX_SCAN_BYTES = 4 * 1024 * 1024;
    private static final int MAX_ZIP_ENTRIES = 512;

    public enum Kind { PE32, PE64, ELF32, ELF64, JAR, ZIP_OTHER, SCRIPT, MACHO, TRUNCATED, UNKNOWN }
    public enum GraphicsHint { DIRECT_DRAW, DX8, DX9, DX11, DX12, OPENGL, JAVA_JNI }
    public enum Marker { ANTI_CHEAT, DRM, KERNEL_DRIVER, NATIVE_64, NATIVE_32, PATH_TRAVERSAL_ENTRY }

    public record Detection(Kind kind, int bitness, Set<GraphicsHint> graphics,
                            Set<Marker> markers, EnginePreset suggestedPreset,
                            List<String> warnings) {
        public Detection {
            graphics = graphics.isEmpty() ? Set.of() : EnumSet.copyOf(graphics);
            markers = markers.isEmpty() ? Set.of() : EnumSet.copyOf(markers);
            warnings = List.copyOf(warnings);
        }
        public boolean has(Marker m) { return markers.contains(m); }
    }

    /** @param data file head (or whole file); only the first MAX_SCAN_BYTES are scanned. */
    public static Detection detect(byte[] data, String fileName) {
        if (data == null || data.length == 0)
            return new Detection(Kind.TRUNCATED, 0, Set.of(), Set.of(), null,
                    List.of("Empty file: nothing to detect."));
        String name = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        List<String> warnings = new ArrayList<>();
        Set<GraphicsHint> gfx = EnumSet.noneOf(GraphicsHint.class);
        Set<Marker> markers = EnumSet.noneOf(Marker.class);
        scanStrings(data, gfx, markers);

        Kind kind; int bitness = 0;
        if (startsWith(data, '#', '!') || startsWithText(data, "@echo") || startsWithText(data, "rem ")) {
            kind = Kind.SCRIPT;
        } else if (startsWith(data, 0x7F, 'E', 'L', 'F')) {
            if (data.length < 20) return truncated("ELF header cut off.");
            int cls = data[4] & 0xFF;
            if (cls == 1) { kind = Kind.ELF32; bitness = 32; }
            else if (cls == 2) { kind = Kind.ELF64; bitness = 64; }
            else return truncated("ELF class byte invalid: " + cls);
        } else if (startsWith(data, 'M', 'Z')) {
            int[] pe = parsePe(data, warnings);
            if (pe == null) return new Detection(Kind.TRUNCATED, 0, gfx, markers, null, warnings);
            bitness = pe[0];
            kind = bitness == 32 ? Kind.PE32 : Kind.PE64;
        } else if (startsWith(data, 'P', 'K', 3, 4)) {
            kind = scanZip(data, gfx, markers, warnings);
            bitness = markers.contains(Marker.NATIVE_64) && !markers.contains(Marker.NATIVE_32) ? 64
                    : markers.contains(Marker.NATIVE_32) ? 32 : 0;
        } else if (isMachO(data)) {
            kind = Kind.MACHO;
        } else if (data.length < 4) {
            return truncated("File too small to identify (" + data.length + " bytes).");
        } else {
            kind = Kind.UNKNOWN;
        }

        if (extensionLies(kind, name))
            warnings.add("Extension does not match content (" + kind + "); trusting content, not the name.");
        return new Detection(kind, bitness, gfx, markers, suggest(kind, gfx), warnings);
    }

    private static Detection truncated(String why) {
        return new Detection(Kind.TRUNCATED, 0, Set.of(), Set.of(), null, List.of(why));
    }

    /** Returns {bitness} or null (warning added) for a malformed/truncated PE. */
    private static int[] parsePe(byte[] d, List<String> warnings) {
        if (d.length < 0x40) { warnings.add("MZ file too small for a PE header."); return null; }
        long peOff = u32le(d, 0x3C);
        if (peOff < 0 || peOff + 24 > d.length) {
            warnings.add("PE header offset out of range (truncated or fake MZ)."); return null;
        }
        int o = (int) peOff;
        if (!(d[o] == 'P' && d[o + 1] == 'E' && d[o + 2] == 0 && d[o + 3] == 0)) {
            warnings.add("MZ without PE signature (DOS executable or fake)."); return null;
        }
        int machine = u16le(d, o + 4);
        int optMagic = (o + 24 + 2 <= d.length) ? u16le(d, o + 24) : 0;
        if (machine == 0x8664 || optMagic == 0x20B) return new int[]{64};
        if (machine == 0x14C || optMagic == 0x10B) return new int[]{32};
        if (machine == 0xAA64) { warnings.add("ARM64 Windows binary: no x86 translation needed/possible here."); return new int[]{64}; }
        warnings.add("Unknown PE machine type 0x" + Integer.toHexString(machine) + ".");
        return null;
    }

    /** Lists local-header entry names only; decompresses nothing. */
    private static Kind scanZip(byte[] d, Set<GraphicsHint> gfx, Set<Marker> markers, List<String> warnings) {
        // Scan for every local-header signature instead of chaining by
        // compressed size: streaming writers (incl. Java's ZipOutputStream)
        // leave compSize=0 + a data descriptor, so chaining stops at entry 1
        // and a jar whose .class entries come later reads as plain ZIP.
        // Heuristic: a PK signature inside compressed data could false-positive
        // an entry name; bounded by MAX_ZIP_ENTRIES and name sanity below.
        boolean jar = false; int entries = 0; int i = 0;
        while (i + 30 <= d.length && entries < MAX_ZIP_ENTRIES) {
            if (!(d[i] == 'P' && d[i + 1] == 'K' && d[i + 2] == 3 && d[i + 3] == 4)) { i++; continue; }
            int nameLen = u16le(d, i + 26), extraLen = u16le(d, i + 28);
            if (nameLen == 0 || nameLen > 1024) { i += 4; continue; }
            int nameStart = i + 30;
            if (nameStart + nameLen > d.length) { warnings.add("ZIP entry name runs past end of file."); break; }
            String entry = new String(d, nameStart, nameLen, StandardCharsets.UTF_8)
                    .toLowerCase(Locale.ROOT);
            entries++;
            if (entry.contains("../") || entry.startsWith("/") || entry.contains("..\\"))
                markers.add(Marker.PATH_TRAVERSAL_ENTRY);
            if (entry.endsWith(".class") || entry.equals("meta-inf/manifest.mf")) jar = true;
            if (entry.endsWith(".dll") || entry.endsWith(".so")) {
                gfx.add(GraphicsHint.JAVA_JNI);
                if (entry.contains("64") || entry.contains("amd64") || entry.contains("x86_64"))
                    markers.add(Marker.NATIVE_64);
                else markers.add(Marker.NATIVE_32);
            }
            i = nameStart + nameLen + extraLen; // continue scanning after this header
        }
        if (entries == 0) warnings.add("ZIP signature but no readable entries.");
        return jar ? Kind.JAR : Kind.ZIP_OTHER;
    }

    private static void scanStrings(byte[] d, Set<GraphicsHint> gfx, Set<Marker> markers) {
        int n = Math.min(d.length, MAX_SCAN_BYTES);
        String s = new String(d, 0, n, StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
        if (s.contains("ddraw.dll")) gfx.add(GraphicsHint.DIRECT_DRAW);
        if (s.contains("d3d8.dll")) gfx.add(GraphicsHint.DX8);
        if (s.contains("d3d9.dll")) gfx.add(GraphicsHint.DX9);
        if (s.contains("d3d11.dll") || s.contains("dxgi.dll")) gfx.add(GraphicsHint.DX11);
        if (s.contains("d3d12.dll")) gfx.add(GraphicsHint.DX12);
        if (s.contains("opengl32.dll") || s.contains("libgl.so") || s.contains("libopengl"))
            gfx.add(GraphicsHint.OPENGL);
        if (s.contains("jvm.dll") || s.contains("javaw") || s.contains("jni_"))
            gfx.add(GraphicsHint.JAVA_JNI);
        if (s.contains("easyanticheat") || s.contains("battleye") || s.contains("vanguard")
                || s.contains("nprotect") || s.contains("xigncode"))
            markers.add(Marker.ANTI_CHEAT);
        if (s.contains("denuvo") || s.contains("securom") || s.contains("starforce"))
            markers.add(Marker.DRM);
        if (s.contains(".sys") && (s.contains("ntoskrnl") || s.contains("kernel")))
            markers.add(Marker.KERNEL_DRIVER);
    }

    private static EnginePreset suggest(Kind kind, Set<GraphicsHint> gfx) {
        if (gfx.contains(GraphicsHint.DX12)) return null; // no preset: LaunchGuard blocks honestly
        return switch (kind) {
            case JAR -> EnginePreset.JAVA32;
            case ELF32, ELF64 -> EnginePreset.LINUX;
            case PE32, PE64 -> {
                if (gfx.contains(GraphicsHint.JAVA_JNI)) yield EnginePreset.JAVA32;
                if (gfx.contains(GraphicsHint.DX11)) yield EnginePreset.DX11;
                if (gfx.contains(GraphicsHint.DX9)) yield EnginePreset.DX9;
                if (gfx.contains(GraphicsHint.OPENGL)) yield EnginePreset.OPENGL;
                if (gfx.contains(GraphicsHint.DIRECT_DRAW) || gfx.contains(GraphicsHint.DX8))
                    yield EnginePreset.DIRECT_DRAW;
                yield EnginePreset.DX9; // unknown-API Windows game: safest modern default
            }
            default -> null;
        };
    }

    private static boolean extensionLies(Kind kind, String name) {
        return switch (kind) {
            case ELF32, ELF64, MACHO, SCRIPT -> name.endsWith(".exe") || name.endsWith(".dll");
            case PE32, PE64 -> name.endsWith(".jar") || name.endsWith(".sh") || !name.contains(".");
            case JAR -> name.endsWith(".exe");
            default -> false;
        };
    }

    private static boolean isMachO(byte[] d) {
        if (d.length < 4) return false;
        int m = (d[0] & 0xFF) << 24 | (d[1] & 0xFF) << 16 | (d[2] & 0xFF) << 8 | (d[3] & 0xFF);
        return m == 0xFEEDFACE || m == 0xCEFAEDFE || m == 0xFEEDFACF || m == 0xCFFAEDFE || m == 0xCAFEBABE;
    }

    private static boolean startsWith(byte[] d, int... bytes) {
        if (d.length < bytes.length) return false;
        for (int i = 0; i < bytes.length; i++) if ((d[i] & 0xFF) != bytes[i]) return false;
        return true;
    }
    private static boolean startsWithText(byte[] d, String t) {
        if (d.length < t.length()) return false;
        return new String(d, 0, t.length(), StandardCharsets.ISO_8859_1)
                .equalsIgnoreCase(t);
    }
    private static int u16le(byte[] d, int o) { return (d[o] & 0xFF) | (d[o + 1] & 0xFF) << 8; }
    private static long u32le(byte[] d, int o) {
        return (d[o] & 0xFFL) | (d[o + 1] & 0xFFL) << 8 | (d[o + 2] & 0xFFL) << 16 | (d[o + 3] & 0xFFL) << 24;
    }
}
