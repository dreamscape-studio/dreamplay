package com.dreamscape.dreamplay.core;
import java.util.*;
import com.dreamscape.dreamplay.core.TroubleshootTree.*;

public final class TroubleshootTreeTest {
    static int passed = 0, total = 0;
    static void check(String name, boolean ok) {
        total++; if (ok) passed++; else System.out.println("FAIL " + name);
    }
    static Map<String, Node> copy(TroubleshootTree t) { return new LinkedHashMap<>(t.nodes()); }

    public static void main(String[] args) {
        TroubleshootTree t = TroubleshootTree.defaultTree();
        List<String> errs = t.validate();
        check("default-valid " + errs, errs.isEmpty());
        check("node-count-31", t.nodes().size() == 31);
        long terminals = t.nodes().values().stream().filter(Node::isTerminal).count();
        check("terminal-count-18", terminals == 18);
        check("depth-cap", t.maxDepth() <= TroubleshootTree.MAX_DEPTH);
        check("simple-depth", t.maxDepth() <= TroubleshootTree.SIMPLE_MAX_DEPTH);
        check("depth-exact-3", t.maxDepth() == 3);
        // Every category: 3 terminals, each rollback + reversible first step, no destructive.
        for (Category c : Category.values()) {
            List<Node> ts = t.nodes().values().stream()
                .filter(n -> n.isTerminal() && n.category() == c).toList();
            check("cat-terminals-" + c, ts.size() == 3);
            check("cat-safe-" + c, ts.stream().allMatch(n ->
                n.rollback() != null && !n.rollback().isBlank()
                && n.steps().get(0).reversible()
                && n.steps().stream().noneMatch(Step::destructive)));
        }
        // Walk every root branch to a terminal via session API (both sub-branches sampled).
        for (int i = 0; i < 6; i++) {
            var s = t.newSession();
            s.answer(i); s.answer(1); Node end = s.answer(0);
            check("walk-" + i, s.atTerminal() && end.isTerminal() && s.depth() == 3);
            check("answers-recorded-" + i, s.answers().size() == 3);
        }
        // Back / restart.
        var s = t.newSession();
        s.answer(0); s.answer(1);
        check("back", s.back().id().endsWith("_start") && s.answers().size() == 1);
        check("restart", s.restart().id().equals("root") && s.answers().isEmpty() && !s.canGoBack());
        boolean threw = false; try { s.back(); } catch (IllegalStateException e) { threw = true; }
        check("back-at-root-throws", threw);
        threw = false; try { s.answer(99); } catch (IllegalArgumentException e) { threw = true; }
        check("bad-option-throws", threw);
        threw = false; try { s.answerLabel("nope"); } catch (IllegalArgumentException e) { threw = true; }
        check("bad-label-throws", threw);
        var s2 = t.newSession(); s2.answerLabel("No sound"); s2.answer(0);
        check("label-walk-terminal", s2.atTerminal());
        threw = false; try { s2.answer(0); } catch (IllegalStateException e) { threw = true; }
        check("answer-at-terminal-throws", threw);
        // Simple vs Pro rendering.
        Node term = t.node("no_sound_ta");
        String simple = t.render(term, Mode.SIMPLE), pro = t.render(term, Mode.PRO);
        check("simple-no-loghint", !simple.contains("Log hint"));
        check("pro-has-loghint", pro.contains("Log hint") && pro.contains("Detail:"));
        check("simple-has-rollback", simple.contains("If this does not help:"));
        check("pro-differs", !simple.equals(pro));
        check("local-summary", s2.localSummary(Mode.SIMPLE).contains("on this device only"));

        // ---- Planted invalid trees: validator must catch each ----
        // 1 cycle: point a mid option back to its start
        Map<String, Node> m1 = copy(t);
        Node mid = m1.get("slow_mid");
        m1.put("slow_mid", Node.question("slow_mid", Category.SLOW, "q", "q", "d", "l",
            List.of(new Option("loop", "loop", "slow_start"), new Option("ok", "ok", "slow_tb2"))));
        check("planted-cycle", new TroubleshootTree(m1, "root").validate().stream()
            .anyMatch(e -> e.startsWith("cycle-at")));
        // 2 unreachable terminal
        Map<String, Node> m2 = copy(t);
        m2.put("orphan", Node.terminal("orphan", Category.SLOW, "T", "d", "l",
            List.of(Step.rev("restart it")), "undo by restarting again"));
        check("planted-unreachable", new TroubleshootTree(m2, "root").validate()
            .contains("unreachable-terminal:orphan"));
        // 3 missing rollback
        Map<String, Node> m3 = copy(t);
        Node ta = m3.get("slow_ta");
        m3.put("slow_ta", Node.terminal("slow_ta", Category.SLOW, ta.terminalTitle(), "d", "l", ta.steps(), " "));
        check("planted-no-rollback", new TroubleshootTree(m3, "root").validate()
            .contains("terminal-no-rollback:slow_ta"));
        // 4 unsafe terminal text (delete save)
        Map<String, Node> m4 = copy(t);
        m4.put("slow_ta", Node.terminal("slow_ta", Category.SLOW, "Bad", "d", "l",
            List.of(Step.rev("delete save files and retry")), "none"));
        check("planted-unsafe", new TroubleshootTree(m4, "root").validate().stream()
            .anyMatch(e -> e.startsWith("terminal-unsafe-text:slow_ta")));
        // 5 unsafe: disable security in rollback
        Map<String, Node> m5 = copy(t);
        m5.put("slow_ta", Node.terminal("slow_ta", Category.SLOW, "Bad", "d", "l",
            List.of(Step.rev("restart")), "disable security then retry"));
        check("planted-unsafe-rollback", new TroubleshootTree(m5, "root").validate().stream()
            .anyMatch(e -> e.startsWith("terminal-unsafe-rollback:slow_ta")));
        // 6 destructive / non-reversible first step
        Map<String, Node> m6 = copy(t);
        m6.put("slow_ta", Node.terminal("slow_ta", Category.SLOW, "Bad", "d", "l",
            List.of(new Step("erase everything", "erase everything", false, true)), "none"));
        List<String> e6 = new TroubleshootTree(m6, "root").validate();
        check("planted-destructive", e6.contains("terminal-destructive-step:slow_ta")
            && e6.contains("terminal-first-step-not-reversible:slow_ta"));
        // 7 unknown next
        Map<String, Node> m7 = copy(t);
        m7.put("slow_mid", Node.question("slow_mid", Category.SLOW, "q", "q", "d", "l",
            List.of(new Option("x", "x", "ghost"), new Option("y", "y", "slow_tb2"))));
        check("planted-unknown-next", new TroubleshootTree(m7, "root").validate()
            .contains("unknown-next:slow_mid->ghost"));
        // 8 too deep chain (root->...->terminal beyond cap), all categories covered via default root clone
        Map<String, Node> m8 = copy(t);
        String prev = "slow_tb1";
        // Insert chain between slow_mid and slow_tb1: mid -> c1 -> c2 -> c3 -> c4 -> tb1 (depth 8)
        m8.put("slow_mid", Node.question("slow_mid", Category.SLOW, "q", "q", "d", "l",
            List.of(new Option("deep", "deep", "c1"), new Option("y", "y", "slow_tb2"))));
        for (int i = 1; i <= 4; i++) {
            String next = i == 4 ? prev : "c" + (i + 1);
            m8.put("c" + i, Node.question("c" + i, Category.SLOW, "q" + i, "q" + i, "d", "l",
                List.of(new Option("go", "go", next), new Option("alt", "alt", "slow_tb2"))));
        }
        check("planted-too-deep", new TroubleshootTree(m8, "root").validate().stream()
            .anyMatch(e -> e.startsWith("depth-cap-exceeded")));
        // 9 category not covered: drop save branch from root
        Map<String, Node> m9 = copy(t);
        Node root = m9.get("root");
        m9.put("root", Node.question("root", null, "q", "q", "d", "l",
            root.options().subList(0, 5)));
        check("planted-category-missing", new TroubleshootTree(m9, "root").validate()
            .contains("category-not-covered:SAVE_NOT_FOUND"));
        // 10 missing root
        check("planted-missing-root", new TroubleshootTree(copy(t), "nope").validate()
            .contains("missing-root:nope"));

        System.out.println("RESULT " + passed + "/" + total + (passed == total ? " PASS" : " FAIL"));
        if (passed != total) System.exit(1);
    }
}
