package com.rentaldesk.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rentaldesk.ai.domain.AiGateway;
import com.rentaldesk.ai.domain.FallbackReason;
import com.rentaldesk.ai.domain.LlmClient;
import com.rentaldesk.ai.infra.AiRepository;
import com.rentaldesk.ai.infra.LlmConfig;
import com.rentaldesk.common.domain.AppProperties;
import com.rentaldesk.common.domain.TimeSource;
import com.rentaldesk.support.Api;
import com.rentaldesk.support.MutableClock;
import java.time.Duration;
import java.util.List;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;

class AiGatewayTest {

  private static final AiGateway.Task TASK =
      new AiGateway.Task(
          new LlmClient.Prompt("Answer", "text"),
          Api.JSON.readTree("{\"type\": \"object\", \"required\": [\"ok\"]}"),
          "key",
          value -> true);

  private final MutableClock clock = new MutableClock();
  private final LlmClient client = mock(LlmClient.class);
  private final AiRepository repository = mock(AiRepository.class);

  private AiGateway gateway(int perMinute) {
    when(client.isConfigured()).thenReturn(true);
    return new AiGateway(
        client,
        repository,
        Api.JSON,
        new TimeSource(clock),
        clock,
        new AppProperties(
            "jdbc:test",
            "a-secret-only-for-tests-0123456789abcdef",
            List.of(),
            "",
            true,
            null,
            settings("gemini", perMinute),
            null));
  }

  private static AppProperties.Llm settings(String provider, int perMinute) {
    return new AppProperties.Llm(provider, "key", null, 1, perMinute, "", "", "");
  }

  @Test
  void stopsCallingWhenTheQuotaIsUsedUp() {
    AiGateway gateway = gateway(2);
    when(client.complete(any(), any()))
        .thenReturn(new LlmClient.Completion("{\"ok\": true}", 1, 1));

    assertThat(gateway.ask(TASK).reason()).isNull();
    assertThat(gateway.ask(TASK).reason()).isNull();
    assertThat(gateway.ask(TASK).reason()).isEqualTo(FallbackReason.RATE_LIMITED);
    verify(client, times(2)).complete(any(), any());

    clock.advance(Duration.ofSeconds(31));
    assertThat(gateway.ask(TASK).reason()).isNull();
  }

  @Test
  void aRetryAlsoCountsAgainstTheQuota() {
    AiGateway gateway = gateway(1);
    when(client.complete(any(), any())).thenReturn(new LlmClient.Completion("no json", 1, 1));

    assertThat(gateway.ask(TASK).reason()).isEqualTo(FallbackReason.INVALID_OUTPUT);
    verify(client, times(1)).complete(any(), any());
    verify(repository, never()).cache(any(), any(), any(), any());
  }

  @Test
  void anUnknownProviderStopsTheStart() {
    Assertions.assertThatThrownBy(() -> LlmConfig.create(settings("other", 1), Api.JSON))
        .hasMessageContaining("LLM_PROVIDER");
  }
}
