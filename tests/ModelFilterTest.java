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
        pinnedRevisions();
        System.out.println("ModelFilterTest passed");
    }

    private static void pinnedRevisions() {
        for (ModelCatalog.ModelSpec spec : ModelCatalog.PRESETS) {
            String ms = ModelCatalog.modelScopeRevision(spec);
            String hf = ModelCatalog.huggingFaceRevision(spec);
            require(ms != null && ms.matches("[0-9a-f]{40}"), spec.id + " has a pinned ModelScope commit");
            require(hf != null && hf.matches("[0-9a-f]{40}"), spec.id + " has a pinned HF commit");
            String tree = ModelCatalog.modelScopeTreeUrl(spec);
            String file = ModelCatalog.modelScopeFileUrl(spec, "config.json");
            String hfTree = ModelCatalog.huggingFaceTreeUrl(Config.DOWNLOAD_SOURCE_HUGGINGFACE, spec, "");
            String hfFile = ModelCatalog.huggingFaceFileUrl(Config.DOWNLOAD_SOURCE_HUGGINGFACE, spec, "config.json");
            require(tree.contains(ms) && file.contains(ms), spec.id + " ModelScope URLs use the pinned commit");
            require(hfTree.contains(hf) && hfFile.contains(hf), spec.id + " HF URLs use the pinned commit");
            for (String url : new String[]{tree, file, hfTree, hfFile}) {
                require(!url.endsWith("/master") && !url.endsWith("/main")
                        && !url.contains("Revision=master") && !url.contains("Revision=main")
                        && !url.contains("/master/") && !url.contains("/main/"),
                        "mutable branch in URL: " + url);
            }
        }
    }
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
