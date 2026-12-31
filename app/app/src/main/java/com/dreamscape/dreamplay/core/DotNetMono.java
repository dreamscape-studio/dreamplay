package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Pure-Java model for .NET / Wine Mono / Wine Gecko support.
 *
 * <p>No I/O, no download, no process execution, no DRM interaction. Callers
 * supply a snapshot of what they observed in a Wine prefix / game folder and
 * receive a classification, a preset, and an ordered repair <em>plan</em>.
 * Executing a plan (e.g. running {@code control.exe appwiz.cpl install_mono},
 * the command already present in {@code wine_startmenu.json}) is the landing
 * code's job, behind its own confirmation UI.
 *
 * <p>Licence gate: the in-tree Wine Mono MSIs are recorded in
 * {@code docs/LICENSE-RESOLUTION.md} as excluded / NOT VERIFIED, and the Gecko
 * MSIs as in-with-notice pending archived source. This model therefore never
 * plans an install step for a package whose licence state is not
 * {@link LicenceState#VERIFIED_FOR_RELEASE}; it reports a blocker instead.
 */
public final class DotNetMono {
    private DotNetMono() {}

    // ---------------------------------------------------------------- types

    public enum PrefixArch { WIN32, WIN64 }

    public enum AddonKind { MONO, GECKO }

    public enum LicenceState {
        /** Provenance + licence evidenced; may be offered for install. */
        VERIFIED_FOR_RELEASE,
        /** In tree with notice, release evidence still pending (Gecko today). */
        IN_WITH_NOTICE_PENDING,
        /** Excluded as-is, provenance unproven (both Mono MSIs today). */
        EXCLUDED_NOT_VERIFIED
    }

    /** One MSI in {@code wine_addons/}, exactly as audited. */
    public record AddonPackage(AddonKind kind, String version, String arch,
                               String fileName, long sizeBytes, String sha256,
                               LicenceState licence) {
        public boolean installable() { return licence == LicenceState.VERIFIED_FOR_RELEASE; }
    }

    /** Audited catalog (docs/AUDIT-winlator-v11.3.0.md, LICENSE-RESOLUTION.md). */
    public static final List<AddonPackage> CATALOG = List.of(
        new AddonPackage(AddonKind.GECKO, "2.47.4", "x86",
            "wine-gecko-2.47.4-x86.msi", 55187968L,
            "26cecc47706b091908f7f814bddb074c61beb8063318e9efc5a7f789857793d6",
            LicenceState.IN_WITH_NOTICE_PENDING),
        new AddonPackage(AddonKind.GECKO, "2.47.4", "x86_64",
            "wine-gecko-2.47.4-x86_64.msi", 53898752L,
            "e590b7d988a32d6aa4cf1d8aa3aa3d33766fdd4cf4c89c2dcc2095ecb28d066f",
            LicenceState.IN_WITH_NOTICE_PENDING),
        new AddonPackage(AddonKind.MONO, "10.1.0", "x86",
            "wine-mono-10.1.0-x86.msi", 85491712L,
            "c88c2431890bc32cacec8d7ea70e53a5ae4b95c8c55ca6e75ef8db0e4ccf1070",
            LicenceState.EXCLUDED_NOT_VERIFIED),
        new AddonPackage(AddonKind.MONO, "9.0.0", "x86",
            "wine-mono-9.0.0-x86.msi", 84583424L,
            "79f6c43100675566c112f4199b9ea7b944d338164b34bd91fa11b0b0a414e1c4",
            LicenceState.EXCLUDED_NOT_VERIFIED));

    /** Newest package of a kind, or null. Duplicate older Mono is a finding. */
    public static AddonPackage newest(AddonKind kind) {
        AddonPackage best = null;
        for (AddonPackage p : CATALOG)
            if (p.kind() == kind && (best == null || compareVersion(p.version(), best.version()) > 0))
                best = p;
        return best;
    }

    public static int compareVersion(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int xi = i < x.length ? parseIntOr0(x[i]) : 0;
            int yi = i < y.length ? parseIntOr0(y[i]) : 0;
            if (xi != yi) return Integer.compare(xi, yi);
        }
        return 0;
    }
    private static int parseIntOr0(String s) {
        try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return 0; }
    }

    // ------------------------------------------------------------ detection

    public enum Requirement {
        NONE,
        /** .NET Framework app: imports mscoree / has a CLR header. Wine Mono serves this. */
        NET_FRAMEWORK,
        /** Modern .NET (Core/5+): hostfxr/coreclr/runtimeconfig. Wine Mono does NOT serve this. */
        NET_MODERN,
        /** Game bundles its own Mono runtime; prefix Mono usually not needed. */
        MONO_BUNDLED,
        /** Microsoft .NET Framework installer (dotnetfx/ndp-kb installers): Box64 rc exits on these. */
        MS_FRAMEWORK_INSTALLER
    }

    /**
     * What the caller observed. All paths lower-case, forward slashes,
     * relative to the game folder (gameFiles) or to drive_c (prefixFiles).
     */
    public record Snapshot(PrefixArch prefixArch,
                           Set<String> gameFiles,
                           Set<String> prefixFiles,
                           String wineDllOverrides,
                           boolean exeHasClrHeader,
                           boolean exeImportsMscoree) {
        public Snapshot {
            Objects.requireNonNull(prefixArch);
            gameFiles = gameFiles == null ? Set.of() : Set.copyOf(gameFiles);
            prefixFiles = prefixFiles == null ? Set.copyOf(prefixFiles) : Set.copyOf(prefixFiles);
            wineDllOverrides = wineDllOverrides == null ? "" : wineDllOverrides;
        }
    }

    public record Detection(Requirement requirement,
                            boolean monoInstalled,
                            boolean geckoInstalled,
                            boolean mscoreeDisabled,
                            boolean mshtmlDisabled,
                            List<String> evidence) {}

    public static Detection detect(Snapshot s) {
        List<String> ev = new ArrayList<>();
        Requirement req = Requirement.NONE;

        for (String f : s.gameFiles()) {
            String base = baseName(f);
            if (base.startsWith("dotnetfx") || (base.startsWith("ndp") && base.contains("-kb"))) {
                req = Requirement.MS_FRAMEWORK_INSTALLER;
                ev.add("MS .NET installer file: " + f + " (default.box64rc sets BOX64_EXIT=1 for these)");
            }
        }
        if (req == Requirement.NONE) {
            boolean modern = anyEndsWith(s.gameFiles(), ".runtimeconfig.json")
                || anyBase(s.gameFiles(), "hostfxr.dll", "coreclr.dll", "hostpolicy.dll");
            boolean bundled = anyBase(s.gameFiles(), "mono-2.0-sgen.dll", "mono-2.0-bdwgc.dll",
                    "libmono-2.0.so", "monoposixhelper.dll")
                || anyContains(s.gameFiles(), "/mono/etc/", "mono/lib/");
            if (modern) { req = Requirement.NET_MODERN; ev.add("modern .NET runtime files present"); }
            else if (s.exeHasClrHeader() || s.exeImportsMscoree()) {
                req = Requirement.NET_FRAMEWORK;
                ev.add(s.exeHasClrHeader() ? "PE COM-descriptor (CLR header) present" : "exe imports mscoree.dll");
                if (bundled) ev.add("bundled Mono also present (may still need prefix Mono for framework assemblies)");
            } else if (bundled) { req = Requirement.MONO_BUNDLED; ev.add("bundled Mono runtime present"); }
        }

        boolean mono = anyContains(s.prefixFiles(), "windows/mono/mono-2.0/")
            || anyBase(s.prefixFiles(), "mscoree.dll") && anyContains(s.prefixFiles(), "windows/mono/");
        boolean gecko = anyContains(s.prefixFiles(), "windows/system32/gecko/")
            || anyContains(s.prefixFiles(), "windows/syswow64/gecko/");
        if (mono) ev.add("Wine Mono installed in prefix");
        if (gecko) ev.add("Wine Gecko installed in prefix");

        boolean mscoreeOff = overrideDisabled(s.wineDllOverrides(), "mscoree");
        boolean mshtmlOff = overrideDisabled(s.wineDllOverrides(), "mshtml");
        if (mscoreeOff) ev.add("WINEDLLOVERRIDES disables mscoree (Mono off)");
        if (mshtmlOff) ev.add("WINEDLLOVERRIDES disables mshtml (Gecko off)");
        return new Detection(req, mono, gecko, mscoreeOff, mshtmlOff, List.copyOf(ev));
    }

    /** True if {@code dll=d} (disabled) appears in a WINEDLLOVERRIDES value. */
    public static boolean overrideDisabled(String overrides, String dll) {
        if (overrides == null) return false;
        for (String part : overrides.toLowerCase(Locale.ROOT).split(";")) {
            int eq = part.indexOf('=');
            if (eq < 0) continue;
            String names = part.substring(0, eq), value = part.substring(eq + 1).trim();
            if (!value.equals("d") && !value.equals("disabled")) continue;
            for (String n : names.split(",")) if (n.trim().equals(dll)) return true;
        }
        return false;
    }

    /**
     * Minimal, bounds-checked PE check: MZ + PE signature + non-zero COM
     * descriptor data directory (index 14) means a managed (.NET) image.
     * Returns false on any malformed/truncated input; never throws.
     */
    public static boolean peHasClrHeader(byte[] pe) {
        try {
            if (pe == null || pe.length < 0x40 || pe[0] != 'M' || pe[1] != 'Z') return false;
            int peOff = u32(pe, 0x3C);
            if (peOff < 0 || peOff + 24 > pe.length) return false;
            if (pe[peOff] != 'P' || pe[peOff + 1] != 'E' || pe[peOff + 2] != 0 || pe[peOff + 3] != 0)
                return false;
            int opt = peOff + 24;                       // optional header
            if (opt + 2 > pe.length) return false;
            int magic = u16(pe, opt);
            int dirs = opt + (magic == 0x20B ? 112 : magic == 0x10B ? 96 : -1);
            if (dirs < opt) return false;
            int comDir = dirs + 14 * 8;                 // IMAGE_DIRECTORY_ENTRY_COM_DESCRIPTOR
            if (comDir + 8 > pe.length) return false;
            return u32(pe, comDir) != 0 && u32(pe, comDir + 4) != 0;
        } catch (RuntimeException e) {
            return false;
        }
    }
    private static int u16(byte[] b, int o) { return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8); }
    private static int u32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }

    // --------------------------------------------------------------- preset

    public enum Preset {
        /** No .NET need, or user turned it off: keep prefix lean, Mono/Gecko disabled. */
        OFF("mscoree,mshtml=d", null),
        /** .NET Framework game: Wine Mono on, Gecko off unless HTML needed. */
        MONO_FRAMEWORK("", "control.exe appwiz.cpl install_mono"),
        /** Framework game that also embeds HTML (mshtml): Mono + Gecko. */
        MONO_PLUS_GECKO("", "control.exe appwiz.cpl install_mono"),
        /** Modern .NET: user supplies their own runtime in the game folder; Mono cannot help. */
        MODERN_USER_SUPPLIED("mscoree,mshtml=d", null);

        public final String wineDllOverrides;
        public final String installCommand; // existing start-menu command, or null
        Preset(String o, String c) { wineDllOverrides = o; installCommand = c; }
    }

    public static Preset presetFor(Detection d, boolean needsEmbeddedHtml) {
        return switch (d.requirement()) {
            case NONE, MONO_BUNDLED, MS_FRAMEWORK_INSTALLER -> Preset.OFF;
            case NET_MODERN -> Preset.MODERN_USER_SUPPLIED;
            case NET_FRAMEWORK -> needsEmbeddedHtml ? Preset.MONO_PLUS_GECKO : Preset.MONO_FRAMEWORK;
        };
    }

    // --------------------------------------------------------------- repair

    public enum Step {
        NO_ACTION,
        /** Remove mscoree/mshtml disable left by prefix update (WineUtils.updateWineprefix). */
        CLEAR_DISABLE_OVERRIDES,
        INSTALL_MONO, INSTALL_GECKO,
        VERIFY_MSCOREE_PRESENT, VERIFY_MSHTML_PRESENT,
        /** Tell user modern .NET must be bundled/user-supplied; do not offer Mono. */
        ADVISE_USER_SUPPLIED_RUNTIME,
        /** Tell user not to run dotnetfx/ndp installer; use Mono preset instead. */
        ADVISE_SKIP_MS_INSTALLER,
        /** Two Mono versions in tree (9.0.0 + 10.1.0): keep newest only, human decision. */
        FLAG_DUPLICATE_MONO
    }

    public enum Blocker {
        MONO_LICENCE_NOT_VERIFIED, GECKO_LICENCE_PENDING,
        MONO_PACKAGE_MISSING, GECKO_PACKAGE_MISSING
    }

    public record RepairPlan(Preset preset, List<Step> steps,
                             EnumSet<Blocker> blockers, List<String> notes) {
        public boolean ready() { return blockers.isEmpty(); }
    }

    /**
     * Ordered, idempotent repair plan. {@code packagesOnDisk} = file names the
     * caller actually found (e.g. in wine_addons / app assets). A step that
     * installs is only planned when the package is present <em>and</em>
     * licence-verified; otherwise the plan carries the blocker and no install
     * step — it never silently substitutes a download.
     */
    public static RepairPlan plan(Snapshot s, boolean needsEmbeddedHtml, Set<String> packagesOnDisk) {
        Detection d = detect(s);
        Preset preset = presetFor(d, needsEmbeddedHtml);
        List<Step> steps = new ArrayList<>();
        EnumSet<Blocker> blockers = EnumSet.noneOf(Blocker.class);
        List<String> notes = new ArrayList<>(d.evidence());
        Set<String> onDisk = packagesOnDisk == null ? Set.of() : packagesOnDisk;

        switch (d.requirement()) {
            case NONE, MONO_BUNDLED -> steps.add(Step.NO_ACTION);
            case NET_MODERN -> { steps.add(Step.ADVISE_USER_SUPPLIED_RUNTIME);
                notes.add("Wine Mono implements .NET Framework, not modern .NET; no Mono install planned"); }
            case MS_FRAMEWORK_INSTALLER -> { steps.add(Step.ADVISE_SKIP_MS_INSTALLER);
                notes.add("default.box64rc exits on dotnetfx/ndp-kb installers; use the Mono preset on the game instead"); }
            case NET_FRAMEWORK -> {
                if (d.mscoreeDisabled() || (needsEmbeddedHtml && d.mshtmlDisabled()))
                    steps.add(Step.CLEAR_DISABLE_OVERRIDES);
                if (!d.monoInstalled()) planInstall(AddonKind.MONO, s.prefixArch(), onDisk,
                        Step.INSTALL_MONO, blockers, steps, notes);
                steps.add(Step.VERIFY_MSCOREE_PRESENT);
                if (needsEmbeddedHtml) {
                    if (!d.geckoInstalled()) planInstall(AddonKind.GECKO, s.prefixArch(), onDisk,
                            Step.INSTALL_GECKO, blockers, steps, notes);
                    steps.add(Step.VERIFY_MSHTML_PRESENT);
                }
            }
        }
        long monoPkgs = CATALOG.stream().filter(p -> p.kind() == AddonKind.MONO).count();
        if (monoPkgs > 1 && d.requirement() == Requirement.NET_FRAMEWORK) {
            steps.add(Step.FLAG_DUPLICATE_MONO);
            notes.add("tree carries wine-mono 9.0.0 and 10.1.0; keep newest ("
                + newest(AddonKind.MONO).version() + ") only — removal is a human/licence decision");
        }
        return new RepairPlan(preset, List.copyOf(steps), blockers, List.copyOf(notes));
    }

    private static void planInstall(AddonKind kind, PrefixArch arch, Set<String> onDisk,
                                    Step step, EnumSet<Blocker> blockers,
                                    List<Step> steps, List<String> notes) {
        // Gecko ships per-arch; Mono MSI is x86 and serves both prefix arches.
        AddonPackage pkg = null;
        for (AddonPackage p : CATALOG) {
            if (p.kind() != kind) continue;
            if (kind == AddonKind.GECKO && arch == PrefixArch.WIN64 && !p.arch().equals("x86_64")) continue;
            if (kind == AddonKind.GECKO && arch == PrefixArch.WIN32 && !p.arch().equals("x86")) continue;
            if (pkg == null || compareVersion(p.version(), pkg.version()) > 0) pkg = p;
        }
        if (pkg == null || !onDisk.contains(pkg.fileName())) {
            blockers.add(kind == AddonKind.MONO ? Blocker.MONO_PACKAGE_MISSING : Blocker.GECKO_PACKAGE_MISSING);
            notes.add("package not on disk: " + (pkg == null ? kind : pkg.fileName()) + " (no download is planned)");
            return;
        }
        if (!pkg.installable()) {
            blockers.add(kind == AddonKind.MONO ? Blocker.MONO_LICENCE_NOT_VERIFIED
                                                : Blocker.GECKO_LICENCE_PENDING);
            notes.add(pkg.fileName() + " licence state " + pkg.licence()
                + " (docs/LICENSE-RESOLUTION.md); install step withheld until verified");
            return;
        }
        steps.add(step);
        notes.add("install " + pkg.fileName() + " via existing start-menu command");
    }

    // -------------------------------------------------------------- helpers

    private static String baseName(String p) {
        int i = p.lastIndexOf('/');
        return (i < 0 ? p : p.substring(i + 1)).toLowerCase(Locale.ROOT);
    }
    private static boolean anyBase(Set<String> files, String... names) {
        for (String f : files) for (String n : names) if (baseName(f).equals(n)) return true;
        return false;
    }
    private static boolean anyEndsWith(Set<String> files, String suffix) {
        for (String f : files) if (f.toLowerCase(Locale.ROOT).endsWith(suffix)) return true;
        return false;
    }
    private static boolean anyContains(Set<String> files, String... needles) {
        for (String f : files) {
            String lf = f.toLowerCase(Locale.ROOT);
            for (String n : needles) if (lf.contains(n)) return true;
        }
        return false;
    }
}
