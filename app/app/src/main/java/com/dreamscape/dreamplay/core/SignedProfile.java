package com.dreamscape.dreamplay.core;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Signed compat profiles (Ed25519, {@code java.security} only).
 *
 * <p>Order of operations is the security property: <b>verify before parse</b>.
 * The payload bytes are never fed to the JSON parser until the signature over
 * them has verified against a trusted key. A tampered or unsigned payload is
 * rejected as a signature failure even if it is also malformed JSON — the
 * parser never sees attacker-controlled bytes.
 *
 * <p>Signing does not widen what a profile may contain: after verification
 * the payload still goes through {@link CompatProfile}'s declarative
 * whitelist, so a validly signed profile carrying a {@code command} field is
 * still rejected. Signature proves origin; schema proves safety.
 *
 * <p>The signed bytes are domain-separated
 * ({@code "DreamPlayCompatProfile/v1\0" + payload}) so a signature made for
 * any other purpose cannot be replayed as a profile signature.
 */
public final class SignedProfile {
    private SignedProfile() {}

    public static final String ALGORITHM = "Ed25519";
    private static final byte[] DOMAIN =
            "DreamPlayCompatProfile/v1\0".getBytes(StandardCharsets.UTF_8);
    private static final Set<String> ENVELOPE_KEYS =
            Set.of("keyId", "payloadBase64", "signatureBase64");

    /** Signature verification failed; payload was not parsed. */
    public static final class SignatureException extends SecurityException {
        public SignatureException(String message) { super(message); }
        public SignatureException(String message, Throwable cause) { super(message, cause); }
    }

    /** Opaque signed envelope. Payload/signature are defensively copied. */
    public record Envelope(String keyId, byte[] payload, byte[] signature) {
        public Envelope {
            if (keyId == null || keyId.isBlank() || keyId.length() > 64)
                throw new IllegalArgumentException("keyId must be 1..64 chars");
            Objects.requireNonNull(payload, "payload");
            Objects.requireNonNull(signature, "signature");
            if (payload.length == 0 || payload.length > JsonMini.MAX_INPUT_CHARS)
                throw new IllegalArgumentException(
                        "payload must be 1.." + JsonMini.MAX_INPUT_CHARS + " bytes");
            if (signature.length == 0 || signature.length > 512)
                throw new IllegalArgumentException("signature must be 1..512 bytes");
            payload = payload.clone();
            signature = signature.clone();
        }
        @Override public byte[] payload() { return payload.clone(); }
        @Override public byte[] signature() { return signature.clone(); }
        @Override public boolean equals(Object o) {
            return o instanceof Envelope other && keyId.equals(other.keyId)
                    && Arrays.equals(payload, other.payload)
                    && Arrays.equals(signature, other.signature);
        }
        @Override public int hashCode() {
            return Objects.hash(keyId, Arrays.hashCode(payload), Arrays.hashCode(signature));
        }

        public String toJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("keyId", keyId);
            m.put("payloadBase64", Base64.getEncoder().encodeToString(payload));
            m.put("signatureBase64", Base64.getEncoder().encodeToString(signature));
            return JsonMini.stringify(m);
        }

        /** Parses envelope metadata only; the payload stays opaque bytes. */
        public static Envelope fromJson(String json) {
            Map<String, Object> m = JsonMini.parseObject(json);
            for (String k : m.keySet())
                if (!ENVELOPE_KEYS.contains(k))
                    throw new IllegalArgumentException("Unknown field in signed envelope: \"" + k + "\"");
            return new Envelope(requireString(m, "keyId"),
                    decodeBase64(requireString(m, "payloadBase64"), "payloadBase64"),
                    decodeBase64(requireString(m, "signatureBase64"), "signatureBase64"));
        }

        private static String requireString(Map<String, Object> m, String key) {
            if (!(m.get(key) instanceof String s))
                throw new IllegalArgumentException("Field \"" + key + "\" must be a string");
            return s;
        }
        private static byte[] decodeBase64(String s, String field) {
            try {
                return Base64.getDecoder().decode(s);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Field \"" + field + "\" is not valid base64", e);
            }
        }
    }

    /** Publisher-side key generation (Ed25519). Private keys never ship in the app. */
    public static KeyPair generateKeyPair() {
        try {
            return KeyPairGenerator.getInstance(ALGORITHM).generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Ed25519 unavailable on this JVM", e);
        }
    }

    public static Envelope sign(CompatProfile profile, String keyId, PrivateKey privateKey) {
        Objects.requireNonNull(profile, "profile");
        return signPayload(profile.toJson().getBytes(StandardCharsets.UTF_8), keyId, privateKey);
    }

    static Envelope signPayload(byte[] payload, String keyId, PrivateKey privateKey) {
        requireEd25519(privateKey == null ? null : privateKey.getAlgorithm(), "private key");
        try {
            Signature sig = Signature.getInstance(ALGORITHM);
            sig.initSign(privateKey);
            sig.update(DOMAIN);
            sig.update(payload);
            return new Envelope(keyId, payload, sig.sign());
        } catch (GeneralSecurityException e) {
            throw new SignatureException("Could not sign profile: " + e.getMessage(), e);
        }
    }

    /**
     * Verify against the trusted key named by the envelope, then parse.
     * Unknown keyId, wrong key type, or bad signature all throw
     * {@link SignatureException} before any payload parsing.
     */
    public static CompatProfile verifyAndParse(Envelope envelope,
                                               Map<String, PublicKey> trustedKeys) {
        Objects.requireNonNull(envelope, "envelope");
        Objects.requireNonNull(trustedKeys, "trustedKeys");
        PublicKey key = trustedKeys.get(envelope.keyId());
        if (key == null)
            throw new SignatureException(
                    "Untrusted signing key '" + envelope.keyId() + "'; profile not parsed.");
        return verifyAndParse(envelope, key);
    }

    public static CompatProfile verifyAndParse(Envelope envelope, PublicKey trustedKey) {
        Objects.requireNonNull(envelope, "envelope");
        requireEd25519(trustedKey == null ? null : trustedKey.getAlgorithm(), "public key");
        boolean ok;
        try {
            Signature sig = Signature.getInstance(ALGORITHM);
            sig.initVerify(trustedKey);
            sig.update(DOMAIN);
            sig.update(envelope.payload());
            ok = sig.verify(envelope.signature());
        } catch (GeneralSecurityException e) {
            throw new SignatureException("Signature verification failed; profile not parsed.", e);
        }
        if (!ok)
            throw new SignatureException(
                    "Signature does not match payload; profile not parsed.");
        // Only now, with origin proven, may the payload be parsed — and the
        // declarative whitelist still applies in full.
        return CompatProfile.fromJson(new String(envelope.payload(), StandardCharsets.UTF_8));
    }

    private static void requireEd25519(String algorithm, String what) {
        // The JDK reports Ed25519 keys' algorithm as "EdDSA".
        if (!ALGORITHM.equals(algorithm) && !"EdDSA".equals(algorithm))
            throw new SignatureException(
                    "Expected Ed25519 " + what + ", got: " + algorithm);
    }
}
