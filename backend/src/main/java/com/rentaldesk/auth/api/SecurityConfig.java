package com.rentaldesk.auth.api;

import com.rentaldesk.auth.domain.TokenService;
import com.rentaldesk.common.api.BodyLimitFilter;
import com.rentaldesk.common.api.IdempotentResponses;
import com.rentaldesk.common.api.Problems;
import com.rentaldesk.common.api.RateLimitFilter;
import com.rentaldesk.common.api.RateLimiter;
import com.rentaldesk.common.domain.AppProperties;
import com.rentaldesk.common.domain.ErrorCode;
import com.rentaldesk.common.domain.ProblemException;
import java.time.Duration;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
class SecurityConfig {

  static final List<RequestMatcher> PUBLIC_PATHS =
      List.of(
          path("/api/v1/auth/**"),
          path("/api/v1/public/**"),
          path("/health"),
          path("/v3/api-docs/**"),
          path("/swagger-ui.html"),
          path("/swagger-ui/**"),
          path("/error"));

  private static final int BCRYPT_STRENGTH = 10;

  private static RequestMatcher path(String pattern) {
    return PathPatternRequestMatcher.withDefaults().matcher(pattern);
  }

  @Bean
  PasswordEncoder passwordEncoder() {
    return new BCryptPasswordEncoder(BCRYPT_STRENGTH);
  }

  /** Users sign in through the API only; this keeps the framework from creating a default user. */
  @Bean
  UserDetailsService noFormUsers() {
    return name -> {
      throw new UsernameNotFoundException("Form login is not available");
    };
  }

  @Bean
  SecurityFilterChain apiSecurity(
      HttpSecurity http,
      AppProperties properties,
      TokenService tokens,
      RateLimiter limiter,
      JsonMapper json) {
    return http.csrf(AbstractHttpConfigurer::disable)
        .formLogin(AbstractHttpConfigurer::disable)
        .httpBasic(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .requestCache(AbstractHttpConfigurer::disable)
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .cors(cors -> cors.configurationSource(corsConfiguration(properties)))
        .addFilterAfter(
            new RateLimitFilter(limiter, json, properties.clientIpHeader()), CorsFilter.class)
        .addFilterAfter(new BodyLimitFilter(json), RateLimitFilter.class)
        .addFilterAfter(new AccessTokenFilter(tokens, json), BodyLimitFilter.class)
        .authorizeHttpRequests(requests ->
            requests
                .requestMatchers(PUBLIC_PATHS.toArray(RequestMatcher[]::new))
                .permitAll()
                .anyRequest()
                .authenticated())
        .exceptionHandling(errors ->
            errors
                .authenticationEntryPoint((request, response, error) ->
                    Problems.write(
                        new ProblemException(
                            ErrorCode.UNAUTHENTICATED, "Send a valid bearer token."),
                        request,
                        response,
                        json))
                .accessDeniedHandler((request, response, error) ->
                    Problems.write(
                        new ProblemException(ErrorCode.FORBIDDEN, "Not allowed."),
                        request,
                        response,
                        json)))
        .build();
  }

  private static UrlBasedCorsConfigurationSource corsConfiguration(AppProperties properties) {
    CorsConfiguration cors = new CorsConfiguration();
    cors.setAllowedOrigins(properties.corsAllowedOrigins());
    cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
    cors.setAllowedHeaders(
        List.of(
            HttpHeaders.AUTHORIZATION, HttpHeaders.CONTENT_TYPE, IdempotentResponses.KEY_HEADER));
    cors.setExposedHeaders(List.of(IdempotentResponses.REPLAYED_HEADER, HttpHeaders.RETRY_AFTER));
    cors.setAllowCredentials(false);
    cors.setMaxAge(Duration.ofHours(1));
    UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/**", cors);
    return source;
  }
}
