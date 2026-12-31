package com.dreamscape.dreamplay.stream;

import com.dreamscape.dreamplay.core.StreamingConfig;
import java.security.SecureRandom;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Streaming session lifecycle for the user's <b>own</b> device.
 *
 * <p>The host rules themselves (own device attested, private/local address
 * only, no cloud/rented hosts, no URLs) are enforced by
 * {@link StreamingConfig} at construction; this class adds the runtime
 * state machine on top:
 *
 * <pre>
 * IDLE_UNPAIRED --beginPairing--&gt; PAIRING --correct PIN--&gt; READY_PAIRED
 * READY_PAIRED  --start--&gt; STREAMING --endSession--&gt; READY_PAIRED
 * STREAMING     --heartbeat timeout (tick)--&gt; READY_PAIRED (HOST_TIMEOUT)
 * any state     --emergencyStop--&gt; EMERGENCY_STOPPED (latched, pairing revoked)
 * EMERGENCY_STOPPED --resetEmergency(ownerConfirmed=true)--&gt; IDLE_UNPAIRED
 * </pre>
 *
 * <p>Emergency stop is a latch, not a pause: it cancels any pairing
 * challenge, revokes the paired state, and blocks pairing and streaming
 * until the owner explicitly resets it — after which pairing must be done
 * again from scratch. It is idempotent; the first reason/time are kept.
 */
public final class StreamSession {

    public enum State { IDLE_UNPAIRED, PAIRING, READY_PAIRED, STREAMING, EMERGENCY_STOPPED }

    public enum EndReason { NONE, USER_ENDED, HOST_TIMEOUT, EMERGENCY_STOP }

    public static final long HEARTBEAT_TIMEOUT_MILLIS = 10_000L;
    public static final int MIN_BITRATE_MBPS = 1;

    private final LongSupplier clock;
    private final PairingManager pairing;
    private StreamingConfig config;
    private State state;
    private EndReason lastEndReason = EndReason.NONE;
    private long sessionSequence;
    private long lastHeartbeatMillis;
    private int currentBitrateMbps;
    private String emergencyReason;
    private long emergencyAtMillis;

    public StreamSession(StreamingConfig config) {
        this(config, System::currentTimeMillis, new SecureRandom());
    }

    public StreamSession(StreamingConfig config, LongSupplier clock, SecureRandom random) {
        this.config = Objects.requireNonNull(config, "config");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.pairing = new PairingManager(clock, random);
        this.state = config.pairingState() == StreamingConfig.PairingState.PAIRED
                ? State.READY_PAIRED : State.IDLE_UNPAIRED;
        this.currentBitrateMbps = config.bitrateMbps();
    }

    public synchronized State state() { return state; }
    public synchronized StreamingConfig config() { return config; }
    public synchronized EndReason lastEndReason() { return lastEndReason; }
    public synchronized long sessionSequence() { return sessionSequence; }
    public synchronized int currentBitrateMbps() { return currentBitrateMbps; }
    public synchronized String emergencyReason() { return emergencyReason; }
    public synchronized long emergencyAtMillis() { return emergencyAtMillis; }
    public PairingManager pairing() { return pairing; }

    /**
     * Begins PIN pairing. Returns the PIN to show on the host screen once;
     * it is never stored by this class or the config.
     */
    public synchronized String beginPairing() {
        requireNotEmergency("pair");
        if (state == State.STREAMING)
            throw new IllegalStateException("Cannot pair while streaming; end the session first.");
        String pin = pairing.begin();
        state = State.PAIRING;
        return pin;
    }

    /** @return true if the PIN paired the host (state becomes READY_PAIRED). */
    public synchronized boolean verifyPairing(String pin) {
        requireNotEmergency("pair");
        if (state != State.PAIRING) return false;
        if (pairing.verify(pin)) {
            config = config.withPairingState(StreamingConfig.PairingState.PAIRED);
            state = State.READY_PAIRED;
            return true;
        }
        if (pairing.state() != PairingManager.State.ACTIVE)
            state = config.pairingState() == StreamingConfig.PairingState.PAIRED
                    ? State.READY_PAIRED : State.IDLE_UNPAIRED;
        return false;
    }

    /** Starts streaming. Requires a paired, user-owned host (config-enforced). */
    public synchronized long start() {
        requireNotEmergency("stream");
        if (state == State.STREAMING)
            throw new IllegalStateException("Already streaming.");
        if (state != State.READY_PAIRED
                || config.pairingState() != StreamingConfig.PairingState.PAIRED)
            throw new IllegalStateException(
                    "Host is not paired. Pair it with the PIN shown on your own device first.");
        if (!config.userOwnsHost())
            throw new IllegalStateException("Streaming is only from a device you own.");
        state = State.STREAMING;
        sessionSequence++;
        lastHeartbeatMillis = clock.getAsLong();
        currentBitrateMbps = config.bitrateMbps();
        lastEndReason = EndReason.NONE;
        return sessionSequence;
    }

