package com.rentaldesk.ai.infra;

import com.rentaldesk.common.domain.AppProperties.Llm;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Google Gemini through its REST API. */
class GeminiClient extends HttpLlmClient {

  static final String DEFAULT_MODEL = "gemini-3.5-flash-lite";

  /** Models before version 3 refuse a thinking level. */
  private static final String OLDER_MODELS = "gemini-(1|2)\\..*";

  private final Llm settings;

  GeminiClient(HttpClient http, JsonMapper json, Llm settings, String model) {
    super(http, json, Duration.ofSeconds(settings.timeoutSeconds()), model);
    this.settings = settings;
  }

  @Override
  public String provider() {
    return "gemini";
  }

  @Override
  public boolean isConfigured() {
    return settings.apiKey() != null && !settings.apiKey().isBlank();
  }

  @Override
  public Completion complete(Prompt prompt, JsonNode schema) {
    Map<String, Object> generation = new LinkedHashMap<>();
    generation.put("temperature", 0);
    generation.put("maxOutputTokens", MAX_OUTPUT_TOKENS);
    generation.put("responseMimeType", "application/json");
    if (!model().matches(OLDER_MODELS)) {
      generation.put("thinkingConfig", Map.of("thinkingLevel", "MINIMAL"));
    }
    JsonNode answer =
        post(
            settings.geminiBaseUrl() + "/v1beta/models/" + model() + ":generateContent",
            Map.of("x-goog-api-key", settings.apiKey()),
            Map.of(
                "systemInstruction",
                Map.of("parts", List.of(Map.of("text", prompt.instruction()))),
                "contents",
                List.of(Map.of("role", "user", "parts", List.of(Map.of("text", prompt.input())))),
                "generationConfig",
                generation));
    JsonNode usage = answer.path("usageMetadata");
    return completion(
        answer.path("candidates").path(0).path("content").path("parts").path(0).path("text"),
        usage.path("promptTokenCount"),
        usage.path("candidatesTokenCount"));
  }
}
