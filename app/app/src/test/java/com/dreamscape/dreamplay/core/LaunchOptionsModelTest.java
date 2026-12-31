package com.dreamscape.dreamplay.core;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.dreamscape.dreamplay.core.LaunchOptionsModel.CheckReport;
import com.dreamscape.dreamplay.core.LaunchOptionsModel.EnvClass;
import com.dreamscape.dreamplay.core.LaunchOptionsModel.ExportResult;
import com.dreamscape.dreamplay.core.LaunchOptionsModel.ImportPreview;
import com.dreamscape.dreamplay.core.LaunchOptionsModel.ImportResult;
import com.dreamscape.dreamplay.core.LaunchOptionsModel.LaunchFacts;
import com.dreamscape.dreamplay.core.LaunchOptionsModel.LaunchOptions;
import com.dreamscape.dreamplay.core.LaunchOptionsModel.Mode;
import com.dreamscape.dreamplay.core.LaunchOptionsModel.PerGameStore;
import com.dreamscape.dreamplay.core.LaunchOptionsModel.Preset;
import com.dreamscape.dreamplay.core.LaunchOptionsModel.Validation;
import com.dreamscape.dreamplay.core.LaunchOptionsModel.WorkDir;

/** Planted-check harness: known-bad inputs must be rejected, per category. */
public final class LaunchOptionsModelTest {

    private static int passed = 0;
    private static int failed = 0;
    private static int plantedRejected = 0;
    private static int plantedTotal = 0;

    private static final String GAME = "/games/space-quest";
    private static final String CONTAINER = "/containers/wine-main";

    public static void main(String[] args) {
        presetsAndModes();
        argvSafety();
        envSafety();
        workDirSafety();
        preLaunchChecks();
        perGameStore();
        importExport();
        structuralChecks();
        System.out.println("checks passed=" + passed + " failed=" + failed
                + " planted_rejected=" + plantedRejected + "/" + plantedTotal);
        if (failed > 0 || plantedRejected != plantedTotal) {
            System.out.println("RESULT FAIL");
            System.exit(1);
        }
        System.out.println("RESULT PASS");
    }

    private static void check(String name, boolean cond) {
        if (cond) { passed++; } else { failed++; System.out.println("FAIL " + name); }
    }

    /** A planted bad input: the gate must reject it, proving the gate can fail. */
    private static void planted(String name, boolean rejected) {
        plantedTotal++;
        if (rejected) { plantedRejected++; passed++; }
        else { failed++; System.out.println("FAIL planted-not-rejected " + name); }
    }

    private static LaunchOptions custom(List<String> args, Map<String, String> env, WorkDir wd) {
        return new LaunchOptions(Preset.CUSTOM, args, env, wd);
    }

    private static boolean valid(LaunchOptions o, Mode m, boolean confirmed) {
        return LaunchOptionsModel.validate(o, m, confirmed, GAME, CONTAINER).isValid();
    }

    private static void presetsAndModes() {
        for (Preset p : new Preset[]{Preset.DEFAULT, Preset.SAFE, Preset.PERFORMANCE}) {
            check("preset valid in Simple " + p,
                    valid(LaunchOptionsModel.presetOptions(p), Mode.SIMPLE, false));
        }
        boolean threw = false;
        try { LaunchOptionsModel.presetOptions(Preset.CUSTOM); }
        catch (IllegalArgumentException e) { threw = true; }
        check("CUSTOM is not a selectable preset", threw);

        PerGameStore store = new PerGameStore();
        check("Simple selects SAFE preset",
                store.selectPreset("game-a", Preset.SAFE, Mode.SIMPLE).isValid());
        check("stored preset is SAFE", store.get("game-a").preset() == Preset.SAFE);
        LaunchOptions c = custom(List.of("-windowed"), Map.of(), WorkDir.game());
        planted("Simple custom edit forbidden",
                !store.editCustom("game-a", c, Mode.SIMPLE, false, GAME, CONTAINER).isValid());
        check("store unchanged after Simple custom attempt",
                store.get("game-a").preset() == Preset.SAFE);
        check("Pro custom edit ok",
                store.editCustom("game-a", c, Mode.PRO, false, GAME, CONTAINER).isValid());
        check("stored custom args", store.get("game-a").arguments().equals(List.of("-windowed")));
    }

