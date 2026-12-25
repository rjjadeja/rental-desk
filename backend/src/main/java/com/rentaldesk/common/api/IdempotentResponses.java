package com.rentaldesk.common.api;

import com.rentaldesk.common.domain.IdempotencyService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** Translates between HTTP and {@link IdempotencyService}. */
public final class IdempotentResponses {

  public static final String KEY_HEADER = "Idempotency-Key";
  public static final String REPLAYED_HEADER = "Idempotent-Replayed";

  private IdempotentResponses() {}

  public static IdempotencyService.Request request(HttpServletRequest http, Object body) {
    return new IdempotencyService.Request(
        http.getHeader(KEY_HEADER), http.getMethod(), http.getRequestURI(), body);
  }

  public static ResponseEntity<String> send(IdempotencyService.Response response) {
    ResponseEntity.BodyBuilder builder =
        ResponseEntity.status(response.status()).contentType(MediaType.APPLICATION_JSON);
    if (response.replayed()) {
      builder.header(REPLAYED_HEADER, "true");
    }
    return builder.body(response.body());
  }
}
