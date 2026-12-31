package com.dreamscape.dreamplay.diag;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Structured log analysis for Wine/Box64/FEX/DXVK output: per-category
 * counts, first occurrence, redacted evidence, and a ranked root cause.
 * This is the layer above core {@code Diagnostics} (which returns one plain
 * fix per category): GameDoctor and adaptive SmartSetup consume this report.
 *
 * <p>Evidence lines are redacted before they can reach UI, a bug report, or
 * disk: credentials, bearer tokens, e-mail addresses and home paths never
 * survive {@link #redact(String)}. Input is tail-capped so a runaway log
 * cannot exhaust memory.
 */
public final class LogAnalyzer {
    private LogAnalyzer() {}

    public enum Category {
        DISK_FULL(5), OUT_OF_MEMORY(5), MISSING_DLL(4), PERMISSION(4),
        VULKAN(4), SEGFAULT(4), SHADER(3), THERMAL(3), AUDIO(2),
        NETWORK(2), UNKNOWN_FATAL(3);
        final int severity;
        Category(int severity) { this.severity = severity; }
    }

    /** One category found in the log. {@code detail} names e.g. the DLL. */
    public record Finding(Category category, int count, int firstLine,
                          String evidence, String detail) {
        public int severity() { return category.severity; }
        /** Ranking score: severity first, repetition as tie-breaker. */
        int score() { return category.severity * 1000 + Math.min(count, 999); }
    }

    public record Report(List<Finding> findings, int totalLines, int errorLines,
                         boolean inputTruncated) {
        public Report { findings = List.copyOf(findings); }
        /** Highest-ranked finding, or null for a clean log. */
        public Finding rootCause() { return findings.isEmpty() ? null : findings.get(0); }
        public boolean clean() { return findings.isEmpty(); }
    }

    static final int MAX_CHARS = 2_000_000;
    private static final int MAX_EVIDENCE = 240;
    private static final Pattern DLL =
            Pattern.compile("([A-Za-z0-9_.-]+\\.dll)", Pattern.CASE_INSENSITIVE);

    // Order is load-bearing: specific signatures before generic ones, so
    // VK_ERROR_OUT_OF_DEVICE_MEMORY is OUT_OF_MEMORY, not VULKAN, and a
    // missing-DLL line mentioning Vulkan stays MISSING_DLL.
    private static Category classify(String lower) {
        if (has(lower, "no space left on device", "disk full", "not enough space"))
            return Category.DISK_FULL;
        if (has(lower, "out of memory", "out_of_device_memory", "oom-kill",
                "cannot allocate memory", "bad_alloc", "std::bad_alloc"))
            return Category.OUT_OF_MEMORY;
        if ((lower.contains(".dll") && has(lower, "not found", "cannot find",
                "failed to load", "module not found", "err:module:import_dll"))
                || lower.contains("dll not found"))
            return Category.MISSING_DLL;
        if (has(lower, "permission denied", "operation not permitted", "access denied"))
            return Category.PERMISSION;
        if (has(lower, "thermal", "overheating", "temperature too high", "throttl"))
            return Category.THERMAL;
        if (has(lower, "shader compile", "failed to compile shader", "glsl", "spirv",
                "pipeline creation failed"))
            return Category.SHADER;
        if (has(lower, "vk_error", "vulkan", "vkcreateinstance", "no vulkan",
                "failed to create vulkan"))
            return Category.VULKAN;
        if (has(lower, "alsa", "pulseaudio", "audio device", "xaudio", "dsound"))
            return Category.AUDIO;
        if (has(lower, "connection refused", "could not resolve", "network unreachable",
                "login failed", "timed out connecting"))
            return Category.NETWORK;
        if (has(lower, "segmentation fault", "segfault", "sigsegv", "sigbus",
                "access violation", "unhandled exception"))
            return Category.SEGFAULT;
        if (has(lower, "fatal", "abort", "core dumped"))
            return Category.UNKNOWN_FATAL;
        return null;
    }

    private static boolean has(String s, String... needles) {
        for (String n : needles) if (s.contains(n)) return true;
        return false;
    }

    public static Report analyze(String logText) {
        if (logText == null || logText.isBlank())
            return new Report(List.of(), 0, 0, false);
        boolean truncated = logText.length() > MAX_CHARS;
        String log = truncated ? logText.substring(logText.length() - MAX_CHARS) : logText;
        String[] lines = log.split("\\R", -1);

        Map<Category, Integer> counts = new EnumMap<>(Category.class);
        Map<Category, Finding> first = new EnumMap<>(Category.class);
        int errorLines = 0;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.isBlank()) continue;
            Category c = classify(line.toLowerCase(Locale.ROOT));
            if (c == null) continue;
            errorLines++;
            counts.merge(c, 1, Integer::sum);
            if (!first.containsKey(c)) {
                String detail = "";
                if (c == Category.MISSING_DLL) {
                    Matcher m = DLL.matcher(line);
                    if (m.find()) detail = m.group(1).toLowerCase(Locale.ROOT);
                }
                first.put(c, new Finding(c, 0, i + 1, evidence(line), detail));
            }
        }
        List<Finding> findings = new ArrayList<>();
        for (Map.Entry<Category, Finding> e : first.entrySet()) {
            Finding f = e.getValue();
            findings.add(new Finding(f.category(), counts.get(e.getKey()),
                    f.firstLine(), f.evidence(), f.detail()));
        }
        findings.sort(Comparator.comparingInt(Finding::score).reversed()
                .thenComparingInt(Finding::firstLine));
        return new Report(findings, lines.length, errorLines, truncated);
    }

    private static String evidence(String line) {
        String r = redact(line.strip());
        return r.length() > MAX_EVIDENCE ? r.substring(0, MAX_EVIDENCE) + "…" : r;
    }

    private static final Pattern[] SECRETS = {
        Pattern.compile("(?i)(password|passwd|token|api[_-]?key|secret|authorization)\\s*[:=]\\s*\\S+"),
        Pattern.compile("(?i)bearer\\s+[A-Za-z0-9._~+/=-]+"),
        Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"),
        Pattern.compile("(/home/|/data/data/|/storage/emulated/0/)[^\\s:\"']*"),
        Pattern.compile("(?i)([?&](?:key|token|sig|signature)=)[^&\\s]+"),
    };

    /** Strip credentials, e-mails and private paths from a log line. */
    public static String redact(String line) {
        if (line == null) return "";
        String out = line;
        out = SECRETS[0].matcher(out).replaceAll("$1=<redacted>");
        out = SECRETS[1].matcher(out).replaceAll("Bearer <redacted>");
        out = SECRETS[2].matcher(out).replaceAll("<email>");
        out = SECRETS[3].matcher(out).replaceAll("<path>");
        out = SECRETS[4].matcher(out).replaceAll("$1<redacted>");
        return out;
    }
}
