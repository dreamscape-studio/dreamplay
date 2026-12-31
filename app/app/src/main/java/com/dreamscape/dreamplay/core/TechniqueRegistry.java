package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Registry of the 23 "inside" candidates from the 12-techniques study
 * (58 candidates: 23 inside, 26 idea-only, 9 excluded; 2026-12-30).
 *
 * <p>Honesty contract: an entry here means DreamPlay integrates the
 * technique at the level stated in {@link Status} -- configuration,
 * policy/detection logic, data schema, an external optional app, or a
 * dev-only tool. It does NOT mean upstream native code is vendored into
 * the APK. Vendoring any component stays blocked until its licence gate
 * ({@link Entry#vendoringBlockers()}) is empty: pinned full commit,
 * exact SPDX expression, archived corresponding source with SHA-256,
 * and (for copyleft) an isolation plan. Device claims stay NOT TESTED
 * until measured on the OPPO A74 / Adreno 610 reference device.
 *
 * <p>Excluded candidates are listed so the exclusion is auditable and
 * testable: no excluded name may ever appear as an entry.
 */
public final class TechniqueRegistry {
    private TechniqueRegistry() {}

    public enum Status {
        /** Real configuration emitted by core logic (env/paths/caps). */
        INTEGRATED_CONFIG,
        /** Policy/detection/validation logic integrated; upstream binary not vendored. */
        INTEGRATED_POLICY,
        /** Parser/schema integrated; upstream dataset not bundled yet. */
        INTEGRATED_DATA_SCHEMA,
        /** Optional separate app the user installs; never linked into DreamPlay. */
        EXTERNAL_OPTIONAL,
        /** Isolated component design integrated; binary pending licence/device gates. */
        ISOLATED_COMPONENT_PENDING,
        /** Developer toolbox only; never shipped in the APK. */
        DEV_TOOL_ONLY
    }

    /**
     * @param pin pinned version and/or short commit from the study; the
     *            full commit + source-archive hash are vendoring blockers
     *            until verified at fetch time
     * @param spdx exact licence expression as verified in the study, or
     *             "NOT VERIFIED" which blocks vendoring outright
     */
    public record Entry(int technique, String id, String name, String sourceUrl,
                        String pin, String spdx, Status status,
                        String deviceGate, List<String> blockers) {
        public Entry {
            if (technique < 1 || technique > 12)
                throw new IllegalArgumentException("technique must be 1..12");
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(status, "status");
            blockers = List.copyOf(blockers);
        }

        /** Reasons upstream code may not be vendored yet; empty = gate clear. */
        public List<String> vendoringBlockers() {
            List<String> out = new ArrayList<>(blockers);
            if (spdx == null || spdx.contains("NOT VERIFIED"))
                out.add("licence NOT VERIFIED at pin");
            out.add("full commit + archived corresponding source SHA-256 not yet recorded");
            return List.copyOf(out);
        }

        public boolean vendoringAllowed() { return vendoringBlockers().isEmpty(); }
    }

    private static Entry e(int t, String id, String name, String url, String pin,
                           String spdx, Status s, String gate, String... blockers) {
        return new Entry(t, id, name, url, pin, spdx, s, gate, List.of(blockers));
    }

    private static final List<Entry> ENTRIES = List.of(
        // 1) AOT / translation cache
        e(1, "box64-dynacache", "Box64 DynaCache", "https://github.com/ptitSeb/box64",
          "v0.4.4 @ da7b2685", "MIT", Status.INTEGRATED_CONFIG,
          "Android principle proven via Winlator; DynaCache itself NOT TESTED on A74",
          "cache is executable code: per-game private dir, hash-bound key, small cap"),
        e(1, "fex-diskcache", "FEX DiskCache", "https://github.com/FEX-Emu/FEX",
          "FEX-2609 @ 77f89219", "MIT", Status.INTEGRATED_POLICY,
          "experimental, opt-in per game; NOT TESTED on Android/A74",
          "no upstream size limit/eviction in 2609: DreamPlay cap is mandatory"),
        // 2) Shader pre-compilation
        e(2, "fossilize", "Fossilize", "https://github.com/ValveSoftware/Fossilize",
          "LICENSE checked 2026-09-24, commit not pinned in study", "MIT",
          Status.INTEGRATED_POLICY,
          "Android build exists upstream; Adreno 610 NOT TESTED",
          "pin commit before vendoring", ".foz holds game-derived SPIR-V: local only, never distributed",
          "layer injection off by default for online/anti-cheat titles"),
        e(2, "dxvk-sarek-state-cache", "DXVK-Sarek state cache + dyasync",
          "https://github.com/pythonlover02/DXVK-Sarek", "@ b0200a9e", "zlib",
          Status.INTEGRATED_CONFIG,
          "first line of defence on Adreno 610 (Vulkan 1.1); dyasync effect NOT TESTED",
          "per-game cache path + cap + clear from UI"),
        e(2, "mesa-disk-shader-cache", "Mesa/Turnip disk shader cache",
          "https://docs.mesa3d.org/envvars.html", "env vars documented, build not pinned",
          "NOT VERIFIED", Status.INTEGRATED_CONFIG,
          "whether the Turnip build enables disk cache on Android NOT TESTED; measure hit/miss",
          "licence + build pin required before vendoring; cache is driver/GPU-bound, never moved between devices"),
        // 3) Upscaling / frame generation
        e(3, "sgsr1", "Snapdragon GSR (SGSR1)",
          "https://github.com/SnapdragonGameStudios/snapdragon-gsr", "@ d926f074",
          "BSD-3-Clause", Status.INTEGRATED_POLICY,
          "designed for Adreno tiles; quality/cost on 610 NOT TESTED",
          "BSD-3: no Qualcomm name in UI/marketing", "shader vendoring pending source archive"),
        e(3, "zerofg", "ZeroFG", "https://github.com/ZeroFGLabs/ZeroFG",
          "1.3 @ 3103dd4a", "Apache-2.0", Status.INTEGRATED_POLICY,
          "strong devices only: needs Vulkan 1.3 + synchronization2; refused on Adreno 610",
          "young AI-assisted codebase: code review + heat/latency measurement before enabling",
          "added input latency must never be marketed as performance"),
        // 4) Container snapshots
        e(4, "restic", "restic + standby slot", "https://github.com/restic/restic",
          "@ 26403f52", "BSD-2-Clause", Status.INTEGRATED_POLICY,
          "proven on Android generally (Termux/F-Droid); A74 NOT TESTED",
          "Go binary in APK needs jniLibs/nativeLibraryDir (W^X); repo key in Keystore only",
          "restore writes full size: standby slot provides the instant path"),
        // 5) Signed compatibility data
        e(5, "areweanticheatyet", "AreWeAntiCheatYet data",
          "https://github.com/AreWeAntiCheatYet/AreWeAntiCheatYet", "@ 5e711e4e", "MIT",
          Status.INTEGRATED_DATA_SCHEMA,
          "JSON; no GPU relation",
          "confirm data-contribution scope + notice before commercial bundling",
          "every record needs source + date; stale data warns, never reassures"),
        // 6) Log diagnostics
        e(6, "acra", "ACRA", "https://github.com/ACRA/ACRA", "@ fc20a410", "Apache-2.0",
          Status.INTEGRATED_POLICY,
          "native Android library; captures the app, not the separate game process",
          "local file sender only; consent before any share; trim identifier fields"),
        e(6, "sentry-native", "sentry-native", "https://github.com/getsentry/sentry-native",
          "@ 5a53da1c", "MIT", Status.INTEGRATED_POLICY,
          "inproc backend API 21+; A74 NOT TESTED",
          "no DSN/cloud by design: local transport only", "value limited unless linked into Box64/Wine"),
        // 7) Streaming from the user's own PC
        e(7, "apollo", "Apollo (host, optional)", "https://github.com/ClassicOldSong/Apollo",
          "v0.4.6 @ adc5c5a0", "GPL-3.0 (only/or-later NOT VERIFIED)",
          Status.EXTERNAL_OPTIONAL,
          "runs on the user's PC; H.264 decode on A74 NOT TESTED; no AV1/HDR promise",
          "GPL: external app only, never linked", "virtual display on Windows needs SudoVDA driver"),
        e(7, "artemis", "Artemis (client, optional)",
          "https://github.com/ClassicOldSong/moonlight-android", "v20.2.6 @ c5cf27f4",
          "GPL-3.0 (only/or-later NOT VERIFIED)", Status.EXTERNAL_OPTIONAL,
          "Android proven; 662/610 performance NOT TESTED",
          "GPL: external app only, never linked", "possible future Sunshine/Moonlight incompatibility declared upstream"),
        // 8) Encrypted save transfer
        e(8, "croc", "croc", "https://github.com/schollz/croc", "v11.7.5 @ 455a4bdd", "MIT",
          Status.INTEGRATED_POLICY,
          "no official Android app; Termux/browser routes NOT TESTED",
          "public relay sees metadata; code is the secret; disable CLI update check in-app"),
        e(8, "localsend", "LocalSend", "https://github.com/localsend/localsend",
          "v1.19.1 @ 0ec50e58", "Apache-2.0", Status.INTEGRATED_POLICY,
          "Android 7.0+ per upstream README; A74 performance NOT TESTED",
          "self-signed certs: pin device fingerprint at first pairing; encryption cannot be off"),
        // 9) Smart touch controls
        e(9, "retrotouch", "RetroTouch", "https://github.com/Andiweli/RetroTouch",
          "1.0.0-beta.14 @ 76a325d4", "MIT", Status.INTEGRATED_POLICY,
          "API 16-36 declared; multi-touch over the Wine surface on A74 NOT TESTED",
          "young beta: pin hash, review AAR/source, no auto-update",
          "no PlayStation/Xbox trademark skins"),
        e(9, "common-overlays", "libretro/common-overlays",
          "https://github.com/libretro/common-overlays", "@ d57cf074", "CC-BY-4.0",
          Status.INTEGRATED_POLICY,
          "lightweight assets/format; rendering over DreamPlay on A74 NOT TESTED",
          "CC-BY attribution + change notice per asset", "generic assets only, no platform logos",
          "RetroArch itself (GPLv3, some non-commercial cores) is NOT taken"),
        // 10) Heat / battery / performance measurement
        e(10, "jankstats", "AndroidX JankStats + FrameMetrics",
          "https://github.com/android/performance-samples",
          "androidx.metrics:metrics-performance:1.0.0", "Apache-2.0",
          Status.INTEGRATED_POLICY,
          "Android 13 in proven API range; battery-current accuracy on A74 NOT TESTED",
          "measures app frame times, not in-game FPS: label honestly",
          "Maven dependency not yet added (offline build); core model integrated first"),
        e(10, "perfetto", "Perfetto", "https://github.com/google/perfetto",
          "v60.0 @ 6e22e37d", "Apache-2.0", Status.DEV_TOOL_ONLY,
          "adb tracing on Android 13; detailed GPU counters on A74 NOT TESTED",
          "traces may contain process names/paths: redact + consent before sharing"),
        // 11) Component updates / rollback
        e(11, "zstd-patch-from", "zstd --patch-from", "https://github.com/facebook/zstd",
          "v1.6.0, dev @ 9943ea1f", "BSD-3-Clause (chosen over GPL-2.0 dual)",
          Status.INTEGRATED_POLICY,
          "portable C ARM64; safe chunk size on 6GB A74 NOT TESTED",
          "chunked deltas only; pre/post SHA-256 + signed manifest mandatory"),
        e(11, "bsdiff", "bsdiff/bspatch", "https://github.com/mendsley/bsdiff",
          "@ b817e949", "BSD-2-Clause", Status.INTEGRATED_POLICY,
          "portable C ARM64; needs old+new in memory: chunking mandatory on 6GB",
          "no internal signature/checksum", "fuzz malformed patches before shipping",
          "compare against zstd on A74; keep exactly one"),
        // 12) Native re-implementation engines
        e(12, "openmw", "OpenMW (isolated)", "https://github.com/OpenMW/openmw",
          "0.51.0 @ 7ece92ce", "GPL-3.0", Status.ISOLATED_COMPONENT_PENDING,
          "no official Android port; community forks + Adreno 610 NOT TESTED",
          "GPL isolation: separate component with source", "user's own game data only; no Bethesda assets",
          "no marketing implying Bethesda endorsement"),
        e(12, "scummvm", "ScummVM (isolated)", "https://github.com/scummvm/scummvm",
          "2026.4.0 @ ff344959", "GPL-3.0", Status.ISOLATED_COMPONENT_PENDING,
          "official Android port; mostly 2D titles, A74 specifically NOT TESTED",
          "GPL isolation: separate component with source", "user's own game data only",
          "audit upstream LICENSES at pin for extra restrictions")
    );

    /** Excluded by the study: never integrated as code. Idea-only use where stated. */
    public record Excluded(String name, String reason) {}

    private static final List<Excluded> EXCLUDED = List.of(
        new Excluded("felix86", "RISC-V only; design reference at most"),
        new Excluded("Blink", "Linux ELF only; no persistent cache"),
        new Excluded("lsfg-vk / Lossless Scaling",
            "CC BY-NC-ND 4.0, proprietary DLL, purchase + Steam account required"),
        new Excluded("fuse-overlayfs", "needs FUSE/user-namespace/mount unavailable to Android apps; licence conflict"),
        new Excluded("borgbackup", "heavy Python/Cython in APK, no advantage over restic"),
        new Excluded("chiaki-ng", "PlayStation Remote Play only; AGPL; account required"),
        new Excluded("GameBench", "closed SaaS; account + spend + external data"),
        new Excluded("SWUpdate", "GPLv2 framework; RAUC ideas cover the need more cleanly"),
        new Excluded("DevilutionX", "Sustainable Use License: non-commercial only; decompilation origin")
    );

    public static List<Entry> entries() { return ENTRIES; }
    public static List<Excluded> excluded() { return EXCLUDED; }

    public static Entry byId(String id) {
        for (Entry e : ENTRIES) if (e.id().equals(id)) return e;
        throw new IllegalArgumentException("Unknown technique id: " + id);
    }

    public static List<Entry> byTechnique(int technique) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : ENTRIES) if (e.technique() == technique) out.add(e);
        return List.copyOf(out);
    }

    /** Structural self-check; empty list = registry is internally consistent. */
    public static List<String> audit() {
        List<String> problems = new ArrayList<>();
        if (ENTRIES.size() != 23) problems.add("expected 23 inside entries, found " + ENTRIES.size());
        if (EXCLUDED.size() != 9) problems.add("expected 9 excluded, found " + EXCLUDED.size());
        for (int t = 1; t <= 12; t++)
            if (byTechnique(t).isEmpty()) problems.add("technique " + t + " has no inside entry");
        for (Entry e : ENTRIES) {
            if (e.pin() == null || e.pin().isBlank()) problems.add(e.id() + ": no pin");
            if (e.spdx() == null || e.spdx().isBlank()) problems.add(e.id() + ": no licence recorded");
            if (e.sourceUrl() == null || !e.sourceUrl().startsWith("https://"))
                problems.add(e.id() + ": source URL missing/not https");
            for (Excluded x : EXCLUDED)
                if (e.name().toLowerCase(Locale.ROOT)
                        .contains(x.name().toLowerCase(Locale.ROOT).split(" ")[0]))
                    problems.add(e.id() + ": matches excluded " + x.name());
        }
        return List.copyOf(problems);
    }

    /** One honest line per entry for the Pro screen on this device. */
    public static List<String> summaryForDevice(DeviceProfile device) {
        Objects.requireNonNull(device, "device");
        List<String> lines = new ArrayList<>();
        for (Entry e : ENTRIES) {
            String applicability = switch (e.id()) {
                case "zerofg" -> UpscalePolicy.zeroFgRejection(device, true, true) == null
                        ? "available on this device" : "refused on this device (needs Vulkan 1.3 class GPU)";
                case "sgsr1" -> "spatial upscale candidate for this GPU class; NOT TESTED here";
                case "perfetto" -> "developer toolbox only, not in the app";
                case "apollo", "artemis" -> "optional separate app, not bundled";
                default -> "policy/config integrated; device measurement NOT TESTED";
            };
            lines.add(e.technique() + ". " + e.name() + " [" + e.spdx() + "] - "
                    + e.status() + "; " + applicability);
        }
        return List.copyOf(lines);
    }

    private static String jsonEscape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r");
    }

    /** CycloneDX fragment for the 23 candidates; relationship is never "code" yet. */
    public static String cycloneDxFragment() {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n  \"bomFormat\": \"CycloneDX\",\n  \"specVersion\": \"1.5\",\n");
        sb.append("  \"metadata\": {\"component\": {\"type\": \"application\", \"name\": \"DreamPlay techniques layer\"}},\n");
        sb.append("  \"components\": [\n");
        for (int i = 0; i < ENTRIES.size(); i++) {
            Entry e = ENTRIES.get(i);
            sb.append("    {\"type\": \"library\", \"bom-ref\": \"pkg:generic/dreamplay-technique/")
              .append(e.id()).append("\", \"name\": \"").append(jsonEscape(e.name()))
              .append("\", \"version\": \"").append(jsonEscape(e.pin()))
              .append("\", \"licenses\": [{\"expression\": \"").append(jsonEscape(e.spdx()))
              .append("\"}], \"externalReferences\": [{\"type\": \"vcs\", \"url\": \"")
              .append(jsonEscape(e.sourceUrl())).append("\"}], \"properties\": [")
              .append("{\"name\": \"dreamplay:technique\", \"value\": \"").append(e.technique()).append("\"}, ")
              .append("{\"name\": \"dreamplay:relationship\", \"value\": \"")
              .append(e.status().name().toLowerCase(Locale.ROOT)).append("\"}, ")
              .append("{\"name\": \"dreamplay:vendoring\", \"value\": \"blocked: ")
              .append(jsonEscape(String.join("; ", e.vendoringBlockers()))).append("\"}, ")
              .append("{\"name\": \"dreamplay:device-gate\", \"value\": \"")
              .append(jsonEscape(e.deviceGate())).append("\"}]}");
            sb.append(i + 1 < ENTRIES.size() ? ",\n" : "\n");
        }
        sb.append("  ]\n}\n");
        return sb.toString();
    }

    /** Prints the CycloneDX fragment (used to regenerate docs/sbom-techniques.cdx.json). */
    public static void main(String[] args) {
        System.out.print(cycloneDxFragment());
    }
}
