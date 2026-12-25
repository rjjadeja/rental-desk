package com.rentaldesk.common.domain;

import java.time.Clock;
import java.time.Duration;

/** Allows bursts up to the capacity and refills evenly over the period. */
public final class TokenBucket {

  private static final long MILLIS_PER_SECOND = 1000;

  private final int capacity;
  private final long millisPerToken;
  private final Clock clock;
  private long tokens;
  private long refilledAt;
  private long usedAt;

  public TokenBucket(int capacity, Duration period, Clock clock) {
    this.capacity = capacity;
    this.millisPerToken = period.toMillis() / capacity;
    this.clock = clock;
    this.tokens = capacity;
    this.refilledAt = clock.millis();
    this.usedAt = refilledAt;
  }

  public synchronized boolean tryTake() {
    refill();
    usedAt = clock.millis();
    if (tokens == 0) {
      return false;
    }
    tokens--;
    return true;
  }

  public synchronized long secondsUntilNext() {
    refill();
    if (tokens > 0) {
      return 0;
    }
    long wait = refilledAt + millisPerToken - clock.millis();
    return Math.max(1, Math.ceilDiv(wait, MILLIS_PER_SECOND));
  }

  public synchronized boolean idleFor(Duration duration) {
    return clock.millis() - usedAt >= duration.toMillis();
  }

  private void refill() {
    long earned = Math.max(0, (clock.millis() - refilledAt) / millisPerToken);
    if (tokens + earned >= capacity) {
      tokens = capacity;
      refilledAt = clock.millis();
    } else {
      tokens += earned;
      refilledAt += earned * millisPerToken;
    }
  }
}
