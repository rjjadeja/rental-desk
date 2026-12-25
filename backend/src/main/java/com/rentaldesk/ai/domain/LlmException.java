package com.rentaldesk.ai.domain;

/** A failed call of a language model. */
public class LlmException extends RuntimeException {

  private final FallbackReason reason;
  private final boolean retryable;

  public LlmException(FallbackReason reason, boolean retryable, Throwable cause) {
    super(reason.name(), cause);
    this.reason = reason;
    this.retryable = retryable;
  }

  public FallbackReason reason() {
    return reason;
  }

  public boolean isRetryable() {
    return retryable;
  }
}
