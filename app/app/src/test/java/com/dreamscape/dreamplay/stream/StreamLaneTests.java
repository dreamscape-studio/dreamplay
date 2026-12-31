package com.dreamscape.dreamplay.stream;

import com.dreamscape.dreamplay.core.EncryptedSync;
import com.dreamscape.dreamplay.core.StreamingConfig;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicLong;

/** Plain-main tests (no JUnit), same style as DreamPlay core tests. */
public final class StreamLaneTests {

    private static int passed;
    private static int failed;

    /** Deterministic SecureRandom: queued PIN values, fixed salt bytes. */
    static final class StubRandom extends SecureRandom {
        private final Queue<Integer> ints = new ArrayDeque<>();
        StubRandom(int... values) { for (int v : values) ints.add(v); }
        @Override public int nextInt(int bound) {
            Integer v = ints.poll();
            return v == null ? 0 : Math.floorMod(v, bound);
        }
        @Override public void nextBytes(byte[] bytes) {
            Arrays.fill(bytes, (byte) 0x5A);
        }
    }

    public static void main(String[] args) {
        pairingTests();
        sessionTests();
        syncTests();
        System.out.println("StreamLaneTests: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    // ---- Pairing PIN ----

    private static void pairingTests() {
        AtomicLong clock = new AtomicLong(1_000_000L);
        PairingManager pm = new PairingManager(clock::get, new StubRandom(123456, 42));
        String pin = pm.begin();
        check("pin is 6 digits", pin.matches("[0-9]{6}"));
        check("pin value from rng", pin.equals("123456"));
        check("wrong pin rejected", !pm.verify("000000"));
        check("attempts remaining 4", pm.attemptsRemaining() == 4);
        check("malformed pin counts as attempt", !pm.verify("12ab") && pm.attemptsRemaining() == 3);
        check("correct pin accepted", pm.verify("123456"));
        check("pin replay rejected (one-time)", !pm.verify("123456"));
        check("state consumed", pm.state() == PairingManager.State.CONSUMED);
        check("toString never contains pin", !pm.toString().contains("123456"));

        // Lockout after MAX_ATTEMPTS wrong guesses; correct PIN then refused.
        PairingManager locked = new PairingManager(clock::get, new StubRandom(777777));
        locked.begin();
        for (int i = 0; i < PairingManager.MAX_ATTEMPTS; i++) locked.verify("000001");
        check("locked after max attempts", locked.state() == PairingManager.State.LOCKED);
        check("correct pin refused after lockout", !locked.verify("777777"));

        // Expiry.
        PairingManager exp = new PairingManager(clock::get, new StubRandom(111111));
        exp.begin();
        clock.addAndGet(PairingManager.TTL_MILLIS);
        check("expired pin rejected", !exp.verify("111111"));
        check("state expired", exp.state() == PairingManager.State.EXPIRED);

        // New challenge invalidates the old PIN.
        PairingManager re = new PairingManager(clock::get, new StubRandom(222222, 333333));
        re.begin();
        String second = re.begin();
        check("old pin invalidated by new challenge", !re.verify("222222"));
        check("new pin works", re.verify(second));

        // Cancel (emergency path).
        PairingManager cx = new PairingManager(clock::get, new StubRandom(444444));
        cx.begin();
        cx.cancel();
        check("cancelled pin rejected", !cx.verify("444444"));
        check("state cancelled", cx.state() == PairingManager.State.CANCELLED);
    }

    // ---- Stream session / emergency stop ----

    private static StreamingConfig ownPc(StreamingConfig.PairingState pairing) {
        return new StreamingConfig("My PC", StreamingConfig.HostKind.OWN_WINDOWS_PC,
                "192.168.1.20", 47989, true, pairing,
                1280, 720, 30, 20, StreamingConfig.Codec.H264, false, true);
    }

    private static void sessionTests() {
        AtomicLong clock = new AtomicLong(5_000_000L);

        // Host rules come from core config: public/cloud/not-owned rejected.
        checkThrows("public IP host rejected", () -> new StreamingConfig(
                "x", StreamingConfig.HostKind.OWN_WINDOWS_PC, "8.8.8.8", 47989, true,
                StreamingConfig.PairingState.UNPAIRED, 1280, 720, 30, 20,
                StreamingConfig.Codec.H264, false, true));
        checkThrows("cloud host rejected", () -> new StreamingConfig(
                "x", StreamingConfig.HostKind.OWN_WINDOWS_PC,
                "host.amazonaws.com", 47989, true,
                StreamingConfig.PairingState.UNPAIRED, 1280, 720, 30, 20,
                StreamingConfig.Codec.H264, false, true));
        checkThrows("not-owned host rejected", () -> new StreamingConfig(
                "x", StreamingConfig.HostKind.OWN_LINUX_PC, "192.168.1.9", 47989, false,
                StreamingConfig.PairingState.UNPAIRED, 1280, 720, 30, 20,
                StreamingConfig.Codec.H264, false, true));

        StreamSession s = new StreamSession(ownPc(StreamingConfig.PairingState.UNPAIRED),
                clock::get, new StubRandom(654321, 999999));
        checkThrows("start before pairing rejected", s::start);
        String pin = s.beginPairing();
        check("pairing state", s.state() == StreamSession.State.PAIRING);
        check("wrong pin does not pair", !s.verifyPairing("000000")
                && s.state() == StreamSession.State.PAIRING);
        check("correct pin pairs", s.verifyPairing(pin)
                && s.state() == StreamSession.State.READY_PAIRED);
        check("pin replay does not re-pair", !s.verifyPairing(pin));

        long seq = s.start();
        check("streaming", s.state() == StreamSession.State.STREAMING && seq == 1);
        checkThrows("double start rejected", s::start);

        // Heartbeat keeps alive; silence times out (pairing kept).
        clock.addAndGet(9_000L);
        s.heartbeat();
        clock.addAndGet(9_000L);
        check("heartbeat keeps session alive",
                s.tick() == StreamSession.State.STREAMING);
        clock.addAndGet(StreamSession.HEARTBEAT_TIMEOUT_MILLIS + 1);
        check("host silence ends session",
                s.tick() == StreamSession.State.READY_PAIRED
                && s.lastEndReason() == StreamSession.EndReason.HOST_TIMEOUT);

        // Bitrate adaptation bounds.
        s.start();
        int cut = s.adaptBitrate(20.0, 400);
        check("bad network cuts bitrate", cut == 10);
        int floor = s.adaptBitrate(90.0, 900);
        floor = s.adaptBitrate(90.0, 900);
        floor = s.adaptBitrate(90.0, 900);
        floor = s.adaptBitrate(90.0, 900);
        check("bitrate floor is 1 Mbps", floor == 1);
        int up = s.adaptBitrate(0.0, 30);
        check("good network recovers slowly", up > 1 && up <= 20);
        for (int i = 0; i < 20; i++) up = s.adaptBitrate(0.0, 30);
        check("bitrate never above user cap", up == 20);
        checkThrows("invalid loss rejected", () -> s.adaptBitrate(101, 10));

        // Emergency stop mid-stream: latched, pairing revoked.
        s.emergencyStop("user pressed stop");
        check("emergency state", s.state() == StreamSession.State.EMERGENCY_STOPPED);
        check("emergency revokes pairing",
                s.config().pairingState() == StreamingConfig.PairingState.UNPAIRED);
        checkThrows("start blocked while latched", s::start);
        checkThrows("pairing blocked while latched", s::beginPairing);
        s.emergencyStop("second press");
        check("emergency idempotent, first reason kept",
                "user pressed stop".equals(s.emergencyReason()));
        checkThrows("reset without owner confirmation rejected",
                () -> s.resetEmergency(false));
        s.resetEmergency(true);
        check("reset lands unpaired, nothing auto-resumes",
                s.state() == StreamSession.State.IDLE_UNPAIRED);
        checkThrows("start after reset still needs re-pairing", s::start);
        String pin2 = s.beginPairing();
        check("re-pair after reset works", s.verifyPairing(pin2)
                && s.state() == StreamSession.State.READY_PAIRED);

        // Emergency stop during pairing cancels the challenge.
        StreamSession s2 = new StreamSession(ownPc(StreamingConfig.PairingState.UNPAIRED),
                clock::get, new StubRandom(135790));
        String p = s2.beginPairing();
        s2.emergencyStop("stop");
        s2.resetEmergency(true);
        check("pin issued before emergency stop is dead", !s2.verifyPairing(p));
    }

    // ---- Encrypted sync / conflict ----

    private static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    private static String str(byte[] b) { return new String(b, StandardCharsets.UTF_8); }

    private static void syncTests() {
        char[] pass = "correct horse battery".toCharArray();
        char[] wrong = "wrong passphrase!!".toCharArray();
        String marker = "SECRET-SAVE-DATA-xyzzy";

        InMemorySyncTransport transport = new InMemorySyncTransport();
        SyncEngine a = new SyncEngine("phone-a", transport, bytes(marker + " v1"));
        check("first sync pushes", a.sync(pass) == SyncEngine.Outcome.PUSHED);
        String stored = transport.fetchEnvelopeJson().orElse("");
        check("transport sees ciphertext only, no plaintext marker",
                !stored.contains(marker) && !stored.contains("xyzzy"));
        check("second sync in sync", a.sync(pass) == SyncEngine.Outcome.IN_SYNC);

        // Device B joins with untouched defaults -> pulls.
        byte[] defaults = bytes("{}");
        SyncEngine b = new SyncEngine("phone-b", transport, defaults,
                0L, 0L, SyncEngine.sha256Hex(defaults));
        check("joining device pulls", b.sync(pass) == SyncEngine.Outcome.PULLED);
        check("pulled content matches", str(b.localData()).equals(marker + " v1"));

        // A edits -> push; B pulls the update.
        a.localEdit(bytes(marker + " v2"));
        check("local edit pushes", a.sync(pass) == SyncEngine.Outcome.PUSHED);
        check("peer pulls update", b.sync(pass) == SyncEngine.Outcome.PULLED
                && str(b.localData()).endsWith("v2"));

        // Identical edit on both sides converges, no conflict.
        a.localEdit(bytes(marker + " v3"));
        b.localEdit(bytes(marker + " v3"));
        a.sync(pass);
        check("identical edits converge", b.sync(pass) == SyncEngine.Outcome.CONVERGED);

        // Both change differently -> conflict, nothing overwritten.
        a.localEdit(bytes("A-side change"));
        b.localEdit(bytes("B-side change"));
        a.sync(pass);
        String beforeConflict = transport.fetchEnvelopeJson().orElse("");
        int storesBefore = transport.storeCount();
        check("both-changed is a conflict", b.sync(pass) == SyncEngine.Outcome.CONFLICT);
        check("conflict leaves transport untouched",
                transport.storeCount() == storesBefore
                && transport.fetchEnvelopeJson().orElse("").equals(beforeConflict));
        check("conflict leaves local untouched", str(b.localData()).equals("B-side change"));
        check("pending conflict recorded", b.hasPendingConflict());

        // Keep local: B wins by explicit choice, A version kept aside.
        check("keep-local resolution pushes",
                b.resolve(EncryptedSync.ResolutionChoice.KEEP_LOCAL, pass)
                        == SyncEngine.Outcome.PUSHED);
        check("losing remote kept aside",
                b.keptAsideData().map(StreamLaneTests::str)
                        .orElse("").equals("A-side change"));
        check("peer pulls resolved content", a.sync(pass) == SyncEngine.Outcome.PULLED
                && str(a.localData()).equals("B-side change"));
        checkThrows("resolve without conflict rejected",
                () -> b.resolve(EncryptedSync.ResolutionChoice.KEEP_LOCAL, pass));

        // Keep remote.
        a.localEdit(bytes("A wins"));
        b.localEdit(bytes("B loses"));
        a.sync(pass);
        check("second conflict surfaces", b.sync(pass) == SyncEngine.Outcome.CONFLICT);
        check("keep-remote resolution pulls",
                b.resolve(EncryptedSync.ResolutionChoice.KEEP_REMOTE, pass)
                        == SyncEngine.Outcome.PULLED);
        check("local adopted remote", str(b.localData()).equals("A wins"));
        check("losing local kept aside",
                b.keptAsideData().map(StreamLaneTests::str).orElse("").equals("B loses"));
        check("peer in sync after keep-remote",
                a.sync(pass) == SyncEngine.Outcome.PULLED
                || a.sync(pass) == SyncEngine.Outcome.IN_SYNC);

        // Keep both: manual-merge copy aside, nothing overwritten.
        a.localEdit(bytes("A manual"));
        b.localEdit(bytes("B manual"));
        a.sync(pass);
        b.sync(pass);
        check("keep-both keeps conflict open",
                b.resolve(EncryptedSync.ResolutionChoice.KEEP_BOTH_MANUAL_MERGE, pass)
                        == SyncEngine.Outcome.CONFLICT);
        check("keep-both copy aside, local intact",
                b.keptAsideData().map(StreamLaneTests::str).orElse("").equals("A manual")
                && str(b.localData()).equals("B manual"));

        // Wrong passphrase: fail closed.
        SyncEngine c = new SyncEngine("phone-c", transport, defaults,
                0L, 0L, SyncEngine.sha256Hex(defaults));
        checkThrows("wrong passphrase fails closed", () -> c.sync(wrong));
        check("wrong passphrase leaves local untouched",
                str(c.localData()).equals("{}"));

        // Tampered ciphertext: fail closed.
        InMemorySyncTransport tampered = new InMemorySyncTransport();
        SyncEngine d = new SyncEngine("phone-d", tampered, bytes("original"));
        d.sync(pass);
        String json = tampered.fetchEnvelopeJson().orElse("");
        int i = json.indexOf("ciphertextBase64");
        int colon = json.indexOf('"', json.indexOf(':', i) + 1);
        char orig = json.charAt(colon + 1);
        String bad = json.substring(0, colon + 1) + (orig == 'A' ? 'B' : 'A')
                + json.substring(colon + 2);
        tampered.storeEnvelopeJson(bad);
        SyncEngine e = new SyncEngine("phone-e", tampered, defaults,
                0L, 0L, SyncEngine.sha256Hex(defaults));
        checkThrows("tampered ciphertext fails closed", () -> e.sync(pass));
        check("tamper leaves local untouched", str(e.localData()).equals("{}"));

        // Stale/replayed envelope rejected.
        InMemorySyncTransport replay = new InMemorySyncTransport();
        SyncEngine f = new SyncEngine("phone-f", replay, bytes("rev1"));
        f.sync(pass);
        String oldEnvelope = replay.fetchEnvelopeJson().orElse("");
        f.localEdit(bytes("rev2"));
        f.sync(pass);
        replay.storeEnvelopeJson(oldEnvelope); // attacker replays rev1
        check("stale replay rejected", f.sync(pass) == SyncEngine.Outcome.STALE_REJECTED);
        check("stale replay leaves local untouched", str(f.localData()).equals("rev2"));

        // Same-revision divergence (hash check) is a conflict, not a pull.
        InMemorySyncTransport div = new InMemorySyncTransport();
        SyncEngine g = new SyncEngine("phone-g", div, bytes("base"));
        g.sync(pass); // rev1 synced
        SyncEngine h = new SyncEngine("phone-h", div, bytes("base"),
                1L, 1L, SyncEngine.sha256Hex(bytes("base")));
        // Attacker/other writer replaces envelope at same revision, new content.
        div.storeEnvelopeJson(EncryptedSync.encrypt(
                bytes("divergent"), pass, 1L, "phone-x").toJson());
        check("same-revision divergence is conflict",
                h.sync(pass) == SyncEngine.Outcome.CONFLICT);
        check("divergence leaves local untouched", str(h.localData()).equals("base"));

        // Identical local edit does not bump revision.
        long revBefore = g.localRevision();
        g.localEdit(bytes("base"));
        check("no-op edit keeps revision", g.localRevision() == revBefore);
        checkThrows("empty data rejected", () -> g.localEdit(new byte[0]));
        checkThrows("short passphrase rejected by core crypto",
                () -> new SyncEngine("phone-z", new InMemorySyncTransport(), bytes("x"))
                        .sync("short".toCharArray()));
    }

    // ---- harness ----

    private static void check(String name, boolean ok) {
        if (ok) { passed++; System.out.println("PASS " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }

    private static void checkThrows(String name, Runnable r) {
        try {
            r.run();
            check(name, false);
        } catch (RuntimeException expected) {
            check(name, true);
        }
    }
}
