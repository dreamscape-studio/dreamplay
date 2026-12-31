package com.dreamscape.dreamplay.core;
import java.util.*;

/**
 * DreamPlay offline help / first-aid troubleshooting tree (staging JVM model).
 * Pure Java: no Android APIs, no network, no credentials, no file I/O.
 * Session answers live only in memory on the device; nothing is sent or stored.
 */
public final class TroubleshootTree {
    public enum Category { WONT_START, BLACK_SCREEN, NO_SOUND, CONTROLLER, SLOW, SAVE_NOT_FOUND }
    public enum Mode { SIMPLE, PRO }

    /** Hard cap on root-to-terminal edges; Simple paths stay short by construction. */
    public static final int MAX_DEPTH = 6;
    public static final int SIMPLE_MAX_DEPTH = 4;

    public record Option(String labelSimple, String labelPro, String nextId) {
        public Option {
            Objects.requireNonNull(labelSimple); Objects.requireNonNull(nextId);
            if (labelPro == null || labelPro.isBlank()) labelPro = labelSimple;
        }
    }
    /** One action step. Destructive steps are banned by validation. */
    public record Step(String textSimple, String textPro, boolean reversible, boolean destructive) {
        public Step {
            Objects.requireNonNull(textSimple);
            if (textPro == null || textPro.isBlank()) textPro = textSimple;
        }
        public static Step rev(String s, String p) { return new Step(s, p, true, false); }
        public static Step rev(String s) { return new Step(s, s, true, false); }
    }

    public record Node(String id, Category category, String questionSimple, String questionPro,
                       String detailPro, String logHint, List<Option> options,
                       String terminalTitle, List<Step> steps, String rollback) {
        public Node {
            Objects.requireNonNull(id);
            options = options == null ? List.of() : List.copyOf(options);
            steps = steps == null ? List.of() : List.copyOf(steps);
        }
        public boolean isTerminal() { return terminalTitle != null; }
        public static Node question(String id, Category c, String qS, String qP, String detail,
                                    String log, List<Option> opts) {
            return new Node(id, c, qS, qP, detail, log, opts, null, List.of(), null);
        }
        public static Node terminal(String id, Category c, String title, String detail, String log,
                                    List<Step> steps, String rollback) {
            return new Node(id, c, null, null, detail, log, List.of(), title, steps, rollback);
        }
    }

    private final Map<String, Node> nodes;
    private final String rootId;

    public TroubleshootTree(Map<String, Node> nodes, String rootId) {
        this.nodes = Collections.unmodifiableMap(new LinkedHashMap<>(nodes));
        this.rootId = rootId;
    }
    public Map<String, Node> nodes() { return nodes; }
    public String rootId() { return rootId; }
    public Node node(String id) { return nodes.get(id); }

    private static final String[] BANNED = {
        "delete save", "delete the save", "delete your save", "delete container",
        "remove container", "delete the container", "disable security",
        "disable antivirus", "turn off security", "factory reset", "format the",
        "wipe ", "erase save", "uninstall the game"
    };

