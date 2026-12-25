package com.rentaldesk.common.api;

import com.rentaldesk.common.api.RateLimiter.Scope;
import com.rentaldesk.tenant.domain.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.format.FormatterRegistry;
import org.springframework.http.HttpMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
class WebConfig implements WebMvcConfigurer {

  private static final int MIN_YEAR = 1970;
  private static final int MAX_YEAR = 2200;

  private final RateLimiter rateLimiter;

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    registry.addInterceptor(new EnquiryLimit()).addPathPatterns("/api/v1/enquiries/parse");
    registry.addInterceptor(new OperationGuard()).addPathPatterns("/api/v1/**");
  }

  /** Query dates outside a sane range would overflow the timestamps of the database. */
  @Override
  public void addFormatters(FormatterRegistry registry) {
    registry.addConverter(String.class, LocalDate.class, WebConfig::date);
    registry.addConverter(
        String.class,
        Instant.class,
        text -> {
          Instant instant = OffsetDateTime.parse(text.strip()).toInstant();
          requireSaneYear(instant.atOffset(ZoneOffset.UTC).getYear());
          return instant;
        });
  }

  private static LocalDate date(String text) {
    LocalDate date = LocalDate.parse(text.strip());
    requireSaneYear(date.getYear());
    return date;
  }

  private static void requireSaneYear(int year) {
    if (year < MIN_YEAR || year > MAX_YEAR) {
      throw new IllegalArgumentException("Year out of range");
    }
  }

  /** The limit for enquiries counts per shop, so it needs the signed in user. */
  private final class EnquiryLimit implements HandlerInterceptor {

    @Override
    public boolean preHandle(
        HttpServletRequest request, HttpServletResponse response, Object handler) {
      if (HttpMethod.POST.matches(request.getMethod())) {
        rateLimiter.check(Scope.ENQUIRY, TenantContext.tenantId().toString());
      }
      return true;
    }
  }
}
