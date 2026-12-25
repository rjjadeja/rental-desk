package com.rentaldesk.common.domain;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A request that is refused with a stable code. Extra members end up in the problem document. */
public class ProblemException extends RuntimeException {

  private final ErrorCode code;
  private final transient Map<String, Object> members = new LinkedHashMap<>();

  public ProblemException(ErrorCode code, String detail) {
    super(detail);
    this.code = code;
  }

  public static ProblemException invalid(String field, String message) {
    return fields(ErrorCode.VALIDATION_FAILED, List.of(new FieldError(field, message)));
  }

  public static ProblemException fields(ErrorCode code, List<FieldError> errors) {
    FieldError first = errors.getFirst();
    return new ProblemException(code, first.field() + ": " + first.message())
        .with("errors", errors);
  }

  public static ProblemException notFound() {
    return new ProblemException(ErrorCode.NOT_FOUND, "The resource does not exist in this shop.");
  }

  public ProblemException with(String member, Object value) {
    members.put(member, value);
    return this;
  }

  public ErrorCode code() {
    return code;
  }

  public Map<String, Object> members() {
    return members;
  }
}
