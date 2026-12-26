package io.github.an8andex.hyperdigest;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/** Hex digest normalization and streaming helpers shared by model and update verification. */
final class Digests {
    private static final int BUFFER_BYTES = 256 * 1024;

    private Digests() {}

    /** Returns the lower-case hex value when it has the expected length, otherwise an empty string. */
    static String normalizeHex(String raw, int length) {
        if (raw == null) return "";
        String value = raw.trim().toLowerCase(Locale.ROOT);
        if (length == 64 && value.startsWith("sha256:")) value = value.substring("sha256:".length());
        if (value.length() != length) return "";
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            boolean hex = (ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f');
            if (!hex) return "";
        }
        return value;
    }

    static String normalizeSha256(String raw) {
        return normalizeHex(raw, 64);
    }

    static String normalizeGitBlobSha1(String raw) {
        return normalizeHex(raw, 40);
    }

    /** SHA-256 of a file; {@code checkpoint} is invoked per chunk and may throw to abort. */
    static String sha256Hex(File file, Runnable checkpoint) throws IOException {
        return fileDigestHex(file, "SHA-256", null, checkpoint);
    }

    /** Git blob SHA-1 (the object id Hugging Face publishes for non-LFS files). */
    static String gitBlobSha1Hex(File file, Runnable checkpoint) throws IOException {
        byte[] header = ("blob " + file.length() + "\0").getBytes(StandardCharsets.US_ASCII);
        return fileDigestHex(file, "SHA-1", header, checkpoint);
    }

    static String sha256Hex(InputStream in) throws IOException {
        MessageDigest md = digest("SHA-256");
        byte[] buffer = new byte[64 * 1024];
        int read;
        while ((read = in.read(buffer)) != -1) {
            md.update(buffer, 0, read);
        }
        return hex(md.digest());
    }

    private static String fileDigestHex(File file, String algorithm, byte[] prefix, Runnable checkpoint)
            throws IOException {
        MessageDigest md = digest(algorithm);
        if (prefix != null) md.update(prefix);
        try (InputStream in = new BufferedInputStream(new FileInputStream(file), BUFFER_BYTES)) {
            byte[] buffer = new byte[BUFFER_BYTES];
            int read;
            while ((read = in.read(buffer)) != -1) {
                if (checkpoint != null) checkpoint.run();
                md.update(buffer, 0, read);
            }
        }
        return hex(md.digest());
    }

    private static MessageDigest digest(String algorithm) throws IOException {
        try {
            return MessageDigest.getInstance(algorithm);
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(algorithm + " unavailable", e);
        }
    }

    private static String hex(byte[] digest) {
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(String.format(Locale.US, "%02x", b));
        }
        return sb.toString();
    }
}
