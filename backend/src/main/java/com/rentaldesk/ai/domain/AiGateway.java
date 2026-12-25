package com.rentaldesk.ai.domain;

import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import com.rentaldesk.ai.domain.LlmClient.Completion;
import com.rentaldesk.ai.domain.LlmClient.Prompt;
import com.rentaldesk.ai.infra.AiRepository;
import com.rentaldesk.common.domain.AppProperties;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.common.domain.TokenBucket;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Predicate;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The single way to a language model: cache, quota, at most one retry, schema validation and call
 * log. Problems of the provider are a normal result, never an exception.
 */
@Component
public class AiGateway {

  private static final Duration CACHE_LIFETIME = Duration.ofHours(24);
  private static final int MAX_ATTEMPTS = 2;
  private static final int NANOS_PER_MILLI = 1_000_000;

  private final LlmClient client;
  private final AiRepository repository;
  private final JsonMapper json;
  private final TimeSource time;
  private final TokenBucket quota;

  public AiGateway(
      LlmClient client,
      AiRepository repository,
      JsonMapper json,
      TimeSource time,
      Clock clock,
      AppProperties properties) {
    this.client = client;
    this.repository = repository;
    this.json = json;
    this.time = time;
    this.quota =
        new TokenBucket(Math.max(1, properties.llm().maxPerMinute()), Duration.ofMinutes(1), clock);
  }

  /** A task for the model. The check covers rules that a schema cannot express. */
  public record Task(Prompt prompt, JsonNode schema, String cacheKey, Predicate<JsonNode> check) {}

  /** Either a valid value or the reason why there is none. */
  public record Answer(JsonNode value, FallbackReason reason) {

    public Optional<JsonNode> optional() {
      return Optional.ofNullable(value);
    }
  }

  /** Identifies the model in cache keys. */
  public String modelId() {
    return client.provider() + "/" + client.model();
  }

  public Answer ask(Task task) {
    long start = System.nanoTime();
    Optional<String> cached = repository.cached(task.cacheKey(), time.now());
    if (cached.isPresent()) {
      log("SUCCESS", true, start, null);
      return new Answer(json.readTree(cached.get()), null);
    }
    if (!client.isConfigured()) {
      return new Answer(null, FallbackReason.NOT_CONFIGURED);
    }
    FallbackReason reason = FallbackReason.RATE_LIMITED;
    for (int attempt = 1; attempt <= MAX_ATTEMPTS && quota.tryTake(); attempt++) {
      try {
        JsonNode value = attempt(task);
        repository.cache(
            task.cacheKey(),
            json.writeValueAsString(value),
            time.now(),
            time.now().plus(CACHE_LIFETIME));
        return new Answer(value, null);
      } catch (LlmException e) {
        reason = e.reason();
        if (!e.isRetryable()) {
          break;
        }
      }
    }
    return new Answer(null, reason);
  }

  private JsonNode attempt(Task task) {
    long start = System.nanoTime();
    Completion completion = null;
    try {
      completion = client.complete(task.prompt(), task.schema());
      JsonNode value = validate(completion.text(), task);
      log("SUCCESS", false, start, completion);
      return value;
    } catch (LlmException e) {
      log(e.reason().name(), false, start, completion);
      throw e;
    }
  }

  private JsonNode validate(String text, Task task) {
    JsonNode value;
    try {
      value = json.readTree(withoutCodeFence(text));
    } catch (JacksonException e) {
      throw new LlmException(FallbackReason.INVALID_OUTPUT, true, e);
    }
    Schema schema =
        SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
            .getSchema(task.schema());
    if (!schema.validate(value).isEmpty() || !task.check().test(value)) {
      throw new LlmException(FallbackReason.INVALID_OUTPUT, true, null);
    }
    return value;
  }

  static String withoutCodeFence(String text) {
    String trimmed = text.strip();
    if (!trimmed.startsWith("```")) {
      return trimmed;
    }
    return trimmed.replaceFirst("^```[a-zA-Z]*\\s*", "").replaceFirst("\\s*```$", "");
  }

  private void log(String outcome, boolean cacheHit, long start, Completion completion) {
    repository.log(
        new AiRepository.Call(
            client,
            outcome,
            cacheHit,
            (System.nanoTime() - start) / NANOS_PER_MILLI,
            completion == null ? null : completion.inputTokens(),
            completion == null ? null : completion.outputTokens()),
        time.now());
  }
}