    /** Normal end: pairing is kept, the host stays READY_PAIRED. */
    public synchronized void endSession() {
        if (state != State.STREAMING) return;
        state = State.READY_PAIRED;
        lastEndReason = EndReason.USER_ENDED;
    }

    /** Host liveness signal. Stale/out-of-order heartbeats are ignored. */
    public synchronized void heartbeat() {
        if (state != State.STREAMING) return;
        long now = clock.getAsLong();
        if (now > lastHeartbeatMillis) lastHeartbeatMillis = now;
    }

    /**
     * Periodic check: ends a streaming session whose host went silent for
     * more than {@link #HEARTBEAT_TIMEOUT_MILLIS}, and drops an expired
     * pairing challenge back to unpaired/ready. Returns the state.
     */
    public synchronized State tick() {
        long now = clock.getAsLong();
        if (state == State.STREAMING
                && now - lastHeartbeatMillis > HEARTBEAT_TIMEOUT_MILLIS) {
            state = State.READY_PAIRED;
            lastEndReason = EndReason.HOST_TIMEOUT;
        } else if (state == State.PAIRING
                && pairing.state() != PairingManager.State.ACTIVE) {
            state = config.pairingState() == StreamingConfig.PairingState.PAIRED
                    ? State.READY_PAIRED : State.IDLE_UNPAIRED;
        }
        return state;
    }

    /**
     * Emergency stop: immediate, latched, pairing revoked. Safe to call
     * from any state, repeatedly — the first call's reason/time stand.
     */
    public synchronized void emergencyStop(String reason) {
        if (state == State.EMERGENCY_STOPPED) return;
        pairing.cancel();
        config = config.withPairingState(StreamingConfig.PairingState.UNPAIRED);
        state = State.EMERGENCY_STOPPED;
        lastEndReason = EndReason.EMERGENCY_STOP;
        emergencyReason = (reason == null || reason.isBlank())
                ? "Emergency stop" : reason.trim();
        emergencyAtMillis = clock.getAsLong();
    }

    /**
     * Clears the emergency latch. Requires explicit owner confirmation and
     * lands in IDLE_UNPAIRED: pairing must be repeated, nothing resumes
     * on its own.
     */
    public synchronized void resetEmergency(boolean ownerConfirmed) {
        if (state != State.EMERGENCY_STOPPED) return;
        if (!ownerConfirmed)
            throw new IllegalStateException(
                    "Emergency stop is latched; the owner must confirm the reset.");
        state = State.IDLE_UNPAIRED;
        emergencyReason = null;
        emergencyAtMillis = 0L;
        lastEndReason = EndReason.NONE;
    }

    /**
     * Bitrate adaptation suggestion from measured loss/RTT, bounded by
     * [{@link #MIN_BITRATE_MBPS}, configured bitrate]. Bad conditions cut
     * fast, good conditions recover slowly, never above the user's cap.
     * Only meaningful while streaming; otherwise returns the cap.
     */
    public synchronized int adaptBitrate(double lossPercent, long rttMillis) {
        if (lossPercent < 0 || lossPercent > 100 || rttMillis < 0)
            throw new IllegalArgumentException("lossPercent 0..100, rttMillis >= 0");
        if (state != State.STREAMING) return config.bitrateMbps();
        int cap = config.bitrateMbps();
        if (lossPercent > 10 || rttMillis > 250)
            currentBitrateMbps = Math.max(MIN_BITRATE_MBPS, currentBitrateMbps / 2);
        else if (lossPercent > 3 || rttMillis > 120)
            currentBitrateMbps = Math.max(MIN_BITRATE_MBPS, currentBitrateMbps * 3 / 4);
        else if (lossPercent < 1 && rttMillis < 60)
            currentBitrateMbps = Math.min(cap,
                    Math.max(currentBitrateMbps + 1, currentBitrateMbps * 5 / 4));
        return Math.min(cap, Math.max(MIN_BITRATE_MBPS, currentBitrateMbps));
    }

    private void requireNotEmergency(String action) {
        if (state == State.EMERGENCY_STOPPED)
            throw new IllegalStateException(
                    "Emergency stop is latched (" + emergencyReason
                    + "); reset it explicitly before you can " + action + " again.");
    }
}
