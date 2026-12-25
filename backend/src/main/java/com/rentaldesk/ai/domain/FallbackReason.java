package com.rentaldesk.ai.domain;

/** Why an answer of the language model could not be used. */
public enum FallbackReason {
  NOT_CONFIGURED,
  TIMEOUT,
  PROVIDER_ERROR,
  INVALID_OUTPUT,
  RATE_LIMITED
}