    /** Validation errors; empty list means valid. Never throws on bad trees. */
    public List<String> validate() {
        List<String> err = new ArrayList<>();
        if (!nodes.containsKey(rootId)) { err.add("missing-root:" + rootId); return err; }
        for (Node n : nodes.values()) {
            if (n.isTerminal()) {
                if (!n.options().isEmpty()) err.add("terminal-has-options:" + n.id());
                if (n.steps().isEmpty()) err.add("terminal-no-steps:" + n.id());
                if (n.rollback() == null || n.rollback().isBlank())
                    err.add("terminal-no-rollback:" + n.id());
                if (!n.steps().isEmpty() && !n.steps().get(0).reversible())
                    err.add("terminal-first-step-not-reversible:" + n.id());
                for (Step s : n.steps()) {
                    if (s.destructive()) err.add("terminal-destructive-step:" + n.id());
                    String t = (s.textSimple() + " " + s.textPro()).toLowerCase(Locale.ROOT);
                    for (String b : BANNED) if (t.contains(b))
                        err.add("terminal-unsafe-text:" + n.id() + ":" + b.trim());
                }
                if (n.rollback() != null) {
                    String t = n.rollback().toLowerCase(Locale.ROOT);
                    for (String b : BANNED) if (t.contains(b))
                        err.add("terminal-unsafe-rollback:" + n.id() + ":" + b.trim());
                }
            } else {
                if (n.questionSimple() == null || n.questionSimple().isBlank())
                    err.add("question-blank:" + n.id());
                if (n.options().size() < 2) err.add("question-too-few-options:" + n.id());
                for (Option o : n.options())
                    if (!nodes.containsKey(o.nextId()))
                        err.add("unknown-next:" + n.id() + "->" + o.nextId());
            }
        }
        // Reachability + cycle detection + depth (iterative DFS with colours).
        Map<String, Integer> colour = new HashMap<>(); // 1=in-stack 2=done
        Set<String> reachable = new HashSet<>();
        Deque<Object[]> stack = new ArrayDeque<>();
        stack.push(new Object[]{rootId, 0, 0}); // id, depth, phase 0=enter 1=exit
        int maxDepth = 0;
        while (!stack.isEmpty()) {
            Object[] f = stack.pop();
            String id = (String) f[0]; int depth = (Integer) f[1]; int phase = (Integer) f[2];
            Node n = nodes.get(id);
            if (n == null) continue;
            if (phase == 1) { colour.put(id, 2); continue; }
            if (colour.getOrDefault(id, 0) == 1) { err.add("cycle-at:" + id); continue; }
            if (colour.getOrDefault(id, 0) == 2) { reachable.add(id); continue; }
            colour.put(id, 1); reachable.add(id);
            maxDepth = Math.max(maxDepth, depth);
            if (depth > MAX_DEPTH) err.add("depth-cap-exceeded:" + id + ":" + depth);
            stack.push(new Object[]{id, depth, 1});
            for (Option o : n.options())
                if (nodes.containsKey(o.nextId()))
                    stack.push(new Object[]{o.nextId(), depth + 1, 0});
        }
        for (Node n : nodes.values()) {
            if (!reachable.contains(n.id()))
                err.add((n.isTerminal() ? "unreachable-terminal:" : "unreachable-node:") + n.id());
        }
        // Category coverage at root.
        Node root = nodes.get(rootId);
        Set<Category> covered = EnumSet.noneOf(Category.class);
        for (Option o : root.options()) {
            Node t = nodes.get(o.nextId());
            if (t != null && t.category() != null) covered.add(t.category());
        }
        for (Category c : Category.values())
            if (!covered.contains(c)) err.add("category-not-covered:" + c);
        return err;
    }

    public int maxDepth() {
        int best = 0; Deque<Object[]> s = new ArrayDeque<>();
        s.push(new Object[]{rootId, 0}); Set<String> seen = new HashSet<>();
        while (!s.isEmpty()) {
            Object[] f = s.pop(); String id = (String) f[0]; int d = (Integer) f[1];
            Node n = nodes.get(id); if (n == null) continue;
            best = Math.max(best, d);
            if (!seen.add(id + "@" + d)) continue;
            for (Option o : n.options()) s.push(new Object[]{o.nextId(), d + 1});
        }
        return best;
    }

    /** Render a node. SIMPLE: plain language only. PRO: + detail and log hint. */
    public String render(Node n, Mode mode) {
        StringBuilder b = new StringBuilder();
        if (n.isTerminal()) {
            b.append(n.terminalTitle()).append('\n');
            int i = 1;
            for (Step s : n.steps())
                b.append(i++).append(". ").append(mode == Mode.PRO ? s.textPro() : s.textSimple()).append('\n');
            b.append("If this does not help: ").append(n.rollback()).append('\n');
        } else {
            b.append(mode == Mode.PRO && n.questionPro() != null ? n.questionPro() : n.questionSimple()).append('\n');
            int i = 1;
            for (Option o : n.options())
                b.append(i++).append(") ").append(mode == Mode.PRO ? o.labelPro() : o.labelSimple()).append('\n');
        }
        if (mode == Mode.PRO) {
            if (n.detailPro() != null && !n.detailPro().isBlank())
                b.append("Detail: ").append(n.detailPro()).append('\n');
            if (n.logHint() != null && !n.logHint().isBlank())
                b.append("Log hint: ").append(n.logHint()).append('\n');
        }
        return b.toString();
    }

