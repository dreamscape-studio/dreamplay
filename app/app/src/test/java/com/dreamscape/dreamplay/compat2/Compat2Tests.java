package com.dreamscape.dreamplay.compat2;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Plain-main tests (no JUnit). Includes PLANTED cases that must be caught:
 * renamed ELF/script, fake MZ, DX12, anti-cheat/DRM markers, 64-bit natives
 * in a Java32 jar, path-traversal zip entry, preset mismatch, no-Vulkan DX11.
 * Synthetic bytes only — no real game, no device. Device status: NOT RUN.
 */
public final class Compat2Tests {
    private static int passed = 0, failed = 0;

    private static void check(String name, boolean ok) {
        if (ok) { passed++; System.out.println("PASS " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }
    private static void eq(String name, Object exp, Object act) {
        if (exp == null ? act != null : !exp.equals(act))
            System.out.println("     expected=" + exp + " actual=" + act);
        check(name, exp == null ? act == null : exp.equals(act));
    }

    public static void main(String[] args) throws Exception {
        presetTests(); detectTests(); guardTests(); plantedTests();
        System.out.println("----");
        System.out.println("RESULT: " + passed + " passed, " + failed + " failed");
        System.out.println("DEVICE: NOT RUN (no real device, no real game; synthetic bytes only)");
        if (failed > 0) System.exit(1);
    }

    private static void presetTests() {
        eq("6 presets", 6, EnginePreset.values().length);
        for (String id : new String[]{"dx9", "dx11", "opengl", "directdraw", "java32", "linux"})
            check("preset exists: " + id, EnginePreset.byId(id) != null);
        eq("DX9 uses Sarek", EnginePreset.Graphics.DXVK_SAREK, EnginePreset.DX9.graphics());
        eq("OpenGL uses GL4ES", EnginePreset.Graphics.GL4ES, EnginePreset.OPENGL.graphics());
        eq("DirectDraw needs no Vulkan", false, EnginePreset.DIRECT_DRAW.needsVulkan());
        eq("Java32 is 32-bit only", EnginePreset.Bitness.ONLY_32, EnginePreset.JAVA32.bitness());
        eq("Linux uses FEX", EnginePreset.Engine.FEX, EnginePreset.LINUX.engine());
        check("fallback chain terminates", chainEnds(EnginePreset.DX11));
        check("weak-device caps: all presets <=720p/30fps",
                java.util.Arrays.stream(EnginePreset.values())
                        .allMatch(p -> p.height() <= 768 && p.fpsCap() <= 30));
        boolean threw = false;
        try { EnginePreset.byId("dx12"); } catch (IllegalArgumentException e) { threw = true; }
        check("no DX12 preset exists (byId rejects)", threw);
    }
    private static boolean chainEnds(EnginePreset p) {
        for (int i = 0; i < 10; i++) { if (p == null) return true; p = p.fallback(); }
        return p == null;
    }

    private static void detectTests() throws Exception {
        var a74 = LaunchGuard.DeviceFacts.oppoA74Reference();
        eq("PE32+d3d9 -> DX9 preset", EnginePreset.DX9,
                FileDetect.detect(pe(32, "d3d9.dll"), "game.exe").suggestedPreset());
        eq("PE64+d3d11 -> DX11 preset", EnginePreset.DX11,
                FileDetect.detect(pe(64, "d3d11.dll dxgi.dll"), "game.exe").suggestedPreset());
        eq("PE32+ddraw -> DirectDraw preset", EnginePreset.DIRECT_DRAW,
                FileDetect.detect(pe(32, "ddraw.dll"), "old.exe").suggestedPreset());
        eq("PE32+opengl32 -> OpenGL preset", EnginePreset.OPENGL,
                FileDetect.detect(pe(32, "opengl32.dll"), "gl.exe").suggestedPreset());
        eq("PE32+jvm -> Java32 preset", EnginePreset.JAVA32,
                FileDetect.detect(pe(32, "jvm.dll jni_"), "launcher.exe").suggestedPreset());
        eq("ELF64 -> Linux preset", EnginePreset.LINUX,
                FileDetect.detect(elf(64, "libGL.so"), "game").suggestedPreset());
        eq("ELF32 kind", FileDetect.Kind.ELF32, FileDetect.detect(elf(32, ""), "game").kind());
        var jar = FileDetect.detect(jar("natives/lwjgl.dll", "Main.class"), "game.jar");
        eq("jar kind", FileDetect.Kind.JAR, jar.kind());
        eq("jar -> Java32 preset", EnginePreset.JAVA32, jar.suggestedPreset());
        eq("jar 32-bit natives", 32, jar.bitness());
        check("ALLOW matching DX9 on A74 facts",
                LaunchGuard.check(FileDetect.detect(pe(32, "d3d9.dll"), "g.exe"),
                        EnginePreset.DX9, a74).verdict() == LaunchGuard.Verdict.ALLOW);
    }

    private static void guardTests() throws Exception {
        var a74 = LaunchGuard.DeviceFacts.oppoA74Reference();
        var dx9 = FileDetect.detect(pe(32, "d3d9.dll"), "g.exe");
        var mismatch = LaunchGuard.check(dx9, EnginePreset.DIRECT_DRAW, a74);
        eq("preset mismatch WARNs", LaunchGuard.Verdict.WARN, mismatch.verdict());
        eq("mismatch suggests detected preset", EnginePreset.DX9, mismatch.suggestedPreset());

        var noVk = new LaunchGuard.DeviceFacts(1, 0, 6144, true, 36, 80, false);
        eq("DX11 without Vulkan 1.1 BLOCKs", LaunchGuard.Verdict.BLOCK,
                LaunchGuard.check(FileDetect.detect(pe(64, "d3d11.dll"), "g.exe"),
                        EnginePreset.DX11, noVk).verdict());
        var dx9NoVk = LaunchGuard.check(dx9, EnginePreset.DX9, noVk);
        eq("DX9 without Vulkan WARNs with fallback", LaunchGuard.Verdict.WARN, dx9NoVk.verdict());
        check("DX9 no-Vulkan fallback present", dx9NoVk.fallbackPreset() != null);

        var hot = new LaunchGuard.DeviceFacts(1, 1, 6144, true, 48, 10, false);
        eq("hot + low battery WARNs", LaunchGuard.Verdict.WARN,
                LaunchGuard.check(dx9, EnginePreset.DX9, hot).verdict());
        var tiny = new LaunchGuard.DeviceFacts(1, 1, 1024, true, 36, 80, false);
        eq("RAM below preset budget BLOCKs", LaunchGuard.Verdict.BLOCK,
                LaunchGuard.check(FileDetect.detect(pe(64, "d3d11.dll"), "g.exe"),
                        EnginePreset.DX11, tiny).verdict());
        var no32 = new LaunchGuard.DeviceFacts(1, 1, 6144, false, 36, 80, false);
        eq("32-bit game, no 32-bit support BLOCKs", LaunchGuard.Verdict.BLOCK,
                LaunchGuard.check(dx9, EnginePreset.DX9, no32).verdict());
    }

    private static void plantedTests() throws Exception {
        var a74 = LaunchGuard.DeviceFacts.oppoA74Reference();
        // Renamed files: content wins over extension.
        var elfExe = FileDetect.detect(elf(64, ""), "game.exe");
        eq("PLANTED ELF named .exe detected as ELF", FileDetect.Kind.ELF64, elfExe.kind());
        check("PLANTED ELF named .exe warns extension lies", !elfExe.warnings().isEmpty());
        var script = FileDetect.detect("#!/bin/sh\nrm -rf /\n".getBytes(StandardCharsets.UTF_8), "game.exe");
        eq("PLANTED script named .exe detected as SCRIPT", FileDetect.Kind.SCRIPT, script.kind());
        eq("PLANTED script BLOCKed", LaunchGuard.Verdict.BLOCK,
                LaunchGuard.check(script, EnginePreset.DX9, a74).verdict());
        var bat = FileDetect.detect("@echo off\r\nstart evil".getBytes(StandardCharsets.UTF_8), "game.exe");
        eq("PLANTED batch named .exe BLOCKed", LaunchGuard.Verdict.BLOCK,
                LaunchGuard.check(bat, EnginePreset.DX9, a74).verdict());
        // Fake / truncated PE.
        byte[] fakeMz = new byte[128]; fakeMz[0] = 'M'; fakeMz[1] = 'Z';
        eq("PLANTED fake MZ is TRUNCATED", FileDetect.Kind.TRUNCATED,
                FileDetect.detect(fakeMz, "game.exe").kind());
        eq("PLANTED empty file BLOCKed", LaunchGuard.Verdict.BLOCK,
                LaunchGuard.check(FileDetect.detect(new byte[0], "g.exe"),
                        EnginePreset.DX9, a74).verdict());
        // DX12 / anti-cheat / DRM / kernel driver: honest BLOCK, no bypass.
        eq("PLANTED DX12 BLOCKed, no preset suggested", null,
                FileDetect.detect(pe(64, "d3d12.dll"), "g.exe").suggestedPreset());
        eq("PLANTED DX12 launch BLOCKed", LaunchGuard.Verdict.BLOCK,
                LaunchGuard.check(FileDetect.detect(pe(64, "d3d12.dll"), "g.exe"),
                        EnginePreset.DX11, a74).verdict());
        eq("PLANTED anti-cheat BLOCKed", LaunchGuard.Verdict.BLOCK,
                LaunchGuard.check(FileDetect.detect(pe(64, "d3d11.dll EasyAntiCheat"), "g.exe"),
                        EnginePreset.DX11, a74).verdict());
        eq("PLANTED DRM BLOCKed", LaunchGuard.Verdict.BLOCK,
                LaunchGuard.check(FileDetect.detect(pe(32, "d3d9.dll denuvo"), "g.exe"),
                        EnginePreset.DX9, a74).verdict());
        // Java32 traps.
        var jar64 = FileDetect.detect(jar("natives/lwjgl64.dll", "Main.class"), "game.jar");
        eq("PLANTED jar with only 64-bit natives BLOCKed", LaunchGuard.Verdict.BLOCK,
                LaunchGuard.check(jar64, EnginePreset.JAVA32, a74).verdict());
        eq("PLANTED 64-bit exe in Java32 preset BLOCKed", LaunchGuard.Verdict.BLOCK,
                LaunchGuard.check(FileDetect.detect(pe(64, "jvm.dll"), "g.exe"),
                        EnginePreset.JAVA32, a74).verdict());
        // Path traversal inside archive.
        var evil = FileDetect.detect(jar("../evil.dll", "Main.class"), "game.jar");
        check("PLANTED traversal entry flagged", evil.has(FileDetect.Marker.PATH_TRAVERSAL_ENTRY));
        eq("PLANTED traversal jar BLOCKed", LaunchGuard.Verdict.BLOCK,
                LaunchGuard.check(evil, EnginePreset.JAVA32, a74).verdict());
        // Mach-O and unknown.
        byte[] macho = {(byte) 0xCF, (byte) 0xFA, (byte) 0xED, (byte) 0xFE, 0, 0, 0, 0};
        eq("PLANTED Mach-O BLOCKed", LaunchGuard.Verdict.BLOCK,
                LaunchGuard.check(FileDetect.detect(macho, "game.exe"),
                        EnginePreset.DX9, a74).verdict());
        eq("PLANTED random bytes BLOCKed", LaunchGuard.Verdict.BLOCK,
                LaunchGuard.check(FileDetect.detect(new byte[]{1, 2, 3, 4, 5, 6, 7, 8}, "g.exe"),
                        EnginePreset.DX9, a74).verdict());
    }

    // ---- synthetic binary builders ----
    private static byte[] pe(int bits, String strings) {
        byte[] d = new byte[512];
        d[0] = 'M'; d[1] = 'Z';
        put32(d, 0x3C, 0x80);
        d[0x80] = 'P'; d[0x81] = 'E';
        put16(d, 0x84, bits == 64 ? 0x8664 : 0x14C);
        put16(d, 0x98, bits == 64 ? 0x20B : 0x10B);
        byte[] s = strings.getBytes(StandardCharsets.ISO_8859_1);
        System.arraycopy(s, 0, d, 256, Math.min(s.length, 200));
        return d;
    }
    private static byte[] elf(int bits, String strings) {
        byte[] d = new byte[256];
        d[0] = 0x7F; d[1] = 'E'; d[2] = 'L'; d[3] = 'F';
        d[4] = (byte) (bits == 64 ? 2 : 1); d[5] = 1;
        byte[] s = strings.getBytes(StandardCharsets.ISO_8859_1);
        System.arraycopy(s, 0, d, 64, Math.min(s.length, 100));
        return d;
    }
    private static byte[] jar(String... entries) throws Exception {
        var bos = new ByteArrayOutputStream();
        try (var z = new ZipOutputStream(bos)) {
            for (String e : entries) {
                z.putNextEntry(new ZipEntry(e));
                z.write(new byte[]{1, 2, 3, 4});
                z.closeEntry();
            }
        }
        return bos.toByteArray();
    }
    private static void put16(byte[] d, int o, int v) { d[o] = (byte) v; d[o + 1] = (byte) (v >> 8); }
    private static void put32(byte[] d, int o, int v) {
        d[o] = (byte) v; d[o + 1] = (byte) (v >> 8); d[o + 2] = (byte) (v >> 16); d[o + 3] = (byte) (v >> 24);
    }
}
