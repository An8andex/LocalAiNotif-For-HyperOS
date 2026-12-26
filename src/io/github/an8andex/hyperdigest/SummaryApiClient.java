package io.github.an8andex.hyperdigest;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.security.KeyStore;

/** Bounded OpenAI-compatible chat-completions client. Never logs request or credential data. */
final class SummaryApiClient {
    static final String KEY_ENCRYPTED = "api_key_encrypted";
    private static final String KEY_ALIAS = "localainotif-summary-api-v1";
    private static final int MAX_REQUEST_BYTES = 48 * 1024;
    private static final int MAX_RESPONSE_BYTES = 32 * 1024;
    private static final int CONNECT_TIMEOUT_MS = 5_000;
    private static final int READ_TIMEOUT_MS = 12_000;

    static final class Settings {
        final String url, model, prompt;
        final int maxTokens;
        final float temperature;
        final boolean noThink;
        final boolean privacyMask;
        Settings(String url, String model, String prompt, int maxTokens, float temperature,
                boolean noThink, boolean privacyMask) {
            this.url = url; this.model = model; this.prompt = prompt;
            this.maxTokens = maxTokens; this.temperature = temperature; this.noThink = noThink;
            this.privacyMask = privacyMask;
        }

        Settings withMaxTokens(int tokens) {
            return new Settings(url, model, prompt, tokens, temperature, noThink, privacyMask);
        }
    }

    private SummaryApiClient() {}

