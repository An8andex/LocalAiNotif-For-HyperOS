package io.github.an8andex.hyperdigest;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/** Fail-closed digest checks shared by model downloads and APK updates. */
final class VerificationTest {
    public static void main(String[] args) throws Exception {
        hexNormalization();
        emptyDigestNeverPasses();
        versionedSha256Passes();
        gitBlobDigestMatchesHuggingFaceOid();
        downloadableRequiresDigest();
        System.out.println("VerificationTest passed");
    }

    private static void hexNormalization() {
        String sha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        require(sha.equals(Digests.normalizeSha256("SHA256:" + sha.toUpperCase(Locale.ROOT))),
                "prefixed SHA-256 normalized");
        require("".equals(Digests.normalizeSha256("")), "empty SHA-256 rejected");
        require("".equals(Digests.normalizeSha256("abc")), "short SHA-256 rejected");
        require("".equals(Digests.normalizeSha256(sha + "0")), "long SHA-256 rejected");
        require("".equals(Digests.normalizeSha256("g" + sha.substring(1))), "non-hex SHA-256 rejected");
        require("".equals(Digests.normalizeSha256(null)), "null SHA-256 rejected");
        String oid = "0123456789abcdef0123456789abcdef01234567";
        require(oid.equals(Digests.normalizeGitBlobSha1(oid)), "git blob oid normalized");
        require("".equals(Digests.normalizeGitBlobSha1(sha)), "sha256 length is not a git blob oid");
    }

    private static void emptyDigestNeverPasses() throws Exception {
        byte[] body = "apk".getBytes(StandardCharsets.UTF_8);
        require(!ReleaseUpdate.verifySha256(new ByteArrayInputStream(body), ""), "empty digest fails");
        require(!ReleaseUpdate.verifySha256(new ByteArrayInputStream(body), null), "null digest fails");
        require(!ReleaseUpdate.verifySha256(new ByteArrayInputStream(body), "abc"), "malformed digest fails");
    }

    private static void versionedSha256Passes() throws Exception {
        byte[] body = "apk".getBytes(StandardCharsets.UTF_8);
        String hex = java.util.HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(body));
        require(ReleaseUpdate.verifySha256(new ByteArrayInputStream(body), "sha256:" + hex),
                "matching digest passes");
        require(!ReleaseUpdate.verifySha256(new ByteArrayInputStream("other".getBytes(StandardCharsets.UTF_8)),
                hex), "mismatching digest fails");
    }

    private static void gitBlobDigestMatchesHuggingFaceOid() throws Exception {
        byte[] body = "hello\n".getBytes(StandardCharsets.UTF_8);
        File file = File.createTempFile("hyperdigest-git-blob", ".tmp");
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(body);
        }
        try {
            byte[] header = "blob 6\0".getBytes(StandardCharsets.US_ASCII);
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            md.update(header);
            md.update(body);
            String expected = java.util.HexFormat.of().formatHex(md.digest());
            require(expected.equals(Digests.gitBlobSha1Hex(file, () -> {})),
                    "non-LFS Hugging Face oid matches git blob SHA-1");
        } finally {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    private static void downloadableRequiresDigest() {
        require(ReleaseUpdate.isDownloadable("https://example.invalid/a.apk",
                        "sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef", "a.apk"),
                "URL and digest allow download");
        require(!ReleaseUpdate.isDownloadable("https://example.invalid/a.apk", "", "a.apk"),
                "missing digest blocks download");
        require(!ReleaseUpdate.isDownloadable(null,
                        "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef", "a.apk"),
                "missing URL blocks download");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
