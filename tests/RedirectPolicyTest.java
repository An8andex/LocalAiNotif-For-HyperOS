package io.github.an8andex.hyperdigest;

import java.net.URL;

/** Offline checks for download redirect allowlist. */
final class RedirectPolicyTest {
    public static void main(String[] args) throws Exception {
        URL base = new URL("https://www.modelscope.cn/api/v1/models/MNN/Qwen3.5-2B-MNN/repo");
        require(DownloadRedirectPolicy.isAllowed(base, "https://cdn-lfs-cn-1.modelscope.cn/x"), "ms cdn allowed");
        require(DownloadRedirectPolicy.isAllowed(base, "https://huggingface.co/x"), "hf allowed");
        require(!DownloadRedirectPolicy.isAllowed(base, "http://huggingface.co/x"), "http downgrade rejected");
        require(!DownloadRedirectPolicy.isAllowed(base, "https://evil.example/x"), "unknown host rejected");
        require(!DownloadRedirectPolicy.isAllowed(base, "file:///etc/hosts"), "file scheme rejected");
        System.out.println("RedirectPolicyTest passed");
    }
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
