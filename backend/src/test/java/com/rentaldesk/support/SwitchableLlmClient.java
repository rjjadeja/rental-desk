package com.rentaldesk.support;

import com.rentaldesk.ai.domain.LlmClient;
import com.rentaldesk.ai.infra.LlmConfig;
import com.rentaldesk.common.domain.AppProperties;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Lets a test choose the provider. It uses the real clients against the stub server. */
public final class SwitchableLlmClient implements LlmClient {

  private final LlmStub stub;
  private final JsonMapper json;
  private volatile LlmClient current;

  public SwitchableLlmClient(LlmStub stub, JsonMapper json) {
    this.stub = stub;
    this.json = json;
    use("gemini", "");
  }

  /** An empty key means that the provider is not configured. */
  public void use(String provider, String apiKey) {
    current =
        LlmConfig.create(
            new AppProperties.Llm(
                provider, apiKey, "", 1, 1000, stub.url(), stub.url(), stub.url()),
            json);
  }

  @Override
  public String provider() {
    return current.provider();
  }

  @Override
  public String model() {
    return current.model();
  }

  @Override
  public boolean isConfigured() {
    return current.isConfigured();
  }

  @Override
  public Completion complete(Prompt prompt, JsonNode schema) {
    return current.complete(prompt, schema);
  }
}
