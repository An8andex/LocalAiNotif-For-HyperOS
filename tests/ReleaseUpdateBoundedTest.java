package io.github.an8andex.hyperdigest;

import java.io.ByteArrayInputStream;
import java.io.IOException;

/** Offline checks for bounded release metadata reads. */
final class ReleaseUpdateBoundedTest {
    public static void main(String[] args) throws Exception {
        require(ReleaseUpdate.readBounded(new ByteArrayInputStream("abc".getBytes()), 3).length == 3,
                "exact cap accepted");
        try {
            ReleaseUpdate.readBounded(new ByteArrayInputStream("abcd".getBytes()), 3);
            throw new AssertionError("over cap rejected");
        } catch (IOException expected) {
        }
        System.out.println("ReleaseUpdateBoundedTest passed");
    }
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
