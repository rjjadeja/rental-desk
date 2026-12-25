package com.rentaldesk.common.api;

import com.rentaldesk.common.domain.ErrorCode;
import com.rentaldesk.common.domain.FieldError;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.common.infra.SqlErrors;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.ObjectError;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

/** Turns every exception into a problem document with a stable code. */
@Slf4j
@RestControllerAdvice
class ApiExceptionHandler {

  @ExceptionHandler
  ResponseEntity<Map<String, Object>> handle(Exception error, HttpServletRequest request) {
    ProblemException problem = classify(error);
    if (problem == null) {
      log.error("Unexpected error", error);
      problem =
          new ProblemException(
              ErrorCode.INTERNAL_ERROR, "Something went wrong. The traceId helps to find it.");
    }
    return Problems.response(problem, status(error, problem), request);
  }

  /** A wrong method or Accept header keeps its own HTTP status with the general code. */
  private static int status(Exception error, ProblemException problem) {
    if (problem.code() == ErrorCode.VALIDATION_FAILED && error instanceof ErrorResponse response) {
      HttpStatusCode status = response.getStatusCode();
      return status.is4xxClientError() ? status.value() : problem.code().status();
    }
    return problem.code().status();
  }

  private static ProblemException classify(Exception error) {
    return switch (error) {
      case ProblemException problem -> problem;
      case BindException binding ->
          ProblemException.fields(
              ErrorCode.VALIDATION_FAILED,
              binding.getAllErrors().stream().map(ApiExceptionHandler::fieldError).toList());
      case HandlerMethodValidationException parameters -> parameterErrors(parameters);
      case MethodArgumentTypeMismatchException mismatch ->
          ProblemException.invalid(mismatch.getName(), "has a wrong format");
      case MissingServletRequestParameterException missing ->
          ProblemException.invalid(missing.getParameterName(), "is required");
      case MissingServletRequestPartException missing ->
          ProblemException.invalid(missing.getRequestPartName(), "is required");
      case HttpMessageNotReadableException unreadable -> unreadableBody(unreadable);
      case MaxUploadSizeExceededException tooLarge -> BodyLimitFilter.tooLarge();
      case HttpMediaTypeNotSupportedException unsupported ->
          new ProblemException(
              ErrorCode.UNSUPPORTED_MEDIA_TYPE, "This endpoint does not accept this Content-Type.");
      case NoResourceFoundException unknown ->
          new ProblemException(ErrorCode.NOT_FOUND, "There is no such endpoint.");
      case ErrorResponse response when response.getStatusCode().is4xxClientError() ->
          new ProblemException(ErrorCode.VALIDATION_FAILED, response.getBody().getDetail());
      default -> SqlErrors.translate(error).orElse(null);
    };
  }

  private static FieldError fieldError(ObjectError error) {
    if (error instanceof org.springframework.validation.FieldError field) {
      String message = field.isBindingFailure() ? "has a wrong format" : field.getDefaultMessage();
      return new FieldError(field.getField(), message);
    }
    return new FieldError("body", error.getDefaultMessage());
  }

  private static ProblemException parameterErrors(HandlerMethodValidationException error) {
    List<FieldError> errors =
        error.getParameterValidationResults().stream()
            .flatMap(result ->
                result.getResolvableErrors().stream()
                    .map(cause ->
                        new FieldError(
                            result.getMethodParameter().getParameterName(),
                            cause.getDefaultMessage())))
            .toList();
    return ProblemException.fields(ErrorCode.VALIDATION_FAILED, errors);
  }

  private static ProblemException unreadableBody(HttpMessageNotReadableException error) {
    for (Throwable cause = error.getCause(); cause != null; cause = cause.getCause()) {
      if (cause instanceof ProblemException problem) {
        return problem;
      }
    }
    if (error.getCause() instanceof DatabindException invalid
        && !(invalid instanceof UnrecognizedPropertyException)
        && !invalid.getPath().isEmpty()) {
      return ProblemException.invalid(path(invalid), "has a wrong format");
    }
    return new ProblemException(
        ErrorCode.MALFORMED_REQUEST, "The body must be JSON with known properties only.");
  }

  private static String path(DatabindException error) {
    return error.getPath().stream()
        .map(ApiExceptionHandler::pathSegment)
        .collect(Collectors.joining())
        .substring(1);
  }

  private static String pathSegment(JacksonException.Reference step) {
    return step.getPropertyName() == null
        ? "[" + step.getIndex() + "]"
        : "." + step.getPropertyName();
  }
}
