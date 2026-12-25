package com.rentaldesk.auth.api;

import com.rentaldesk.auth.domain.TokenService;
import com.rentaldesk.common.api.Problems;
import com.rentaldesk.common.api.RequestLogFilter;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.tenant.domain.TenantContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/** Checks the bearer token and fixes the shop and the user for the request. */
@RequiredArgsConstructor
class AccessTokenFilter extends OncePerRequestFilter {

  private static final String BEARER = "Bearer ";

  private final TokenService tokens;
  private final JsonMapper json;

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return SecurityConfig.PUBLIC_PATHS.stream().anyMatch(path -> path.matches(request));
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String header = request.getHeader(HttpHeaders.AUTHORIZATION);
    if (header == null || !header.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
      chain.doFilter(request, response);
      return;
    }
    TokenService.Identity identity;
    try {
      identity = tokens.verify(header.substring(BEARER.length()).strip());
    } catch (ProblemException e) {
      Problems.write(e, request, response, json);
      return;
    }
    proceed(identity, request, response, chain);
  }

  private static void proceed(
      TokenService.Identity identity,
      HttpServletRequest request,
      HttpServletResponse response,
      FilterChain chain)
      throws ServletException, IOException {
    SecurityContext context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(
        UsernamePasswordAuthenticationToken.authenticated(
            identity.actor().userId(), null, List.of()));
    SecurityContextHolder.setContext(context);
    MDC.put(RequestLogFilter.TENANT_ID, identity.tenantId().toString());
    MDC.put(RequestLogFilter.USER_ID, identity.actor().userId().toString());
    try (TenantContext.Binding binding =
        TenantContext.bind(identity.tenantId(), identity.actor())) {
      chain.doFilter(request, response);
    } finally {
      SecurityContextHolder.clearContext();
    }
  }
}