    private static void argvSafety() {
        List<String> good = List.of("-windowed", "-width=1920", "+map", "de_dust2",
                "--", "path/to/file.cfg", "name with space", "-novid");
        check("legitimate argv accepted", valid(custom(good, Map.of(), WorkDir.game()), Mode.PRO, false));

        String[] injections = {
                "; rm -rf /", "$(id)", "`id`", "a && b", "a|b", ">file", "<file",
                "a\nb", "${HOME}", "*", "a'b", "\"x\"", "a\\b", "(sub)", "~root",
                "a;b", "x>y", "arg?", "a#b", "a!b", "[abc]", "{a,b}", "a\rb", "a\0b",
        };
        for (String inj : injections) {
            planted("shell injection arg " + inj.replace("\n", "\\n").replace("\r", "\\r").replace("\0", "\\0"),
                    !valid(custom(List.of(inj), Map.of(), WorkDir.game()), Mode.PRO, true));
        }
        planted("empty arg", !valid(custom(List.of(""), Map.of(), WorkDir.game()), Mode.PRO, false));
        planted("edge-whitespace arg",
                !valid(custom(List.of(" -windowed"), Map.of(), WorkDir.game()), Mode.PRO, false));

        List<String> many = new ArrayList<>();
        for (int i = 0; i < LaunchOptionsModel.MAX_ARGS + 1; i++) many.add("-a" + i);
        planted("too many args", !valid(custom(many, Map.of(), WorkDir.game()), Mode.PRO, false));
        planted("arg too long", !valid(custom(
                List.of("-" + "x".repeat(LaunchOptionsModel.MAX_ARG_LENGTH)),
                Map.of(), WorkDir.game()), Mode.PRO, false));
        List<String> bulky = new ArrayList<>();
        for (int i = 0; i < 9; i++) bulky.add("-" + "y".repeat(500));
        planted("args total too long", !valid(custom(bulky, Map.of(), WorkDir.game()), Mode.PRO, false));

        // argv export is a defensive-copy array; stored list is unmodifiable
        LaunchOptions o = custom(new ArrayList<>(List.of("-a", "-b")), Map.of(), WorkDir.game());
        String[] argv = o.argv();
        argv[0] = "mutated";
        check("argv() is a defensive copy", o.arguments().get(0).equals("-a"));
        boolean unmodifiable = false;
        try { o.arguments().add("-c"); } catch (UnsupportedOperationException e) { unmodifiable = true; }
        check("arguments list unmodifiable", unmodifiable);
    }

    private static void envSafety() {
        check("allowlisted env ok", valid(custom(List.of(),
                Map.of("DXVK_HUD", "fps", "WINEFSYNC", "1", "LANG", "en_US.UTF-8"),
                WorkDir.game()), Mode.SIMPLE, false));
        check("classify LD_PRELOAD dangerous",
                LaunchOptionsModel.classifyEnvKey("LD_PRELOAD") == EnvClass.DANGEROUS);
        check("classify DYLD_INSERT_LIBRARIES dangerous",
                LaunchOptionsModel.classifyEnvKey("DYLD_INSERT_LIBRARIES") == EnvClass.DANGEROUS);
        check("classify DXVK_HUD allowed",
                LaunchOptionsModel.classifyEnvKey("DXVK_HUD") == EnvClass.ALLOWED);
        check("classify random key unknown",
                LaunchOptionsModel.classifyEnvKey("TOTALLY_MADE_UP") == EnvClass.UNKNOWN);

        String[] dangerous = {"LD_PRELOAD", "LD_LIBRARY_PATH", "DYLD_INSERT_LIBRARIES",
                "PATH", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "NODE_OPTIONS",
                "PYTHONSTARTUP", "WINEPREFIX", "BASH_ENV", "IFS"};
        for (String key : dangerous) {
            LaunchOptions o = custom(List.of(), Map.of(key, "x"), WorkDir.game());
            planted("dangerous env denied in Simple " + key, !valid(o, Mode.SIMPLE, true));
            planted("dangerous env unconfirmed in Pro " + key, !valid(o, Mode.PRO, false));
        }
        LaunchOptions ld = custom(List.of(), Map.of("LD_PRELOAD", "/tmp/x.so"), WorkDir.game());
        Validation confirmed = LaunchOptionsModel.validate(ld, Mode.PRO, true, GAME, CONTAINER);
        check("dangerous env Pro+explicit confirm allowed with warning",
                confirmed.isValid() && confirmed.warnings().stream()
                        .anyMatch(w -> w.startsWith("ENV_DANGEROUS_CONFIRMED")));

        planted("unknown env key denied even Pro+confirm", !valid(custom(List.of(),
                Map.of("TOTALLY_MADE_UP", "1"), WorkDir.game()), Mode.PRO, true));
        planted("lowercase env key denied", !valid(custom(List.of(),
                Map.of("dxvk_hud", "1"), WorkDir.game()), Mode.PRO, true));
        String[] badValues = {"1;id", "$(id)", "a|b", "a b", "a\nb", "`id`", "a&b", ""};
        for (String v : badValues) {
            planted("unsafe env value [" + v.replace("\n", "\\n") + "]", !valid(custom(List.of(),
                    Map.of("DXVK_HUD", v), WorkDir.game()), Mode.PRO, true));
        }
        Map<String, String> manyEnv = new LinkedHashMap<>();
        for (int i = 0; i < LaunchOptionsModel.MAX_ENV_ENTRIES + 1; i++) {
            manyEnv.put("DXVK_HUD", "1"); // duplicates collapse; use distinct unknown keys instead
            manyEnv.put("K" + i, "1");
        }
        planted("too many env entries", !valid(custom(List.of(), manyEnv, WorkDir.game()), Mode.PRO, true));
    }

