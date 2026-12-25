package com.rentaldesk.ai.infra;

import com.rentaldesk.common.domain.AppProperties.Llm;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Groq through its chat completions API. */
class GroqClient extends HttpLlmClient {

  static final String DEFAULT_MODEL = "openai/gpt-oss-20b";

  private static final String REASONING_MODELS = "openai/gpt-oss-";

  private final Llm settings;

  GroqClient(HttpClient http, JsonMapper json, Llm settings, String model) {
    super(http, json, Duration.ofSeconds(settings.timeoutSeconds()), model);
    this.settings = settings;
  }

  @Override
  public String provider() {
    return "groq";
  }

  @Override
  public boolean isConfigured() {
    return settings.apiKey() != null && !settings.apiKey().isBlank();
  }

  @Override
  public Completion complete(Prompt prompt, JsonNode schema) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("model", model());
    body.put("temperature", 0);
    body.put("max_completion_tokens", MAX_OUTPUT_TOKENS);
    body.put("response_format", Map.of("type", "json_object"));
    body.put(
        "messages",
        List.of(
            Map.of("role", "system", "content", prompt.instruction()),
            Map.of("role", "user", "content", prompt.input())));
    if (model().startsWith(REASONING_MODELS)) {
      body.put("reasoning_effort", "low");
      body.put("include_reasoning", false);
    }
    JsonNode answer =
        post(
            settings.groqBaseUrl() + "/v1/chat/completions",
            Map.of("Authorization", "Bearer " + settings.apiKey()),
            body);
    JsonNode usage = answer.path("usage");
    return completion(
        answer.path("choices").path(0).path("message").path("content"),
        usage.path("prompt_tokens"),
        usage.path("completion_tokens"));
  }
}
