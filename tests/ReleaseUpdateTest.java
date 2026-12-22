package io.github.an8andex.hyperdigest;

/** Regression cases for release tag parsing in this fork's GitHub repository. */
final class ReleaseUpdateTest {
    public static void main(String[] args) {
        forkTagsAreNewer();
        upstreamTagsStillWork();
        sameVersionIsNotAnUpdate();
        malformedTagsAreIgnored();
        prereleaseInstallCanTakeStable();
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

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
