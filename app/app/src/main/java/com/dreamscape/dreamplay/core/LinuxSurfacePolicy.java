package com.dreamscape.dreamplay.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * O6 lane-linux: the Linux <b>program surface</b> is separate from the Linux
 * <b>game surface</b>, and proot / Box64 / FEX are chosen by policy, never by
 * a command string.
 *
 * <p>Separation is structural, not a label:
 * <ul>
 *   <li>Programs get a desktop session; games get a single fullscreen app.
 *       A game never starts inside the program desktop, and a program never
 *       inherits game presets (FPS cap, overlay, per-game cache).</li>
 *   <li>Storage, cache and data roots are disjoint namespaces
 *       ({@code linux-programs/<id>} vs {@code linux-games/<id>}), so deleting
 *       or resetting one surface cannot touch the other.</li>
 *   <li>On a weak tier the program desktop and a game may not run at the
 *       same time; two games may never run at the same time.</li>
 * </ul>
 *
 * <p>Runtime policy (acceptance: "native ARM64 first, then x86 by
 * translation; proot/Box64/FEX according to the device"):
 * <ul>
 *   <li>ARM64 native runs untranslated; proot only supplies a distro rootfs
 *       when the program/game needs one. proot is not a sandbox and its
 *       fake root is not real root.</li>
 *   <li>x86-64: Box64 on a weak tier (FEX there is NOT VERIFIED, same rule
 *       as {@link SmartSetup} Linux Light). On a strong tier games default
 *       to FEX (Linux Light preset) and programs default to Box64, with FEX
 *       only on explicit user opt-in.</li>
 *   <li>x86-32: Box86. Unknown architecture, Windows binaries, real-root
 *       or kernel-module requirements, and any runtime component that is
 *       not pinned + hash-verified are refused with a plain reason.</li>
 * </ul>
 *
 * <p>This is declarative policy only: no field carries a shell command, a
 * download URL or a credential, and nothing here claims the runtime works
 * on a real device — device behaviour stays NOT TESTED until measured.
 */
public final class LinuxSurfacePolicy {

    /** Which Linux surface an entry belongs to. Never mixed. */
    public enum Surface { PROGRAMS, GAMES }

    /** Session shape per surface: desktop for programs, one app for games. */
    public enum Session { DESKTOP, FULLSCREEN_SINGLE_APP }

    public enum Kind { PROGRAM, GAME }

    /** Binary architecture as detected from the ELF header, not the name. */
    public enum Arch { ARM64, X86_64, X86_32, UNKNOWN }

    /** Translation layer. {@code NATIVE} means no translation at all. */
    public enum Runtime { NATIVE, BOX64, BOX86, FEX }

    private static final Pattern ID_PATTERN = Pattern.compile("[a-z0-9][a-z0-9._-]{0,95}");

    /**
     * What the user wants to run. {@code componentPinnedAndHashed} is the
     * supply-chain gate: the exact proot/Box64/FEX build must be pinned and
     * hash-verified before it may be selected. {@code fexOptIn} is the
     * user's explicit choice, honoured only where policy allows FEX.
     */
    public record Request(String id, Kind kind, Arch arch,
                          boolean needsDistroRootfs, boolean needsRealRoot,
                          boolean needsKernelModule, boolean windowsBinary,
                          boolean fexOptIn, boolean componentPinnedAndHashed) {
        public Request {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(arch, "arch");
        }
    }

    /**
     * The decision. When {@code allowed} is false, {@code refusalReason}
     * says why in plain words and the runtime/roots must not be used.
     * {@code fpsCap} 0 means no cap (programs); games are always capped.
     */
    public record Plan(boolean allowed, Surface surface, Session session,
                       Runtime runtime, boolean prootRootfs,
                       String storageRoot, String cacheRoot,
                       int maxWidth, int maxHeight, int fpsCap,
                       List<String> warnings, String refusalReason) {
        public Plan { warnings = warnings == null ? List.of() : List.copyOf(warnings); }
    }

    private LinuxSurfacePolicy() {}

    /** Surface is derived from kind; a caller cannot relabel a game. */
    public static Surface surfaceOf(Kind kind) {
        return kind == Kind.PROGRAM ? Surface.PROGRAMS : Surface.GAMES;
    }

    public static Session sessionOf(Surface surface) {
        return surface == Surface.PROGRAMS ? Session.DESKTOP : Session.FULLSCREEN_SINGLE_APP;
    }

    /** Disjoint storage namespace per surface. Invalid ids are refused. */
    public static String storageRoot(Surface surface, String id) {
        requireValidId(id);
        return (surface == Surface.PROGRAMS ? "linux-programs/" : "linux-games/") + id;
    }

    /** Cache lives under its own surface namespace, never shared. */
    public static String cacheRoot(Surface surface, String id) {
        return storageRoot(surface, id) + "/cache";
    }

    /** True only if the two roots can never overlap (separation proof). */
    public static boolean rootsDisjoint(String a, String b) {
        if (a == null || b == null) return false;
        String x = a.endsWith("/") ? a : a + "/";
        String y = b.endsWith("/") ? b : b + "/";
        return !x.startsWith(y) && !y.startsWith(x);
    }

    /**
     * Concurrency: two games never; program desktop + game only on a
     * strong tier (weak-tier memory/heat budget); two programs always.
     */
    public static boolean canRunConcurrently(DeviceTier tier, Surface a, Surface b) {
        Objects.requireNonNull(tier, "tier");
        Objects.requireNonNull(a, "a");
        Objects.requireNonNull(b, "b");
        if (a == Surface.GAMES && b == Surface.GAMES) return false;
        if (a == Surface.PROGRAMS && b == Surface.PROGRAMS) return true;
        return tier == DeviceTier.STRONG;
    }

    /**
     * Licence of each runtime as recorded in the project research.
     * proot's exact terms must be re-verified at the pinned version before
     * any bundling; Box64/FEX are MIT. This string is a gate reminder, not
     * legal advice and not a bundling permission.
     */
    public static String licenceOf(Runtime runtime, boolean prootRootfs) {
        String base = switch (runtime) {
            case NATIVE -> "none (no translation layer)";
            case BOX64, BOX86 -> "MIT (Box64/Box86)";
            case FEX -> "MIT (FEX-Emu)";
        };
        return prootRootfs
                ? base + " + proot GPL-2.0 family (verify exact terms at pinned version)"
                : base;
    }

    /** Decide surface, runtime and caps for one Linux entry. */
    public static Plan decide(Request req, DeviceTier tier) {
        Objects.requireNonNull(req, "req");
        Objects.requireNonNull(tier, "tier");
        Surface surface = surfaceOf(req.kind());
        Session session = sessionOf(surface);
        List<String> warnings = new ArrayList<>();

        if (req.id() == null || !ID_PATTERN.matcher(req.id()).matches()
                || req.id().contains(".."))
            return refuse(surface, session, "Invalid Linux entry id: " + req.id());
        if (req.windowsBinary())
            return refuse(surface, session,
                    "Windows binary on the Linux surface; route it to the Wine game surface instead.");
        if (req.needsRealRoot())
            return refuse(surface, session,
                    "Needs real root. proot fake root is not root and DreamPlay never roots the phone.");
        if (req.needsKernelModule())
            return refuse(surface, session,
                    "Needs a kernel module; not possible inside an Android app sandbox.");
        if (req.arch() == Arch.UNKNOWN)
            return refuse(surface, session,
                    "Unknown binary architecture; refusing to guess a translation layer.");
        if (!req.componentPinnedAndHashed())
            return refuse(surface, session,
                    "Runtime component is not pinned + hash-verified; refusing to select it.");

        boolean weak = tier == DeviceTier.WEAK;
        Runtime runtime;
        switch (req.arch()) {
            case ARM64 -> {
                runtime = Runtime.NATIVE;
                if (req.fexOptIn())
                    warnings.add("ARM64 native needs no translation; FEX opt-in ignored.");
            }
            case X86_32 -> {
                runtime = Runtime.BOX86;
                if (req.fexOptIn())
                    warnings.add("32-bit x86 uses Box86 here; FEX opt-in ignored.");
            }
            case X86_64 -> {
                if (weak) {
                    runtime = Runtime.BOX64;
                    warnings.add("FEX on a weak-tier device is NOT VERIFIED yet; "
                            + "Box64 is used on the Linux surface here.");
                } else if (req.kind() == Kind.GAME) {
                    runtime = Runtime.FEX;
                } else if (req.fexOptIn()) {
                    runtime = Runtime.FEX;
                    warnings.add("FEX for a Linux program is opt-in only; "
                            + "Box64 is the program-surface default.");
                } else {
                    runtime = Runtime.BOX64;
                }
            }
            default -> throw new IllegalStateException("unreachable: " + req.arch());
        }

        boolean proot = req.needsDistroRootfs();
        if (proot)
            warnings.add("proot rootfs: ptrace-based, slower file I/O, and not a sandbox; "
                    + "only run programs/games you trust.");
        if (surface == Surface.GAMES)
            warnings.add("Game surface: single fullscreen app, separate from the "
                    + "Linux program desktop and its files.");

        int maxWidth, maxHeight, fpsCap;
        if (surface == Surface.PROGRAMS) {
            maxWidth = weak ? 1280 : 1920;
            maxHeight = weak ? 800 : 1080;
            fpsCap = 0; // programs are not frame-capped
        } else if (weak) {
            maxWidth = 960; maxHeight = 544; fpsCap = 30;
        } else {
            maxWidth = Preset.LINUX_LIGHT.width();
            maxHeight = Preset.LINUX_LIGHT.height();
            fpsCap = Preset.LINUX_LIGHT.fpsCap();
        }

        return new Plan(true, surface, session, runtime, proot,
                storageRoot(surface, req.id()), cacheRoot(surface, req.id()),
                maxWidth, maxHeight, fpsCap, warnings, null);
    }

    private static Plan refuse(Surface surface, Session session, String reason) {
        return new Plan(false, surface, session, null, false, null, null,
                0, 0, 0, List.of(), reason);
    }

    private static void requireValidId(String id) {
        if (id == null || !ID_PATTERN.matcher(id).matches() || id.contains(".."))
            throw new IllegalArgumentException("Invalid Linux entry id: " + id);
    }
}