    private static void workDirSafety() {
        check("resolve game dir", GAME.equals(LaunchOptionsModel.resolveWorkDir(
                custom(List.of(), Map.of(), WorkDir.game()), GAME, CONTAINER)));
        check("resolve container dir", CONTAINER.equals(LaunchOptionsModel.resolveWorkDir(
                custom(List.of(), Map.of(), WorkDir.container()), GAME, CONTAINER)));
        check("resolve game subdir", (GAME + "/saves/slot1").equals(
                LaunchOptionsModel.resolveWorkDir(
                        custom(List.of(), Map.of(), WorkDir.gameSubdir("saves/slot1")),
                        GAME, CONTAINER)));
        check("resolve container subdir", (CONTAINER + "/drive_c").equals(
                LaunchOptionsModel.resolveWorkDir(
                        custom(List.of(), Map.of(), WorkDir.containerSubdir("drive_c")),
                        GAME, CONTAINER)));

        String[] traversals = {"../escape", "a/../../x", "/etc", "a\\b", "C:/x", "~/x",
                "a//b", "a/./b", "", "..", "a/..", "a b", "a;b", "a:b"};
        for (String t : traversals) {
            LaunchOptions o = custom(List.of(), Map.of(), WorkDir.gameSubdir(t));
            planted("workdir traversal/unsafe [" + t + "]",
                    !valid(o, Mode.PRO, true)
                            && LaunchOptionsModel.resolveWorkDir(o, GAME, CONTAINER) == null);
        }
        LaunchOptions ok = custom(List.of(), Map.of(), WorkDir.game());
        planted("root base too broad",
                !LaunchOptionsModel.validate(ok, Mode.PRO, false, "/", CONTAINER).isValid());
        planted("relative base rejected",
                !LaunchOptionsModel.validate(ok, Mode.PRO, false, "games/foo", CONTAINER).isValid());
        planted("base with traversal rejected",
                !LaunchOptionsModel.validate(ok, Mode.PRO, false, "/games/../etc", CONTAINER).isValid());
        planted("subdir on plain GAME kind rejected", !valid(
                custom(List.of(), Map.of(), new WorkDir(LaunchOptionsModel.WorkDirKind.GAME, "x")),
                Mode.PRO, true));
    }

    private static void preLaunchChecks() {
        LaunchOptions o = LaunchOptionsModel.presetOptions(Preset.PERFORMANCE);
        LaunchFacts allGood = new LaunchFacts(true, true, true, true, true,
                10L * 1024 * 1024 * 1024);
        CheckReport r = LaunchOptionsModel.preLaunchCheck(o, Mode.SIMPLE, false, GAME, CONTAINER, allGood);
        check("pre-launch all-good can launch", r.canLaunch() && GAME.equals(r.resolvedWorkDir()));

        boolean[][] factCases = {
                {false, true, true, true, true}, {true, false, true, true, true},
                {true, true, false, true, true}, {true, true, true, false, true},
                {true, true, true, true, false},
        };
        String[] names = {"executable", "gameDir", "container", "workDir", "runtime"};
        for (int i = 0; i < factCases.length; i++) {
            boolean[] f = factCases[i];
            CheckReport bad = LaunchOptionsModel.preLaunchCheck(o, Mode.SIMPLE, false, GAME, CONTAINER,
                    new LaunchFacts(f[0], f[1], f[2], f[3], f[4], allGood.freeDiskBytes()));
            planted("pre-launch missing " + names[i] + " blocks", !bad.canLaunch());
        }
        planted("pre-launch low disk blocks", !LaunchOptionsModel.preLaunchCheck(
                o, Mode.SIMPLE, false, GAME, CONTAINER,
                new LaunchFacts(true, true, true, true, true, 1024)).canLaunch());
        CheckReport unknownDisk = LaunchOptionsModel.preLaunchCheck(o, Mode.SIMPLE, false, GAME, CONTAINER,
                new LaunchFacts(true, true, true, true, true, -1));
        check("pre-launch unknown disk warns but launches",
                unknownDisk.canLaunch() && unknownDisk.warnings().contains("DISK_SPACE_UNKNOWN"));
        LaunchOptions evil = custom(List.of(";id"), Map.of(), WorkDir.game());
        planted("pre-launch invalid options block", !LaunchOptionsModel.preLaunchCheck(
                evil, Mode.PRO, true, GAME, CONTAINER, allGood).canLaunch());
        planted("pre-launch null facts block", !LaunchOptionsModel.preLaunchCheck(
                o, Mode.SIMPLE, false, GAME, CONTAINER, null).canLaunch());
    }

