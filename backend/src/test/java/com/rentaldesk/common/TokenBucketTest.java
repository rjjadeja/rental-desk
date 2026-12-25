package com.rentaldesk.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.rentaldesk.common.domain.TokenBucket;
import com.rentaldesk.support.MutableClock;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class TokenBucketTest {

  private final MutableClock clock = new MutableClock();

  @Test
  void allowsABurstAndRefillsEvenly() {
    TokenBucket bucket = new TokenBucket(5, Duration.ofHours(1), clock);
    for (int i = 0; i < 5; i++) {
      assertThat(bucket.tryTake()).isTrue();
    }
    assertThat(bucket.tryTake()).isFalse();
    assertThat(bucket.secondsUntilNext()).isBetween(700L, 720L);

    clock.advance(Duration.ofMinutes(12));

    assertThat(bucket.tryTake()).isTrue();
    assertThat(bucket.tryTake()).isFalse();
  }

  @Test
  void neverHoldsMoreThanItsCapacity() {
    TokenBucket bucket = new TokenBucket(2, Duration.ofMinutes(1), clock);
    clock.advance(Duration.ofDays(1));

    assertThat(bucket.idleFor(Duration.ofHours(1))).isTrue();
    assertThat(bucket.tryTake()).isTrue();
    assertThat(bucket.tryTake()).isTrue();
    assertThat(bucket.tryTake()).isFalse();
    assertThat(bucket.idleFor(Duration.ofHours(1))).isFalse();
  }
}
