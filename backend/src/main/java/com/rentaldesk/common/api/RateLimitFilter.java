package com.rentaldesk.common.api;

import com.rentaldesk.common.api.RateLimiter.Scope;
import com.rentaldesk.common.domain.ProblemException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/** Limits the endpoints that work without signing in, per client address. */
public class RateLimitFilter extends OncePerRequestFilter {

  private static final Map<String, Scope> AUTH_SCOPES =
      Map.of(
          "/api/v1/auth/login", Scope.LOGIN,
          "/api/v1/auth/refresh", Scope.REFRESH,
          "/api/v1/auth/signup", Scope.SIGNUP,
          "/api/v1/auth/logout", Scope.READ);
  private static final String PUBLIC_PREFIX = "/api/v1/public/";
  private static final Pattern BOOKING_REQUEST =
      Pattern.compile("^/api/v1/public/shops/([^/]+)/booking-requests/?$");
  private static final int MAX_ADDRESS_LENGTH = 100;

  private final RateLimiter limiter;
  private final JsonMapper json;
  private final String addressHeader;

  public RateLimitFilter(RateLimiter limiter, JsonMapper json, String addressHeader) {
    this.limiter = limiter;
    this.json = json;
    this.addressHeader = addressHeader;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    try {
      check(request);
    } catch (ProblemException e) {
      Problems.write(e, request, response, json);
      return;
    }
    chain.doFilter(request, response);
  }

  private void check(HttpServletRequest request) {
    String path = request.getRequestURI();
    Scope authScope = AUTH_SCOPES.get(path);
    if (authScope != null) {
      limiter.check(authScope, address(request));
    } else if (path.startsWith(PUBLIC_PREFIX)) {
      Matcher bookingRequest = BOOKING_REQUEST.matcher(path);
      if (bookingRequest.matches()) {
        limiter.check(Scope.BOOKING_REQUEST, address(request) + "|" + bookingRequest.group(1));
      } else {
        limiter.check(Scope.READ, address(request));
      }
    }
  }

  private String address(HttpServletRequest request) {
    String forwarded =
        addressHeader == null || addressHeader.isBlank() ? null : request.getHeader(addressHeader);
    if (forwarded == null || forwarded.isBlank()) {
      return request.getRemoteAddr();
    }
    return forwarded.strip().substring(0, Math.min(forwarded.strip().length(), MAX_ADDRESS_LENGTH));
  }
}
