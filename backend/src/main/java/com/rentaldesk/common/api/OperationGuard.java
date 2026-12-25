package com.rentaldesk.common.api;

import com.rentaldesk.common.domain.ErrorCode;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.tenant.domain.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.regex.Pattern;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/** Checks the role and the format of the idempotency key before a request body is validated. */
class OperationGuard implements HandlerInterceptor {

  private static final Pattern KEY = Pattern.compile("^[A-Za-z0-9_-]{8,100}$");

  @Override
  public boolean preHandle(
      HttpServletRequest request, HttpServletResponse response, Object handler) {
    if (handler instanceof HandlerMethod method) {
      if (method.hasMethodAnnotation(OwnerOnly.class) && !TenantContext.actor().isOwner()) {
        throw new ProblemException(ErrorCode.FORBIDDEN, "Only an owner of the shop can do this.");
      }
      if (method.hasMethodAnnotation(Idempotent.class)) {
        String key = request.getHeader(IdempotentResponses.KEY_HEADER);
        if (key == null || !KEY.matcher(key).matches()) {
          throw new ProblemException(
              ErrorCode.IDEMPOTENCY_KEY_REQUIRED,
              "Send 8 to 100 letters, digits, hyphens or underscores in Idempotency-Key.");
        }
      }
    }
    return true;
  }
}
