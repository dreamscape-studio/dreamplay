package com.dreamscape.dreamplay.core;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * X2 security-fix tests: lane-fuzz M01 (SupplyChain canonicalDigest
 * collision), M05 (manifest name/version newline), M18/M19/M20/M21
 * (plugin NETWORK host = loopback / link-local metadata / private IP /
 * localhost.localdomain), plus boundary-shift variants and regressions
 * for previously valid inputs. Plain main, exits non-zero on failure.
 */
public final class SupplyFixTests {
    private static int passed, failed;
    private static final String H = "a".repeat(64);
    private static final String H2 = "b".repeat(64);

    @FunctionalInterface private interface Body { void run() throws Exception; }

    private static void check(String name, boolean ok) {
        if (ok) { passed++; System.out.println("PASS " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }

    private static void checkReject(String name, Body b) {
        try { b.run(); check(name + " [accepted, expected rejection]", false); }
        catch (IllegalArgumentException e) { check(name, true); }
        catch (Throwable t) {
            System.out.println("     wrong throwable: " + t);
            check(name, false);
        }
    }

    private static SupplyChain.Manifest manifest(String name, String version,
                                                 SupplyChain.Entry... entries) {
        return new SupplyChain.Manifest(name, version, List.of(entries));
    }

    private static WasmPluginPolicy.PluginManifest plugin(List<String> hosts) {
        return new WasmPluginPolicy.PluginManifest("p1", "P", "1",
                Set.of(WasmPluginPolicy.Capability.NETWORK), hosts, 16, 1000, 0, 100);
    }

    public static void main(String[] args) {
        supplyChainTests();
        pluginHostTests();
        System.out.println("----");
        System.out.println("RESULT: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static void supplyChainTests() {
        // M01 planted collision, verbatim from lane-fuzz: under the old
        // "path SP hash SP size LF" encoding these two manifests had the
        // identical canonical string, hence identical digest.
        var two = manifest("n", "v",
                new SupplyChain.Entry("a", H, 1),
                new SupplyChain.Entry("b", H, 2));
        var one = manifest("n", "v",
                new SupplyChain.Entry("a " + H + " 1\nb", H, 2));
        check("M01 planted newline-in-path collision: digests differ",
                !two.canonicalDigest().equals(one.canonicalDigest()));

        // Same class, other boundary shifts the old encoding allowed:
        // name/version split, version/entry split, entry-count, size digits.
        check("name/version boundary shift: digests differ",
                !manifest("ab", "c", new SupplyChain.Entry("a", H, 1)).canonicalDigest()
                        .equals(manifest("a", "bc", new SupplyChain.Entry("a", H, 1))
                                .canonicalDigest()));
        check("space in path vs split entries: digests differ",
                !manifest("n", "v", new SupplyChain.Entry("a b", H, 1)).canonicalDigest()
                        .equals(manifest("n", "v",
                                new SupplyChain.Entry("a", H, 1),
                                new SupplyChain.Entry("b", H, 1)).canonicalDigest()));
        check("size digit boundary (12 vs 1): digests differ",
                !manifest("n", "v", new SupplyChain.Entry("a", H, 12)).canonicalDigest()
                        .equals(manifest("n", "v", new SupplyChain.Entry("a", H, 1))
                                .canonicalDigest()));
        check("hash change changes digest",
                !manifest("n", "v", new SupplyChain.Entry("a", H, 1)).canonicalDigest()
                        .equals(manifest("n", "v", new SupplyChain.Entry("a", H2, 1))
                                .canonicalDigest()));
        check("NFC vs NFD path bytes: digests differ (byte-length prefix)",
                !manifest("n", "v", new SupplyChain.Entry("caf\u00e9.txt", H, 1)).canonicalDigest()
                        .equals(manifest("n", "v", new SupplyChain.Entry("cafe\u0301.txt", H, 1))
                                .canonicalDigest()));
        check("digest is 64 lowercase hex",
                two.canonicalDigest().matches("[0-9a-f]{64}"));

        // M05: display identifiers must not carry control/bidi injection.
        checkReject("M05 manifest name newline rejected",
                () -> manifest("n\nv", "v", new SupplyChain.Entry("a.txt", H, 1)));
        checkReject("manifest version newline rejected",
                () -> manifest("n", "1\u202e", new SupplyChain.Entry("a.txt", H, 1)));
        checkReject("manifest name CR/tab/NUL rejected",
                () -> manifest("n\rv", "v", new SupplyChain.Entry("a.txt", H, 1)));
        checkReject("manifest version bidi-control rejected",
                () -> manifest("n", "1‮", new SupplyChain.Entry("a.txt", H, 1)));

        // Regressions: previously valid manifests still work identically
        // in behaviour (digest value itself is v2 and will differ).
        var m = manifest("dxvk-sarek", "1.1",
                new SupplyChain.Entry("lib/dxvk.so", SupplyChain.sha256Hex(
                        "alpha".getBytes(StandardCharsets.UTF_8)), 5),
                new SupplyChain.Entry("share/config.txt", SupplyChain.sha256Hex(
                        "beta".getBytes(StandardCharsets.UTF_8)), 4));
        var reordered = manifest("dxvk-sarek", "1.1",
                new SupplyChain.Entry("share/config.txt", SupplyChain.sha256Hex(
                        "beta".getBytes(StandardCharsets.UTF_8)), 4),
                new SupplyChain.Entry("lib/dxvk.so", SupplyChain.sha256Hex(
                        "alpha".getBytes(StandardCharsets.UTF_8)), 5));
        check("regression: digest order-independent",
                m.canonicalDigest().equals(reordered.canonicalDigest()));
        check("regression: digest deterministic across calls",
                m.canonicalDigest().equals(m.canonicalDigest()));
        check("regression: verify ok on matching bundle",
                SupplyChain.verify(m, Map.of(
                        "lib/dxvk.so", "alpha".getBytes(StandardCharsets.UTF_8),
                        "share/config.txt", "beta".getBytes(StandardCharsets.UTF_8))).ok());
        check("regression: path with spaces still accepted",
                manifest("n", "v", new SupplyChain.Entry("my file (1).txt", H, 1))
                        .entries().size() == 1);
        checkReject("regression: traversal path still rejected",
                () -> new SupplyChain.Entry("../evil", H, 1));
        checkReject("regression: duplicate path still rejected",
                () -> manifest("n", "v",
                        new SupplyChain.Entry("a.txt", H, 1),
                        new SupplyChain.Entry("a.txt", H, 1)));
    }

    private static void pluginHostTests() {
        // M18/M19/M20/M21 planted, verbatim from lane-fuzz.
        checkReject("M18 loopback 127.0.0.1 rejected", () -> plugin(List.of("127.0.0.1")));
        checkReject("M19 metadata 169.254.169.254 rejected",
                () -> plugin(List.of("169.254.169.254")));
        checkReject("M20 localhost.localdomain rejected",
                () -> plugin(List.of("localhost.localdomain")));
        checkReject("M21 private 192.168.1.1 rejected", () -> plugin(List.of("192.168.1.1")));

        // Same class: every non-public / IP-literal form.
        String[] blocked = {
            "10.0.0.5", "172.16.0.1", "172.31.255.255", "0.0.0.0", "100.64.0.1",
            "198.18.0.1", "224.0.0.1", "255.255.255.255",
            "8.8.8.8",            // public IP literal: hostnames only, by policy
            "127.1", "2130706433.1",
            "0x7f.0.0.1", "0177.0.0.1", "0x7f000001.1",
            "[::1]", "::1", "fe80::1", "fd00::1",
            "localhost", "api.localhost", "foo.localdomain",
            "printer.local", "db.internal", "host.lan", "host.home",
            "host.corp", "host.intranet", "metadata.google.internal",
            "metadata.google.com", "instance-data.compute.internal",
            "*.example.com", "api.example.com:443", "user@api.example.com",
            "api.example.com/path", "api.example.com.", "API.EXAMPLE.COM",
            "api_example.com", "-api.example.com", "api-.example.com",
            "a".repeat(64) + ".example.com",
            ("a.".repeat(130)) + "com",
        };
        for (String host : blocked)
            checkReject("blocked host: " + host, () -> plugin(List.of(host)));

        // One bad host poisons the whole allowlist, even beside a good one.
        checkReject("mixed allowlist with one private IP rejected",
                () -> plugin(List.of("api.example.com", "127.0.0.1")));
        // Hosts are validated even when NETWORK was not requested.
        checkReject("private host rejected without NETWORK capability",
                () -> new WasmPluginPolicy.PluginManifest("p1", "P", "1",
                        Set.of(), List.of("192.168.1.1"), 16, 1000, 0, 100));

        // Regressions: exact public hostnames still accepted.
        String[] allowed = {
            "api.example.com", "example.com", "a.b.co", "cdn-1.example.co.uk",
            "123.example.com", "example123.com", "xn--nxasmq6b.example.com",
            "metadata.example.com", "0x7f.example.com",
        };
        for (String host : allowed) {
            boolean ok;
            try { plugin(List.of(host)); ok = true; }
            catch (IllegalArgumentException e) { ok = false; }
            check("allowed public host: " + host, ok);
        }
        check("regression: NETWORK with exact public host grantable",
                WasmPluginPolicy.evaluate(plugin(List.of("api.example.com")),
                        Set.of(WasmPluginPolicy.Capability.NETWORK))
                        .mayUse(WasmPluginPolicy.Capability.NETWORK));
        checkReject("regression: NETWORK without allowlist still rejected",
                () -> plugin(List.of()));
        check("isAllowedNetworkHost agrees (public true, loopback false, null false)",
                WasmPluginPolicy.isAllowedNetworkHost("api.example.com")
                        && !WasmPluginPolicy.isAllowedNetworkHost("127.0.0.1")
                        && !WasmPluginPolicy.isAllowedNetworkHost(null));
    }
}
