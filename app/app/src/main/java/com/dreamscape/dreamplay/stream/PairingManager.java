package com.dreamscape.dreamplay.stream;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * One-time PIN pairing challenge for the user's own streaming host.
 *
 * <p>The PIN is generated on the host, shown to the owner once (the return
 * value of {@link #begin()}), and never stored: only a salted SHA-256 hash
 * is kept. A challenge lives {@link #TTL_MILLIS}, allows at most
 * {@link #MAX_ATTEMPTS} guesses (malformed guesses count too), is consumed
 * by the first success, and is invalidated by a new challenge or by
 * {@link #cancel()} (emergency stop). Comparison is constant-time.
 */
public final class PairingManager {

    public enum State { NONE, ACTIVE, CONSUMED, LOCKED, EXPIRED, CANCELLED }

    public static final long TTL_MILLIS = 120_000L;
    public static final int MAX_ATTEMPTS = 5;
    public static final int PIN_DIGITS = 6;

    private final LongSupplier clock;
    private final SecureRandom random;

    private State state = State.NONE;
    private byte[] salt;
    private byte[] pinHash;
    private long expiresAtMillis;
    private int attemptsUsed;

    public PairingManager() {
        this(System::currentTimeMillis, new SecureRandom());
    }

    public PairingManager(LongSupplier clock, SecureRandom random) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.random = Objects.requireNonNull(random, "random");
    }

    /**
     * Starts a fresh challenge, invalidating any previous one.
     *
     * @return the 6-digit PIN to display on the host screen, once. The
     *         caller must not persist it.
     */
    public synchronized String begin() {
        String pin = String.format("%06d", random.nextInt(1_000_000));
        salt = new byte[16];
        random.nextBytes(salt);
        pinHash = hash(salt, pin);
        expiresAtMillis = clock.getAsLong() + TTL_MILLIS;
        attemptsUsed = 0;
        state = State.ACTIVE;
        return pin;
    }

    /**
     * Verifies a PIN entered on the client. Returns {@code true} exactly
     * once per challenge: on the first correct entry before expiry and
     * before the attempt budget runs out. Every other case — wrong,
     * malformed, expired, locked, cancelled, replayed — returns false.
     */
    public synchronized boolean verify(String pin) {
        if (state != State.ACTIVE) return false;
        if (clock.getAsLong() >= expiresAtMillis) {
            state = State.EXPIRED;
            wipe();
            return false;
        }
        attemptsUsed++;
        boolean ok = pin != null
                && pin.matches("[0-9]{" + PIN_DIGITS + "}")
                && MessageDigest.isEqual(pinHash, hash(salt, pin));
        if (ok) {
            state = State.CONSUMED;
            wipe();
            return true;
        }
        if (attemptsUsed >= MAX_ATTEMPTS) {
            state = State.LOCKED;
            wipe();
        }
        return false;
    }

    /** Invalidates any active challenge (emergency stop, user abort). */
    public synchronized void cancel() {
        if (state == State.ACTIVE) state = State.CANCELLED;
        wipe();
    }

    public synchronized State state() {
        if (state == State.ACTIVE && clock.getAsLong() >= expiresAtMillis) {
            state = State.EXPIRED;
            wipe();
        }
        return state;
    }

    public synchronized int attemptsRemaining() {
        return state() == State.ACTIVE ? Math.max(0, MAX_ATTEMPTS - attemptsUsed) : 0;
    }

    /** Milliseconds until expiry; 0 when no challenge is active. */
    public synchronized long millisRemaining() {
        return state() == State.ACTIVE
                ? Math.max(0L, expiresAtMillis - clock.getAsLong()) : 0L;
    }

    private void wipe() {
        if (salt != null) Arrays.fill(salt, (byte) 0);
        if (pinHash != null) Arrays.fill(pinHash, (byte) 0);
        salt = null;
        pinHash = null;
    }

    private static byte[] hash(byte[] salt, String pin) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(salt);
            return md.digest(pin.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** State only — never the PIN or its hash. */
    @Override public synchronized String toString() {
        return "PairingManager[state=" + state() + ", attemptsRemaining="
                + attemptsRemaining() + "]";
    }
}
