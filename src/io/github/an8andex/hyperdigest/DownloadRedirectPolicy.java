package io.github.an8andex.hyperdigest;

import java.net.MalformedURLException;
import java.net.URL;
import java.util.Locale;
import java.util.Set;

/** Redirect allowlist for model downloads; hosts were verified with real endpoint probes. */
final class DownloadRedirectPolicy {
    private static final Set<String> ALLOWED_REDIRECT_HOSTS = Set.of(
            "www.modelscope.cn", "modelscope.cn", "cdn-lfs-cn-1.modelscope.cn",
            "huggingface.co", "hf-mirror.com", "us.aws.cdn.hf.co");

    private DownloadRedirectPolicy() {}

    static boolean isAllowed(URL base, String location) {
        if (base == null || location == null || location.isEmpty()) return false;
        try {
            URL next = new URL(base, location);
            return "https".equalsIgnoreCase(next.getProtocol()) && next.getHost() != null
                    && ALLOWED_REDIRECT_HOSTS.contains(next.getHost().toLowerCase(Locale.ROOT));
        } catch (MalformedURLException invalid) {
            return false;
        }
    }
}
