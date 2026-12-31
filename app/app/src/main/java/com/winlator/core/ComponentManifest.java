package com.winlator.core;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Signed installable-component manifest (DreamPlay AB1).
 *
 * <p>Order of operations is the security property: <b>verify before parse,
 * verify before install</b>. The manifest JSON is never fed to the parser
 * until its detached ECDSA signature verifies against the public key pinned
 * in {@link GeneralComponents}; a downloaded component file is never moved
 * into the installed-components directory until its size and SHA-256 match
 * the signed manifest entry. Any failure deletes the partial download and
 * leaves any previously installed version untouched.
 *
 * <p>ECDSA P-256 ({@code SHA256withECDSA}) rather than Ed25519 because
 * minSdkVersion is 26 and Android only exposes Ed25519 from API 33.
 *
 * <p>The signed bytes are domain-separated
 * ({@code "DreamPlayComponentManifest/v1\0" + manifestUtf8}) so a signature
 * made for any other purpose cannot be replayed as a manifest signature.
 * The signature file is Base64 of the DER ECDSA signature, as produced by
 * {@code openssl dgst -sha256 -sign} over the domain-separated bytes.
 */
public abstract class ComponentManifest {
    private static final byte[] DOMAIN =
            "DreamPlayComponentManifest/v1\0".getBytes(StandardCharsets.UTF_8);
    private static final Pattern FILENAME_PATTERN =
            Pattern.compile("[a-z0-9][a-z0-9._-]*\\.tzst");
    private static final Pattern SHA256_PATTERN = Pattern.compile("[0-9a-f]{64}");
    private static final int MAX_ENTRIES = 64;
    private static final long MAX_COMPONENT_BYTES = 512L * 1024 * 1024;

    /** One downloadable component, exactly as listed in the signed manifest. */
    public static final class Entry {
        public final String type;
        public final String filename;
        public final String sha256;
        public final long sizeBytes;

        Entry(String type, String filename, String sha256, long sizeBytes) {
            this.type = type;
            this.filename = filename;
            this.sha256 = sha256;
            this.sizeBytes = sizeBytes;
        }
    }

    /** Signature or schema verification failed; nothing was parsed/installed. */
    public static final class VerificationException extends SecurityException {
        public VerificationException(String message) { super(message); }
        public VerificationException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * Verify the detached signature over {@code manifestJson}, then parse and
     * schema-validate it. Throws {@link VerificationException} on any
     * problem; callers must treat that as "no downloads available".
     *
     * @param publicKeyBase64 Base64 X.509 SubjectPublicKeyInfo of the pinned
     *                        EC P-256 key. Empty means downloads are disabled
     *                        (fail closed) until DreamPlay hosts its own
     *                        signed release and pins the key.
     */
    public static List<Entry> parseVerified(String manifestJson,
                                            String signatureBase64,
                                            String publicKeyBase64) {
        if (publicKeyBase64 == null || publicKeyBase64.trim().isEmpty())
            throw new VerificationException("No pinned component-manifest key; downloads disabled");
        if (manifestJson == null || manifestJson.isEmpty() || manifestJson.length() > 65536)
            throw new VerificationException("Component manifest missing or oversized");
        if (signatureBase64 == null || signatureBase64.trim().isEmpty())
            throw new VerificationException("Component manifest is unsigned");

        verifySignature(manifestJson, signatureBase64.trim(), publicKeyBase64.trim());

        // Signature verified; only now is the JSON parsed.
        try {
            JSONObject root = new JSONObject(manifestJson);
            if (root.optInt("schema", -1) != 1)
                throw new VerificationException("Unsupported component manifest schema");
            JSONArray entriesJSONArray = root.optJSONArray("entries");
            if (entriesJSONArray == null || entriesJSONArray.length() == 0
                    || entriesJSONArray.length() > MAX_ENTRIES)
                throw new VerificationException("Component manifest has no usable entries");

            List<Entry> entries = new ArrayList<>();
            Set<String> seenFilenames = new HashSet<>();
            for (int i = 0; i < entriesJSONArray.length(); i++) {
                JSONObject entryJSONObject = entriesJSONArray.getJSONObject(i);
                String type = entryJSONObject.optString("type", "")
                        .toLowerCase(Locale.ENGLISH);
                String filename = entryJSONObject.optString("filename", "");
                String sha256 = entryJSONObject.optString("sha256", "")
                        .toLowerCase(Locale.ENGLISH);
                long sizeBytes = entryJSONObject.optLong("size", -1);

                if (!filename.startsWith(type + "-")
                        || !FILENAME_PATTERN.matcher(filename).matches()
                        || filename.contains(".."))
                    throw new VerificationException("Bad component filename: " + filename);
                if (!SHA256_PATTERN.matcher(sha256).matches())
                    throw new VerificationException("Bad SHA-256 for " + filename);
                if (sizeBytes <= 0 || sizeBytes > MAX_COMPONENT_BYTES)
                    throw new VerificationException("Bad size for " + filename);
                if (!seenFilenames.add(filename))
                    throw new VerificationException("Duplicate component: " + filename);

                entries.add(new Entry(type, filename, sha256, sizeBytes));
            }
            return entries;
        } catch (JSONException e) {
            throw new VerificationException("Component manifest is malformed", e);
        }
    }

    private static void verifySignature(String manifestJson,
                                        String signatureBase64,
                                        String publicKeyBase64) {
        try {
            byte[] publicKeyBytes = Base64.decode(publicKeyBase64, Base64.DEFAULT);
            PublicKey publicKey = KeyFactory.getInstance("EC")
                    .generatePublic(new X509EncodedKeySpec(publicKeyBytes));
            byte[] signatureBytes = Base64.decode(signatureBase64, Base64.DEFAULT);

            Signature signature = Signature.getInstance("SHA256withECDSA");
            signature.initVerify(publicKey);
            signature.update(DOMAIN);
            signature.update(manifestJson.getBytes(StandardCharsets.UTF_8));
            if (!signature.verify(signatureBytes))
                throw new VerificationException("Component manifest signature does not verify");
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new VerificationException("Component manifest signature check failed", e);
        }
    }

    /**
     * True only if {@code file} has exactly the signed size and SHA-256.
     * Callers must not install (rename into place / extract) before this
     * returns true, and must delete the file when it returns false.
     */
    public static boolean verifyFile(File file, Entry entry) {
        if (file == null || entry == null || !file.isFile()
                || file.length() != entry.sizeBytes)
            return false;
        try (InputStream inStream = new FileInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            int bytesRead;
            while ((bytesRead = inStream.read(buffer)) != -1)
                digest.update(buffer, 0, bytesRead);

            StringBuilder hex = new StringBuilder(64);
            for (byte b : digest.digest())
                hex.append(String.format(Locale.ENGLISH, "%02x", b));
            return MessageDigest.isEqual(
                    hex.toString().getBytes(StandardCharsets.UTF_8),
                    entry.sha256.getBytes(StandardCharsets.UTF_8));
        } catch (IOException | GeneralSecurityException e) {
            return false;
        }
    }
}