    static String validateUrl(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.length() > 2048) throw new IllegalArgumentException("API URL too long");
        URI uri;
        try {
            uri = new URI(value);
        } catch (java.net.URISyntaxException invalid) {
            throw new IllegalArgumentException("Invalid API URL");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || uri.getPort() == 0 || uri.getPort() > 65535) {
            throw new IllegalArgumentException("API URL must be HTTPS without credentials, query, or fragment");
        }
        String path = uri.getRawPath();
        String origin = "https://" + uri.getRawAuthority();
        if (path.isEmpty() || "/".equals(path)) return origin + "/v1/chat/completions";
        if ("/v1".equals(path) || "/v1/".equals(path)) return origin + "/v1/chat/completions";
        return origin + path;
    }

    static boolean sameOrigin(String first, String second) {
        URI a = URI.create(first);
        URI b = URI.create(second);
        return a.getHost() != null && a.getHost().equalsIgnoreCase(b.getHost())
                && (a.getPort() < 0 ? 443 : a.getPort()) == (b.getPort() < 0 ? 443 : b.getPort());
    }

    static String summarize(Settings settings, String apiKey, String systemPrompt,
            String userPrompt) throws Exception {
        return summarize(settings, apiKey, systemPrompt, userPrompt, true);
    }

    static String summarize(Settings settings, String apiKey, String systemPrompt,
            String userPrompt, boolean preserveAllTokens) throws Exception {
        if (apiKey == null || apiKey.isEmpty()) throw new IllegalStateException("API key is not configured");
        PrivacyMask mask = new PrivacyMask(settings.privacyMask);
        return PrivacyMask.maskAndCall(mask, systemPrompt, userPrompt, preserveAllTokens,
                (maskedSystem, maskedUser) -> summarizeTransport(settings, apiKey, maskedSystem, maskedUser));
    }

    private static String summarizeTransport(Settings settings, String apiKey, String systemPrompt,
            String userPrompt) throws Exception {
        try {
            return summarizeOnce(settings, apiKey, systemPrompt, userPrompt, settings.noThink ? 2 : 0);
        } catch (Rejected rejection) {
            if (!settings.noThink) throw rejection;
            // A strict gateway can answer 400/422 for the thinking switches; retry without them.
            return summarizeOnce(settings, apiKey, systemPrompt, userPrompt, 0);
        }
    }

    /** The server rejected the request schema, not the content. */
    static final class Rejected extends Exception {
        Rejected(int status) { super("API HTTP status " + status); }
    }

    private static String summarizeOnce(Settings settings, String apiKey, String systemPrompt,
            String userPrompt, int thinkingLevel) throws Exception {
        JSONObject body = new JSONObject().put("model", settings.model)
                .put("max_tokens", settings.maxTokens).put("temperature", settings.temperature)
                .put("messages", new JSONArray()
                        .put(new JSONObject().put("role", "system").put("content", systemPrompt))
                        .put(new JSONObject().put("role", "user").put("content", userPrompt)));
        if (thinkingLevel >= 1) {
            body.put("chat_template_kwargs", new JSONObject().put("enable_thinking", false));
        }
        if (thinkingLevel >= 2) {
            body.put("thinking", new JSONObject().put("type", "disabled"));
        }
        byte[] payload = body.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (payload.length > MAX_REQUEST_BYTES) throw new IllegalArgumentException("request too large");
        HttpURLConnection connection = (HttpURLConnection) new URL(validateUrl(settings.url)).openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("Authorization", "Bearer " + apiKey);
            connection.setFixedLengthStreamingMode(payload.length);
            try (OutputStream output = connection.getOutputStream()) { output.write(payload); }
            int status = connection.getResponseCode();
            InputStream stream = status >= 200 && status < 300
                    ? connection.getInputStream() : connection.getErrorStream();
            byte[] response = readBounded(stream, MAX_RESPONSE_BYTES);
            if (status == 400 || status == 404 || status == 415 || status == 422) {
                throw new Rejected(status);
            }
            if (status < 200 || status >= 300) {
                throw new IllegalStateException("API HTTP status " + status);
            }
            JSONObject json = new JSONObject(new String(response, java.nio.charset.StandardCharsets.UTF_8));
            String answer = json.getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").optString("content", "");
            if (answer.length() > 8000) throw new IllegalArgumentException("response too large");
            return stripThinking(answer);
        } finally {
            connection.disconnect();
        }
    }

    /** Drops reasoning blocks that leak into content when a gateway ignores the switches. */
    static String stripThinking(String text) {
        if (text == null) return "";
        String out = text;
        for (int guard = 0; guard < 4; guard++) {
            int start = out.toLowerCase(java.util.Locale.ROOT).indexOf("<think");
            if (start < 0) break;
            int close = out.toLowerCase(java.util.Locale.ROOT).indexOf("</think", start);
            if (close < 0) { out = out.substring(0, start); break; }
            int end = out.indexOf('>', close);
            out = out.substring(0, start) + (end < 0 ? "" : out.substring(end + 1));
        }
        return out.trim();
    }

    private static byte[] readBounded(InputStream stream, int cap) throws Exception {
        if (stream == null) return new byte[0];
        try (InputStream in = stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = in.read(buffer)) >= 0) {
                if (out.size() + count > cap) throw new IllegalArgumentException("response too large");
                out.write(buffer, 0, count);
            }
            return out.toByteArray();
        }
    }

    static String encryptApiKey(String value) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(KEY_ALIAS)) {
            javax.crypto.KeyGenerator generator = javax.crypto.KeyGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true).build());
            generator.generateKey();
        }
        java.security.Key key = store.getKey(KEY_ALIAS, null);
        javax.crypto.Cipher cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, key);
        byte[] encrypted = cipher.doFinal(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String packed = android.util.Base64.encodeToString(cipher.getIV(), android.util.Base64.NO_WRAP)
                + ":" + android.util.Base64.encodeToString(encrypted, android.util.Base64.NO_WRAP);
        return packed;
    }

    static String decryptApiKey(String packed) throws Exception {
        if (packed.isEmpty()) return "";
        int split = packed.indexOf(':');
        if (split <= 0) return "";
        byte[] iv = android.util.Base64.decode(packed.substring(0, split), android.util.Base64.NO_WRAP);
        byte[] encrypted = android.util.Base64.decode(packed.substring(split + 1), android.util.Base64.NO_WRAP);
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        javax.crypto.Cipher cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(javax.crypto.Cipher.DECRYPT_MODE, store.getKey(KEY_ALIAS, null),
                new javax.crypto.spec.GCMParameterSpec(128, iv));
        return new String(cipher.doFinal(encrypted), java.nio.charset.StandardCharsets.UTF_8);
    }
}
