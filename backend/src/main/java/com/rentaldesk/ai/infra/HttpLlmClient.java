package com.rentaldesk.ai.infra;

import com.rentaldesk.ai.domain.FallbackReason;
import com.rentaldesk.ai.domain.LlmClient;
import com.rentaldesk.ai.domain.LlmException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Sends a JSON request and limits the whole exchange, body included, to the timeout. */
abstract class HttpLlmClient implements LlmClient {

  static final int MAX_OUTPUT_TOKENS = 1024;

  private static final int TOO_MANY_REQUESTS = 429;
  private static final int SERVER_ERROR = 500;
  private static final int OK = 200;

  private final HttpClient http;
  private final JsonMapper json;
  private final Duration timeout;
  private final String model;

  HttpLlmClient(HttpClient http, JsonMapper json, Duration timeout, String model) {
    this.http = http;
    this.json = json;
    this.timeout = timeout;
    this.model = model;
  }

  @Override
  public String model() {
    return model;
  }

  JsonNode post(String url, Map<String, String> headers, Object body) {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create(url))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
    headers.forEach(request::header);
    CompletableFuture<HttpResponse<String>> call =
        http.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    try {
      return read(call.get(timeout.toMillis(), TimeUnit.MILLISECONDS));
    } catch (TimeoutException e) {
      call.cancel(true);
      throw new LlmException(FallbackReason.TIMEOUT, false, e);
    } catch (ExecutionException e) {
      throw new LlmException(FallbackReason.PROVIDER_ERROR, true, e.getCause());
    } catch (InterruptedException e) {
      call.cancel(true);
      Thread.currentThread().interrupt();
      throw new LlmException(FallbackReason.PROVIDER_ERROR, false, e);
    }
  }

  private JsonNode read(HttpResponse<String> response) {
    if (response.statusCode() == TOO_MANY_REQUESTS) {
      throw new LlmException(FallbackReason.RATE_LIMITED, false, null);
    }
    if (response.statusCode() != OK) {
      throw new LlmException(
          FallbackReason.PROVIDER_ERROR, response.statusCode() >= SERVER_ERROR, null);
    }
    try {
      return json.readTree(response.body());
    } catch (JacksonException e) {
      throw new LlmException(FallbackReason.INVALID_OUTPUT, true, e);
    }
  }

  static Completion completion(JsonNode text, JsonNode inputTokens, JsonNode outputTokens) {
    if (!text.isString()) {
      throw new LlmException(FallbackReason.INVALID_OUTPUT, true, null);
    }
    return new Completion(text.asString(), count(inputTokens), count(outputTokens));
  }

  private static Integer count(JsonNode tokens) {
    return tokens.isIntegralNumber() ? tokens.asInt() : null;
  }
}
