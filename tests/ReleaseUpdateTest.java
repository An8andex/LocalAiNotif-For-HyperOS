package io.github.an8andex.hyperdigest;

/** Regression cases for release tag parsing in this fork's GitHub repository. */
final class ReleaseUpdateTest {
    public static void main(String[] args) {
        forkTagsAreNewer();
        upstreamTagsStillWork();
        sameVersionIsNotAnUpdate();
        malformedTagsAreIgnored();
        prereleaseInstallCanTakeStable();
        betaTagsWork();
        channelsFilterAndRank();
        atomAssetNames();
        sha256DigestParsing();
        System.out.println("ReleaseUpdateTest passed");
    }

    private static void forkTagsAreNewer() {
        require(ReleaseUpdate.isNewerTag("58-2.8.3", "2.8.2"), "58-2.8.3 is newer than 2.8.2");
        require(ReleaseUpdate.isNewerTag("59-2.8.2", "2.8.1"), "59-2.8.2 is newer than 2.8.1");
        require(!ReleaseUpdate.isNewerTag("57-2.8.0", "2.8.2"), "older fork tags are ignored");
        require(ReleaseUpdate.isNewerTag("59-2.8.2", "2.8.2-alpha.1"),
                "a stable release is newer than a prerelease of the same version");
    }

    private static void upstreamTagsStillWork() {
        require(ReleaseUpdate.isNewerTag("v2.3.5", "2.3.4"), "upstream v-tags still parse");
        require(ReleaseUpdate.isNewerTag("2.3.5", "2.3.4"), "bare version tags still parse");
        require(ReleaseUpdate.isNewerTag("v2.3.5-pre.3", "2.3.4"), "upstream prerelease tags parse");
    }

    private static void sameVersionIsNotAnUpdate() {
        require(!ReleaseUpdate.isNewerTag("59-2.8.2", "2.8.2"), "the installed fork tag is not newer");
        require(!ReleaseUpdate.isNewerTag("v2.3.5", "2.3.5"), "the installed upstream tag is not newer");
    }

    private static void malformedTagsAreIgnored() {
        require(!ReleaseUpdate.isNewerTag("nightly", "2.8.2"), "non-version tags are ignored");
        require(!ReleaseUpdate.isNewerTag("58-2.8", "2.8.2"), "shorthand versions are ignored");
        require(!ReleaseUpdate.isNewerTag(null, "2.8.2"), "null tags are ignored");
        require(!ReleaseUpdate.isNewerTag("59-2.8.3", null), "null installed versions are ignored");
        require(!ReleaseUpdate.isNewerTag("59-2.8.3", "garbage"), "garbage installed versions are ignored");
    }

    private static void prereleaseInstallCanTakeStable() {
        require(ReleaseUpdate.isNewerTag("59-2.8.3", "2.8.2"), "a stable version replaces an older stable one");
        require(ReleaseUpdate.isNewerTag("59-2.8.3", "2.8.3-pre.1"), "a stable version replaces its prerelease");
    }

    private static void betaTagsWork() {
        require(ReleaseUpdate.isNewerTag("62-2.8.5beta1", "2.8.4"),
                "beta tag is newer than the previous stable release");
        require(!ReleaseUpdate.isNewerTag("62-2.8.5beta1", "2.8.5beta1"),
                "installed beta is not an update to itself");
        require(ReleaseUpdate.isNewerTag("62-2.8.5beta2", "2.8.5beta1"),
                "beta2 is newer than beta1");
        require(ReleaseUpdate.isNewerTag("62-2.8.5beta10", "2.8.5beta2"),
                "numeric suffix comparison handles beta10 > beta2");
        require(ReleaseUpdate.isNewerTag("63-2.8.5", "2.8.5beta1"),
                "stable release replaces a beta of the same version");
        require(!ReleaseUpdate.isNewerTag("62-2.8.5beta1", "2.8.5"),
                "beta is not newer than its stable release");
    }

    private static void channelsFilterAndRank() {
        require(ReleaseUpdate.isStableTag("64-2.8.5"), "fork stable tag is stable");
        require(ReleaseUpdate.isStableTag("v2.3.5"), "upstream stable tag is stable");
        require(!ReleaseUpdate.isStableTag("64-2.8.5beta4"), "beta tag is not stable");
        require(!ReleaseUpdate.isStableTag("v2.3.5-pre.3"), "pre tag is not stable");
        require(ReleaseUpdate.allowsRelease("64-2.8.5", false, "stable"),
                "stable channel accepts stable releases");
        require(!ReleaseUpdate.allowsRelease("64-2.8.5beta4", true, "stable"),
                "stable channel rejects beta releases");
        require(!ReleaseUpdate.allowsRelease("64-2.8.5", true, "stable"),
                "stable channel rejects prerelease flags");
        require(ReleaseUpdate.allowsRelease("64-2.8.5beta4", true, "beta"),
                "test channel accepts beta releases");
        require(ReleaseUpdate.allowsRelease("65-2.8.6", false, "beta"),
                "test channel also accepts newer stable releases");
        require(ReleaseUpdate.compareTags("65-2.8.6", "64-2.8.5beta4") > 0,
                "newer stable outranks older beta");
        require(ReleaseUpdate.compareTags("64-2.8.5", "64-2.8.5beta4") > 0,
                "stable outranks beta of the same version");
        require(ReleaseUpdate.compareTags("64-2.8.5beta4", "64-2.8.5beta3") > 0,
                "beta4 outranks beta3");
        require(ReleaseUpdate.compareTags("64-2.8.5beta4", "64-2.8.5beta4") == 0,
                "same tags compare equal");
    }

    private static void atomAssetNames() {
        require("2.8.5beta5".equals(ReleaseUpdate.versionFromTag("66-2.8.5beta5")),
                "fork tag strips the version code prefix");
        require("2.3.5".equals(ReleaseUpdate.versionFromTag("v2.3.5")),
                "upstream tag strips the v prefix");
        require("HyperDigest-v2.8.5beta5.apk".equals(
                        ReleaseUpdate.assetNameFor("66-2.8.5beta5", false)),
                "normal release asset name");
        require("HyperDigest-v2.8.5beta5-debug.apk".equals(
                        ReleaseUpdate.assetNameFor("66-2.8.5beta5", true)),
                "debug release asset name");
    }

    private static void sha256DigestParsing() {
        String hex = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        require(hex.equals(ReleaseUpdate.normalizeSha256("sha256:" + hex.toUpperCase())),
                "GitHub asset digest is normalized");
        require("".equals(ReleaseUpdate.normalizeSha256("sha256:not-hex")), "invalid digest ignored");
        require("".equals(ReleaseUpdate.normalizeSha256(null)), "null digest ignored");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