    /** In-memory session only. Answers never leave the device: no I/O of any kind. */
    public final class Session {
        private final Deque<String> path = new ArrayDeque<>();
        private final List<String> answers = new ArrayList<>();
        private Session() { path.push(rootId); }
        public Node current() { return nodes.get(path.peek()); }
        public boolean atTerminal() { return current().isTerminal(); }
        public List<String> answers() { return List.copyOf(answers); }
        public int depth() { return path.size() - 1; }
        public boolean canGoBack() { return path.size() > 1; }
        public Node answer(int optionIndex) {
            Node cur = current();
            if (cur.isTerminal()) throw new IllegalStateException("already at terminal " + cur.id());
            if (optionIndex < 0 || optionIndex >= cur.options().size())
                throw new IllegalArgumentException("option index out of range: " + optionIndex);
            Option o = cur.options().get(optionIndex);
            answers.add(cur.id() + "=" + o.labelSimple());
            path.push(o.nextId());
            return current();
        }
        public Node answerLabel(String label) {
            Node cur = current();
            for (int i = 0; i < cur.options().size(); i++)
                if (cur.options().get(i).labelSimple().equalsIgnoreCase(label)) return answer(i);
            throw new IllegalArgumentException("no such option: " + label);
        }
        public Node back() {
            if (!canGoBack()) throw new IllegalStateException("already at root");
            path.pop();
            if (!answers.isEmpty()) answers.remove(answers.size() - 1);
            return current();
        }
        public Node restart() {
            path.clear(); answers.clear(); path.push(rootId);
            return current();
        }
        /** Local-only summary for display on this device; caller must not upload it. */
        public String localSummary(Mode mode) {
            return "Answers (on this device only): " + answers + "\n" + render(current(), mode);
        }
    }
    public Session newSession() { return new Session(); }

    // ---- Default tree: root + per category (start Q, mid Q, 3 terminals) = 31 nodes ----
    private record Spec(Category cat, String startS, String startP, String aLabel, String bLabel,
                        String midS, String midP, String b1Label, String b2Label,
                        String log, String tA, List<Step> sA, String rA,
                        String tB1, List<Step> sB1, String rB1,
                        String tB2, List<Step> sB2, String rB2) {}

    private static List<Step> steps(String... pairs) {
        List<Step> out = new ArrayList<>();
        for (int i = 0; i < pairs.length; i += 2) out.add(Step.rev(pairs[i], pairs[i + 1]));
        return out;
    }