    private static void perGameStore() {
        PerGameStore store = new PerGameStore();
        check("unknown game gets DEFAULT", store.get("nope").preset() == Preset.DEFAULT);
        store.selectPreset("game-a", Preset.SAFE, Mode.SIMPLE);
        store.selectPreset("game-b", Preset.PERFORMANCE, Mode.SIMPLE);
        check("per-game isolation", store.get("game-a").preset() == Preset.SAFE
                && store.get("game-b").preset() == Preset.PERFORMANCE);
        check("gameIds sorted", store.gameIds().equals(List.of("game-a", "game-b")));
        planted("invalid game id rejected",
                !store.selectPreset("../evil", Preset.SAFE, Mode.SIMPLE).isValid());
        planted("game id with slash rejected",
                !store.selectPreset("a/b", Preset.SAFE, Mode.SIMPLE).isValid());
        check("remove works", store.remove("game-a") && !store.has("game-a"));
        check("removed game back to DEFAULT", store.get("game-a").preset() == Preset.DEFAULT);
    }

    private static void importExport() {
        LaunchOptions o = custom(List.of("-windowed", "-width=1920"),
                Map.of("DXVK_HUD", "fps", "WINEFSYNC", "1"), WorkDir.gameSubdir("saves"));
        ExportResult exp = LaunchOptionsModel.exportOptions("game-a", o, Mode.PRO, false, GAME, CONTAINER);
        check("export ok", exp.text() != null && exp.validation().isValid());
        check("export header v1", exp.text() != null
                && exp.text().startsWith("DREAMPLAY-LAUNCH-OPTIONS 1\n"));

        PerGameStore store = new PerGameStore();
        store.selectPreset("game-a", Preset.SAFE, Mode.SIMPLE);
        ImportResult imp = LaunchOptionsModel.importOptions(exp.text());
        check("import ok", imp.ok());
        check("import preview not applied", imp.preview() != null && !imp.preview().applied());
        check("import never auto-applies (store untouched)",
                store.get("game-a").preset() == Preset.SAFE);
        check("roundtrip options equal", imp.preview() != null && imp.preview().options().equals(o));
        planted("apply custom import in Simple forbidden",
                !store.applyImported(imp.preview(), Mode.SIMPLE, false, GAME, CONTAINER).isValid());
        check("store still untouched after refused apply",
                store.get("game-a").preset() == Preset.SAFE);
        check("explicit Pro apply works",
                store.applyImported(imp.preview(), Mode.PRO, false, GAME, CONTAINER).isValid());
        check("applied options stored", store.get("game-a").equals(o));

        // preset export/import roundtrip, Simple-applyable
        ExportResult presetExp = LaunchOptionsModel.exportOptions("game-b",
                LaunchOptionsModel.presetOptions(Preset.PERFORMANCE), Mode.SIMPLE, false, GAME, CONTAINER);
        ImportResult presetImp = LaunchOptionsModel.importOptions(presetExp.text());
        check("preset import ok", presetImp.ok());
        check("preset import Simple-applyable",
                store.applyImported(presetImp.preview(), Mode.SIMPLE, false, GAME, CONTAINER).isValid());

        // dangerous env: import previews with warning; apply gates decide
        LaunchOptions dangerous = custom(List.of(), Map.of("LD_PRELOAD", "/tmp/x.so"), WorkDir.game());
        ExportResult dExp = LaunchOptionsModel.exportOptions("game-c", dangerous, Mode.PRO, true, GAME, CONTAINER);
        ImportResult dImp = LaunchOptionsModel.importOptions(dExp.text());
        check("dangerous import previews with warning", dImp.ok()
                && dImp.preview().warnings().contains("IMPORT_HAS_DANGEROUS_ENV"));
        planted("dangerous apply Simple denied",
                !store.applyImported(dImp.preview(), Mode.SIMPLE, true, GAME, CONTAINER).isValid());
        planted("dangerous apply Pro unconfirmed denied",
                !store.applyImported(dImp.preview(), Mode.PRO, false, GAME, CONTAINER).isValid());
        check("dangerous apply Pro confirmed ok",
                store.applyImported(dImp.preview(), Mode.PRO, true, GAME, CONTAINER).isValid());

        // planted import refusals
        String good = exp.text();
        planted("unknown version 2 refused", !LaunchOptionsModel.importOptions(
                good.replace("DREAMPLAY-LAUNCH-OPTIONS 1", "DREAMPLAY-LAUNCH-OPTIONS 2")).ok());
        planted("unknown version 99 refused", !LaunchOptionsModel.importOptions(
                good.replace("DREAMPLAY-LAUNCH-OPTIONS 1", "DREAMPLAY-LAUNCH-OPTIONS 99")).ok());
        planted("bad header refused", !LaunchOptionsModel.importOptions(
                good.replace("DREAMPLAY-LAUNCH-OPTIONS 1", "HELLO 1")).ok());
        planted("unknown key refused", !LaunchOptionsModel.importOptions(
                good.replace("end\n", "script=rm -rf /\nend\n")).ok());
        planted("duplicate game refused", !LaunchOptionsModel.importOptions(
                good.replace("preset=", "game=other\npreset=")).ok());
        planted("missing end refused", !LaunchOptionsModel.importOptions(
                good.replace("end\n", "")).ok());
        planted("trailing content refused", !LaunchOptionsModel.importOptions(
                good + "arg=-late\n").ok());
        planted("shell arg in import refused", !LaunchOptionsModel.importOptions(
                good.replace("arg=-windowed", "arg=;id")).ok());
        planted("unknown env in import refused", !LaunchOptionsModel.importOptions(
                good.replace("env=DXVK_HUD=fps", "env=MADE_UP=1")).ok());
        planted("traversal workdir in import refused", !LaunchOptionsModel.importOptions(
                good.replace("workdir=GAME_SUBDIR:saves", "workdir=GAME_SUBDIR:../escape")).ok());
        planted("preset smuggling refused", !LaunchOptionsModel.importOptions(
                presetExp.text().replace("end\n", "arg=-smuggled\nend\n")).ok());
        planted("oversize import refused", !LaunchOptionsModel.importOptions(
                good + "arg=" + "x".repeat(LaunchOptionsModel.MAX_IMPORT_LENGTH)).ok());
        StringBuilder manyArgs = new StringBuilder(
                "DREAMPLAY-LAUNCH-OPTIONS 1\ngame=g1\npreset=CUSTOM\nworkdir=GAME\n");
        for (int i = 0; i < LaunchOptionsModel.MAX_ARGS + 1; i++) manyArgs.append("arg=-a").append(i).append('\n');
        manyArgs.append("end\n");
        planted("too many args in import refused",
                !LaunchOptionsModel.importOptions(manyArgs.toString()).ok());
        planted("empty import refused", !LaunchOptionsModel.importOptions("").ok());
        planted("null import refused", !LaunchOptionsModel.importOptions(null).ok());
        planted("export of invalid options refused", LaunchOptionsModel.exportOptions(
                "game-a", custom(List.of(";id"), Map.of(), WorkDir.game()),
                Mode.PRO, true, GAME, CONTAINER).text() == null);
        planted("export dangerous in Simple refused", LaunchOptionsModel.exportOptions(
                "game-a", dangerous, Mode.SIMPLE, true, GAME, CONTAINER).text() == null);

        ImportPreview preview = imp.preview();
        check("preview game id", preview != null && preview.gameId().equals("game-a"));
    }

    private static void structuralChecks() {
        // No API joins arguments into a shell/command string.
        boolean shellMethod = false;
        List<Class<?>> classes = new ArrayList<>();
        classes.add(LaunchOptionsModel.class);
        for (Class<?> c : LaunchOptionsModel.class.getDeclaredClasses()) classes.add(c);
        for (Class<?> c : classes) {
            for (Method m : c.getDeclaredMethods()) {
                String n = m.getName().toLowerCase();
                if (n.contains("shell") || n.contains("commandline") || n.contains("command_line")) {
                    shellMethod = true;
                }
            }
        }
        check("no shell-string API exists", !shellMethod);
        boolean argvReturnsArray = false;
        try {
            argvReturnsArray = LaunchOptions.class.getMethod("argv").getReturnType() == String[].class;
        } catch (NoSuchMethodException e) { argvReturnsArray = false; }
        check("argv() returns String[]", argvReturnsArray);
    }
}
