package com.rentaldesk.common.api;

import com.rentaldesk.common.domain.AppProperties;
import com.rentaldesk.common.domain.ErrorCode;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.common.domain.TokenBucket;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Token buckets in memory. One instance of the application is assumed. */
@Component
public class RateLimiter {

  static final String RETRY_AFTER = "retryAfter";

  private static final Duration IDLE = Duration.ofHours(1);

  private final Map<String, TokenBucket> buckets = new ConcurrentHashMap<>();
  private final Clock clock;
  private final boolean enabled;

  public RateLimiter(Clock clock, AppProperties properties) {
    this.clock = clock;
    this.enabled = properties.rateLimitEnabled();
  }

  /** What is limited, and how many requests are allowed per period. */
  public enum Scope {
    LOGIN(10, Duration.ofMinutes(1)),
    REFRESH(30, Duration.ofMinutes(1)),
    SIGNUP(5, Duration.ofHours(1)),
    READ(60, Duration.ofMinutes(1)),
    BOOKING_REQUEST(5, Duration.ofHours(1)),
    ENQUIRY(20, Duration.ofMinutes(1));

    private final int capacity;
    private final Duration period;

    Scope(int capacity, Duration period) {
      this.capacity = capacity;
      this.period = period;
    }
  }

  public void check(Scope scope, String client) {
    if (!enabled) {
      return;
    }
    TokenBucket bucket =
        buckets.computeIfAbsent(
            scope + ":" + client, key -> new TokenBucket(scope.capacity, scope.period, clock));
    if (!bucket.tryTake()) {
      throw new ProblemException(ErrorCode.RATE_LIMITED, "Wait a moment before the next request.")
          .with(RETRY_AFTER, bucket.secondsUntilNext());
    }
  }

  @Scheduled(fixedRate = 10, timeUnit = TimeUnit.MINUTES)
  void dropIdleBuckets() {
    buckets.values().removeIf(bucket -> bucket.idleFor(IDLE));
  }
}
