package com.sauti.integration;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The authentication a workspace chose for its custom webhook, as request headers. During-call and
 * post-call requests both use it, so the same endpoint sees the same credentials either way.
 */
final class CustomWebhookAuth {
    private CustomWebhookAuth() {}

    /** Headers for the chosen auth type. The HMAC signature covers exactly {@code body}. */
    static Map<String, String> headers(Map<String, Object> configuration, Map<String, Object> credentials,
                                       byte[] body) {
        var headers = new LinkedHashMap<String, String>();
        switch (text(configuration.get("authType"))) {
            case "bearer" -> headers.put("Authorization", "Bearer " + secret(credentials, "authToken"));
            case "api_key" -> headers.put("X-API-Key", secret(credentials, "apiKey"));
            case "hmac", "hmac_sha256" -> headers.put("X-Sauti-Signature",
                    "sha256=" + sign(secret(credentials, "hmacSecret"), body));
            default -> { }
        }
        return headers;
    }

    private static String sign(String secret, byte[] body) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getEncoder().encodeToString(mac.doFinal(body));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Could not sign the webhook request", exception);
        }
    }

    private static String secret(Map<String, Object> credentials, String key) {
        var value = text(credentials.get(key));
        if (value.isBlank()) {
            throw new PermanentDeliveryFailure("The webhook's " + key + " is missing. Add it in Integrations.");
        }
        return value;
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }
}
