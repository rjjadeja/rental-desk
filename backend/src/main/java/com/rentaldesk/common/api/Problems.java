package com.rentaldesk.common.api;

import com.rentaldesk.common.domain.ErrorCode;
import com.rentaldesk.common.domain.ProblemException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.json.JsonMapper;

/** Builds problem documents as described in RFC 7807, for controllers and for filters. */
public final class Problems {

  private Problems() {}

  public static ResponseEntity<Map<String, Object>> response(
      ProblemException problem, int status, HttpServletRequest request) {
    ResponseEntity.BodyBuilder builder =
        ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON);
    String retryAfter = retryAfter(problem);
    if (retryAfter != null) {
      builder.header(HttpHeaders.RETRY_AFTER, retryAfter);
    }
    return builder.body(body(problem, status, request));
  }

  public static void write(
      ProblemException problem,
      HttpServletRequest request,
      HttpServletResponse response,
      JsonMapper json)
      throws IOException {
    int status = problem.code().status();
    response.setStatus(status);
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    String retryAfter = retryAfter(problem);
    if (retryAfter != null) {
      response.setHeader(HttpHeaders.RETRY_AFTER, retryAfter);
    }
    response.getOutputStream().write(json.writeValueAsBytes(body(problem, status, request)));
  }

  private static Map<String, Object> body(
      ProblemException problem, int status, HttpServletRequest request) {
    ErrorCode code = problem.code();
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("type", code.type());
    body.put("title", code.title());
    body.put("status", status);
    body.put("detail", problem.getMessage());
    body.put("instance", request.getRequestURI());
    body.put("code", code.name());
    body.put("traceId", MDC.get(RequestLogFilter.TRACE_ID));
    problem.members().entrySet().stream()
        .filter(member -> !member.getKey().equals(RateLimiter.RETRY_AFTER))
        .forEach(member -> body.put(member.getKey(), member.getValue()));
    return body;
  }

  private static String retryAfter(ProblemException problem) {
    if (problem.code() == ErrorCode.LOCK_TIMEOUT) {
      return "1";
    }
    Object seconds = problem.members().get(RateLimiter.RETRY_AFTER);
    return seconds == null ? null : seconds.toString();
  }
}
