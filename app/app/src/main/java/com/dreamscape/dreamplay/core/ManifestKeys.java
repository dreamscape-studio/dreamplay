package com.dreamscape.dreamplay.core;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;

/**
 * Pinned DreamPlay manifest-signing public key (Ed25519).
 *
 * <p>This is the trust root for {@link SignedProfile} envelopes, signed
 * file-tree manifests ({@code diag.SignedFiles}, via the wiring layer) and
 * {@link SupplyChain} manifest digests. Only the public key ships; the
 * private key is held offline by the publisher and never enters the repo,
 * the APK, or CI logs. Rotation = new keyId + new pinned key in an app
 * update; old keyIds are refused, never silently accepted.
 *
 * <p>Platform note: Android exposes Ed25519 from API 33. On older devices
 * verification fails closed with {@link SignedProfile.SignatureException}
 * (no fallback algorithm, no unsigned acceptance). Downloadable-component
 * manifests therefore keep their separate ECDSA P-256 pin in
 * {@code com.winlator.core.GeneralComponents} (minSdk 26); the two keys are
 * deliberately distinct so a compromise of one domain cannot sign for the
 * other, and every signed payload is domain-separated.
 */
public final class ManifestKeys {
    private ManifestKeys() {}

    public static final String KEY_ID = "dreamplay-manifest-2026-12";

    /** Base64 X.509 SubjectPublicKeyInfo of the pinned Ed25519 key. */
    public static final String PUBLIC_KEY_SPKI_B64 =
            "MCowBQYDK2VwAyEAo+rHL1j4PBIHMRJzHWB6Z5tCZxz29LaZ7CI+IAmMfM4=";

    /** SHA-256 of the SPKI bytes above; compare out-of-band before trusting a build. */
    public static final String SPKI_SHA256 =
            "f752b6a8ead37fc0fbb05158b99fc31675f6d59c4ded87e1fb1ba6324ca3ad62";

    private static final byte[] SUPPLY_DOMAIN =
            "DreamPlaySupplyChainDigest/v1\0".getBytes(StandardCharsets.UTF_8);

    /** The pinned key, re-derived and fingerprint-checked on every call. */
    public static PublicKey publicKey() {
        byte[] spki = Base64.getDecoder().decode(PUBLIC_KEY_SPKI_B64);
        String actual = HexFormat.of().formatHex(sha256(spki));
        if (!MessageDigest.isEqual(actual.getBytes(StandardCharsets.UTF_8),
                SPKI_SHA256.getBytes(StandardCharsets.UTF_8)))
            throw new SignedProfile.SignatureException(
                    "Pinned manifest key fingerprint mismatch; refusing to trust it.");
        try {
            return KeyFactory.getInstance(SignedProfile.ALGORITHM)
                    .generatePublic(new X509EncodedKeySpec(spki));
        } catch (GeneralSecurityException e) {
            throw new SignedProfile.SignatureException(
                    "Ed25519 unavailable on this device (needs API 33+); "
                            + "signed content refused, not accepted unsigned.", e);
        }
    }

    /** Trusted-key map for {@link SignedProfile#verifyAndParse}. */
    public static Map<String, PublicKey> trustedKeys() {
        return Map.of(KEY_ID, publicKey());
    }

    /** Verify-then-parse a profile envelope against the pinned key only. */
    public static CompatProfile verifyProfile(SignedProfile.Envelope envelope) {
        return SignedProfile.verifyAndParse(envelope, trustedKeys());
    }

    /**
     * Verify a detached Ed25519 signature (Base64) over a supply-chain
     * manifest's canonical digest. Callers must still run
     * {@link SupplyChain#requireVerified} on the actual files; a valid
     * signature over the digest plus matching file hashes is the gate.
     */
    public static boolean verifySupplyChainDigest(SupplyChain.Manifest manifest,
                                                  String signatureB64) {
        Objects.requireNonNull(manifest, "manifest");
        if (signatureB64 == null || signatureB64.isBlank()) return false;
        try {
            Signature sig = Signature.getInstance(SignedProfile.ALGORITHM);
            sig.initVerify(publicKey());
            sig.update(SUPPLY_DOMAIN);
            sig.update(manifest.canonicalDigest().getBytes(StandardCharsets.UTF_8));
            return sig.verify(Base64.getDecoder().decode(signatureB64.trim()));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return false; // malformed signature/key is a failed verification
        }
    }

    /** Publisher-side counterpart documentation: sign exactly these bytes. */
    public static byte[] supplyChainSigningBytes(SupplyChain.Manifest manifest) {
        Objects.requireNonNull(manifest, "manifest");
        byte[] digest = manifest.canonicalDigest().getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[SUPPLY_DOMAIN.length + digest.length];
        System.arraycopy(SUPPLY_DOMAIN, 0, out, 0, SUPPLY_DOMAIN.length);
        System.arraycopy(digest, 0, out, SUPPLY_DOMAIN.length, digest.length);
        return out;
    }

    private static byte[] sha256(byte[] data) {
        try { return MessageDigest.getInstance("SHA-256").digest(data); }
        catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
