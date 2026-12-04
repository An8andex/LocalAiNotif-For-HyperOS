package io.github.internetbugs.localainotif;

public final class SummaryApiAddressTest {
    public static void main(String[] args) throws Exception {
        expect("https://api.example.invalid", "https://api.example.invalid/v1/chat/completions");
        expect("https://api.example.invalid/", "https://api.example.invalid/v1/chat/completions");
        expect(" https://api.example.invalid:8443/v1/ ",
                "https://api.example.invalid:8443/v1/chat/completions");
        expect("https://api.example.invalid/v1/chat/completions",
                "https://api.example.invalid/v1/chat/completions");
        expect("https://api.example.invalid/proxy/v2/generate",
                "https://api.example.invalid/proxy/v2/generate");
        reject("http://api.example.invalid");
        reject("https://name@api.example.invalid/v1");
        reject("https://api.example.invalid/v1?secret=value");
        reject("https://api.example.invalid/v1#part");
        reject("https://invalid host/v1");
        String endpoint = "https://api.example.invalid/v1/chat/completions";
        if (!SummaryApiClient.sameOrigin(endpoint, "https://API.example.invalid:443/v2/generate")) {
            throw new AssertionError("Same host and effective port should retain the key");
        }
        if (SummaryApiClient.sameOrigin(endpoint, "https://api.example.invalid:8443/v1/chat/completions")
                || SummaryApiClient.sameOrigin(endpoint, "https://other.example.invalid/v1/chat/completions")) {
            throw new AssertionError("A different host or port must not reuse the key");
        }
        System.out.println("SummaryApiAddressTest passed");
    }

    private static void expect(String input, String expected) throws Exception {
        String actual = SummaryApiClient.validateUrl(input);
        if (!expected.equals(actual)) throw new AssertionError(input + " normalized to " + actual);
    }

    private static void reject(String input) throws Exception {
        try {
            SummaryApiClient.validateUrl(input);
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Accepted invalid API address: " + input);
    }
}