    public static TroubleshootTree defaultTree() {
        List<Spec> specs = List.of(
            new Spec(Category.WONT_START,
                "Does anything happen when you tap Play?", "Does the process spawn at all on launch?",
                "Nothing happens", "It opens, then closes",
                "Do you see an error message?", "Is there an exit code or error dialog?",
                "Yes, an error", "No, it just closes",
                "Check the launch log tail for the first error line and exit code.",
                "Try a clean restart of the app",
                steps("Close the game fully, then open it again.", "Force-stop the session, relaunch, note whether a window appears.",
                      "Restart the phone if it still does nothing.", "Reboot clears stuck GPU/driver state; retry once after boot."),
                "Nothing was changed, so there is nothing to undo; your saves and containers are untouched.",
                "Read the error, then check free space",
                steps("Write down the error words exactly.", "Capture the exact error text/code before changing anything.",
                      "Check the phone has free storage space, then try again.", "Verify free space; a full disk blocks shader-cache and temp writes."),
                "Only a note was taken; no settings changed, nothing to undo.",
                "Try the safe graphics setting",
                steps("Turn on Safe graphics in the game settings, then start it.", "Enable the safe/low graphics preset (reversible toggle) and relaunch.",
                      "If it starts, raise one setting at a time.", "Raise settings one at a time to isolate the failing option."),
                "Turn Safe graphics off again to return to your previous settings."),
            new Spec(Category.BLACK_SCREEN,
                "Can you hear the game while the screen is black?", "Is audio rendering while the framebuffer stays black?",
                "Yes, I hear sound", "No sound either",
                "Did it work before on this phone?", "Is this a regression or a first launch?",
                "Yes, it worked before", "No, first try",
                "Look for renderer/GPU init lines and the chosen resolution in the log.",
                "Try windowed / lower resolution",
                steps("Switch the game to a lower resolution, then restart it.", "Lower the render resolution one step (reversible) and relaunch.",
                      "Try windowed mode if the game offers it.", "Windowed mode bypasses some fullscreen swapchain failures."),
                "Set the resolution back to your old value in the same settings screen.",
                "Undo the last change you made",
                steps("Change back the last setting you changed, then restart the game.", "Revert the most recent graphics/setting change only, then relaunch.",
                      "If unsure, use Safe graphics once.", "Safe preset is a reversible baseline to compare against."),
                "Re-apply your setting later one at a time; nothing else was changed.",
                "Start with Safe graphics",
                steps("Turn on Safe graphics, then start the game.", "Enable safe/low preset before first launch completes.",
                      "If picture appears, raise settings slowly.", "Increase one option per launch to find the limit."),
                "Turn Safe graphics off to restore the original settings."),
            new Spec(Category.NO_SOUND,
                "Does sound work in other apps?", "Is system audio working outside the game?",
                "No, silent everywhere", "Yes, only this game",
                "Is the in-game volume turned up?", "Check in-game master/music/SFX sliders.",
                "Volume is up, still silent", "Volume was down / muted",
                "Check the audio backend line (chosen output device, sample rate) in the log.",
                "Check the phone sound first",
                steps("Turn the phone volume up and check silent mode is off.", "Raise media volume, disable silent/DND, test another app.",
                      "Unplug and replug headphones if you use them.", "Reseat the audio route; try speaker vs headphones."),
                "Set volume and silent mode back how you like them; game settings untouched.",
                "Pick the phone speaker as output",
                steps("In game sound settings, choose the phone speaker, then restart the game.", "Select the default/system output device explicitly and relaunch.",
                      "Turn off any sound effects you added, one at a time.", "Disable added audio effects one by one to isolate."),
                "Choose your previous output device again in the same menu.",
                "Turn the game volume up",
                steps("Raise the game master volume, then test.", "Raise master, music and SFX sliders above zero and test.",
                      "Save the settings before closing the game.", "Confirm settings persist after a relaunch."),
                "Lower the volume again any time; nothing else changed."),
            new Spec(Category.CONTROLLER,
                "Does the controller light up or vibrate?", "Does the controller enumerate/power on?",
                "No light at all", "Light is on",
                "Does it work in another app or game?", "Is it visible to the system outside this game?",
                "Yes, works elsewhere", "No, nowhere",
                "Check input log lines for device connect/disconnect and mapping name.",
                "Charge and reconnect the controller",
                steps("Charge the controller, then pair it again in phone Bluetooth settings.", "Charge, then re-pair via system Bluetooth (forget + pair is reversible).",
                      "Try a cable if the controller supports one.", "Wired mode rules out Bluetooth pairing state."),
                "Pairing can be removed again in Bluetooth settings; game data untouched.",
                "Turn on controller support in the game",
                steps("In game settings, turn on controller / gamepad input, then restart the game.", "Enable gamepad input in settings and relaunch so it re-scans devices.",
                      "Press a button on the controller at the title screen.", "Some games only bind the pad after first input."),
                "Turn controller support off again in the same settings if you prefer touch.",
                "Reconnect it to the phone",
                steps("Turn Bluetooth off and on, then reconnect the controller.", "Toggle Bluetooth and reconnect; confirm it shows as connected.",
                      "Restart the phone if it still does not appear.", "Reboot clears stuck Bluetooth stack state."),
                "Disconnect it again in Bluetooth settings any time; nothing else changed."),
            new Spec(Category.SLOW,
                "Is it slow all the time, or only in busy scenes?", "Is frame rate uniformly low or scene-dependent?",
                "Slow all the time", "Only in busy scenes",
                "Does the phone feel hot?", "Thermal throttling suspected?",
                "Yes, hot", "No, cool",
                "Compare frame-time spikes with temperature/throttle lines in the log.",
                "Lower the resolution one step",
                steps("Lower the game resolution one step, then test the same scene.", "Drop render resolution one notch (reversible) and re-test identical scene.",
                      "Turn off shadows or effects one at a time.", "Disable one effect per test to find the costly one."),
                "Raise the resolution back in the same settings screen.",
                "Let the phone cool down",
                steps("Close the game and let the phone cool for a few minutes.", "Pause until the device cools; heat caps performance.",
                      "Play while not charging if it heats up fast.", "Charging adds heat; test unplugged."),
                "Nothing changed in settings; resume whenever you like.",
                "Close other apps, then retry",
                steps("Close other heavy apps, then start the game again.", "Free RAM/CPU by closing background apps, then relaunch.",
                      "Lower effects one at a time if still slow in busy scenes.", "Reduce particle/shadow quality stepwise."),
                "Reopen your apps afterwards; game settings only change if you changed them."),
            new Spec(Category.SAVE_NOT_FOUND,
                "Are you signed in / using the same profile as before?", "Same local profile and container as when the save was made?",
                "Not sure / different profile", "Same profile",
                "Did you move or rename the game folder?", "Was the install/container path changed?",
                "Yes, it was moved", "No, nothing moved",
                "Check the save-path line in the log against where saves actually are.",
                "Switch back to your old profile",
                steps("Switch to the profile you played on before, then look for your save.", "Select the original local profile; saves are per-profile and were not deleted.",
                      "Check each profile once before changing anything else.", "Enumerate profiles read-only first."),
                "Switch profiles back any time; no save was moved or deleted.",
                "Point the game back to the old folder",
                steps("Set the game folder back to where it was, then restart the game.", "Restore the original install/save path setting (reversible) and relaunch.",
                      "Do not move save files by hand until the game sees them again.", "Avoid manual file moves; path restore is safer and reversible."),
                "Set the folder path back again in settings; your saves stay where they are.",
                "Look, do not change: check save list again",
                steps("Restart the game and open the load screen again.", "Relaunch and re-open the load menu; a stale list can hide saves.",
                      "If still missing, note the exact profile and game version for support.", "Record profile name and version locally before seeking help."),
                "Nothing was changed, so nothing to undo; saves and containers untouched.")
        );
        Map<String, Node> m = new LinkedHashMap<>();
        List<Option> rootOpts = new ArrayList<>();
        String[] rootLabels = {"Game won't start", "Black screen", "No sound",
                               "Controller not detected", "Slow performance", "Save not found"};
        for (int i = 0; i < specs.size(); i++) {
            Spec s = specs.get(i);
            String p = s.cat().name().toLowerCase(Locale.ROOT);
            rootOpts.add(new Option(rootLabels[i], rootLabels[i] + " (" + s.cat() + ")", p + "_start"));
            m.put(p + "_start", Node.question(p + "_start", s.cat(), s.startS(), s.startP(),
                    "First-aid branch for " + rootLabels[i] + ".", s.log(),
                    List.of(new Option(s.aLabel(), s.aLabel(), p + "_ta"),
                            new Option(s.bLabel(), s.bLabel(), p + "_mid"))));
            m.put(p + "_mid", Node.question(p + "_mid", s.cat(), s.midS(), s.midP(),
                    "Narrowing question for " + rootLabels[i] + ".", s.log(),
                    List.of(new Option(s.b1Label(), s.b1Label(), p + "_tb1"),
                            new Option(s.b2Label(), s.b2Label(), p + "_tb2"))));
            m.put(p + "_ta", Node.terminal(p + "_ta", s.cat(), s.tA(), "Safe plan; reversible steps first.", s.log(), s.sA(), s.rA()));
            m.put(p + "_tb1", Node.terminal(p + "_tb1", s.cat(), s.tB1(), "Safe plan; reversible steps first.", s.log(), s.sB1(), s.rB1()));
            m.put(p + "_tb2", Node.terminal(p + "_tb2", s.cat(), s.tB2(), "Safe plan; reversible steps first.", s.log(), s.sB2(), s.rB2()));
        }
        m.put("root", Node.question("root", null, "What is wrong?", "Select failure category.",
                "Offline first-aid; answers stay on this device.", "No log needed at root.", rootOpts));
        // Root first for readability of iteration.
        Map<String, Node> ordered = new LinkedHashMap<>();
        ordered.put("root", m.remove("root")); ordered.putAll(m);
        return new TroubleshootTree(ordered, "root");
    }
}
