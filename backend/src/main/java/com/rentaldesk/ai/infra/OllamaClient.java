package com.rentaldesk.ai.infra;

import com.rentaldesk.common.domain.AppProperties.Llm;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A model on an Ollama server, usually on the same machine. It needs no key. */
class OllamaClient extends HttpLlmClient {

  static final String DEFAULT_MODEL = "llama3.2";

  private final Llm settings;

  OllamaClient(HttpClient http, JsonMapper json, Llm settings, String model) {
    super(http, json, Duration.ofSeconds(settings.timeoutSeconds()), model);
    this.settings = settings;
  }

  @Override
  public String provider() {
    return "ollama";
  }

  @Override
  public boolean isConfigured() {
    return settings.ollamaBaseUrl() != null && !settings.ollamaBaseUrl().isBlank();
  }

  @Override
  public Completion complete(Prompt prompt, JsonNode schema) {
    JsonNode answer =
        post(
            settings.ollamaBaseUrl() + "/api/chat",
            Map.of(),
            Map.of(
                "model",
                model(),
                "stream",
                false,
                "format",
                schema,
                "options",
                Map.of("temperature", 0, "num_predict", MAX_OUTPUT_TOKENS),
                "messages",
                List.of(
                    Map.of("role", "system", "content", prompt.instruction()),
                    Map.of("role", "user", "content", prompt.input()))));
    return completion(
        answer.path("message").path("content"),
        answer.path("prompt_eval_count"),
        answer.path("eval_count"));
  }
}
