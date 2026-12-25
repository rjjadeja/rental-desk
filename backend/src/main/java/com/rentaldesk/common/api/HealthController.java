package com.rentaldesk.common.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequiredArgsConstructor
@Tag(name = "System")
class HealthController {

  private final JdbcClient jdbc;

  record Health(State status, State database) {}

  /** State of a component. */
  enum State {
    UP,
    DOWN
  }

  @GetMapping("/health")
  @Operation(operationId = "getHealth", summary = "Health check")
  @SecurityRequirements
  ResponseEntity<Health> health() {
    try {
      jdbc.sql("SELECT 1").query(Integer.class).single();
      return ResponseEntity.ok(new Health(State.UP, State.UP));
    } catch (DataAccessException e) {
      log.warn("The database does not answer", e);
      return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
          .body(new Health(State.DOWN, State.DOWN));
    }
  }
}
