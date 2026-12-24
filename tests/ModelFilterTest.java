package io.github.an8andex.hyperdigest;

/** Offline checks for downloadable model file filtering. */
final class ModelFilterTest {
    public static void main(String[] args) {
        require(ModelCatalog.shouldDownloadFile("llm.mnn.weight"), "mnn weight allowed");
        require(ModelCatalog.shouldDownloadFile("sub/config.json"), "nested config allowed");
        require(!ModelCatalog.shouldDownloadFile("../x"), "traversal rejected");
        require(!ModelCatalog.shouldDownloadFile("/abs.bin"), "absolute rejected");
        require(!ModelCatalog.shouldDownloadFile("a\\\\b.bin"), "backslash rejected");
        require(!ModelCatalog.shouldDownloadFile(".hidden"), "hidden rejected");
        require(!ModelCatalog.shouldDownloadFile("README.md"), "readme rejected");
        require(!ModelCatalog.shouldDownloadFile("pic.png"), "image rejected");
        System.out.println("ModelFilterTest passed");
    }
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
