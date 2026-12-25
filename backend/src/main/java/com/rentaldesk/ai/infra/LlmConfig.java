package com.rentaldesk.ai.infra;

import com.rentaldesk.ai.domain.LlmClient;
import com.rentaldesk.common.domain.AppProperties;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Locale;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
public class LlmConfig {

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(4);

  @Bean
  LlmClient llmClient(AppProperties properties, JsonMapper json) {
    return create(properties.llm(), json);
  }

  /** Chooses the provider by name. An unknown name stops the start instead of being ignored. */
  public static LlmClient create(AppProperties.Llm settings, JsonMapper json) {
    HttpClient http = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
    return switch (settings.provider().toLowerCase(Locale.ROOT)) {
      case "gemini" ->
          new GeminiClient(http, json, settings, model(settings, GeminiClient.DEFAULT_MODEL));
      case "groq" ->
          new GroqClient(http, json, settings, model(settings, GroqClient.DEFAULT_MODEL));
      case "ollama" ->
          new OllamaClient(http, json, settings, model(settings, OllamaClient.DEFAULT_MODEL));
      default -> throw new IllegalArgumentException("LLM_PROVIDER must be gemini, groq or ollama");
    };
  }

  private static String model(AppProperties.Llm settings, String defaultModel) {
    return settings.model() == null || settings.model().isBlank() ? defaultModel : settings.model();
  }
}
