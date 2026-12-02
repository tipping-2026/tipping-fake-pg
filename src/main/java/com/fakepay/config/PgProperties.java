package com.fakepay.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "pg")
public record PgProperties(
        String sharedSecret,
        String callbackUrl,
        int hangSeconds,
        Callback callback) {

    public record Callback(int timeoutMs, List<Long> retryDelaysMs) {
    }
}
