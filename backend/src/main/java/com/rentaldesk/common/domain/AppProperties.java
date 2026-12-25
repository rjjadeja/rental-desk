package com.rentaldesk.common.domain;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Settings of the application. The environment variables are described in .env.example. */
@ConfigurationProperties("rental-desk")
public record AppProperties(
    String databaseUrl,
    String jwtSecret,
    List<String> corsAllowedOrigins,
    String clientIpHeader,
    boolean rateLimitEnabled,
    Demo demo,
    Llm llm,
    Jobs jobs) {

  private static final int MIN_SECRET_BYTES = 32;

  public AppProperties {
    if (databaseUrl == null || databaseUrl.isBlank()) {
      throw new IllegalArgumentException("DATABASE_URL is required");
    }
    if (jwtSecret == null || jwtSecret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
      throw new IllegalArgumentException("JWT_SECRET must have at least 32 bytes");
    }
  }

  public record Demo(boolean enabled, String resetCron) {}

  public record Llm(
      String provider,
      String apiKey,
      String model,
      int timeoutSeconds,
      int maxPerMinute,
      String ollamaBaseUrl,
      String geminiBaseUrl,
      String groqBaseUrl) {}

  public record Jobs(boolean enabled) {}
}
