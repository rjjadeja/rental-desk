package com.rentaldesk.common.infra;

import com.rentaldesk.common.domain.ErrorCode;
import com.rentaldesk.common.domain.ProblemException;
import java.sql.SQLException;
import java.util.Map;
import java.util.Optional;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;

/** Reads SQL states and constraint names out of nested exceptions. */
public final class SqlErrors {

  private static final String UNIQUE_VIOLATION = "23505";
  private static final String EXCLUSION_VIOLATION = "23P01";
  private static final String DEADLOCK = "40P01";
  private static final String SERIALIZATION = "40001";
  private static final String LOCK_NOT_AVAILABLE = "55P03";
  private static final String INVALID_CHARACTER = "22021";
  private static final String REFERENCE_CONSTRAINT = "uq_booking_reference";

  private static final Map<String, ErrorCode> CONSTRAINT_CODES =
      Map.of(
          "uq_tenant_slug", ErrorCode.SLUG_TAKEN,
          "uq_app_user_email", ErrorCode.EMAIL_TAKEN,
          "uq_item_name", ErrorCode.ITEM_NAME_TAKEN,
          "uq_item_unit_tag", ErrorCode.UNIT_TAG_TAKEN,
          "uq_booking_idempotency", ErrorCode.IDEMPOTENCY_KEY_REUSED,
          "uq_payment_idempotency", ErrorCode.IDEMPOTENCY_KEY_REUSED);

  private SqlErrors() {}

  /** True when running the whole transaction again can succeed. */
  public static boolean isRetryable(Throwable error) {
    return isDeadlock(error) || constraint(error).filter(REFERENCE_CONSTRAINT::equals).isPresent();
  }

  public static boolean isDeadlock(Throwable error) {
    String state = state(error);
    return DEADLOCK.equals(state) || SERIALIZATION.equals(state);
  }

  public static boolean isOverlap(Throwable error) {
    return EXCLUSION_VIOLATION.equals(state(error));
  }

  public static boolean violates(Throwable error, String constraint) {
    return constraint(error).filter(constraint::equals).isPresent();
  }

  /** The answer for a database error that a client can cause; empty for a real fault. */
  public static Optional<ProblemException> translate(Throwable error) {
    String state = state(error);
    if (LOCK_NOT_AVAILABLE.equals(state) || isDeadlock(error)) {
      return Optional.of(
          new ProblemException(
              ErrorCode.LOCK_TIMEOUT, "Another request is changing the same records."));
    }
    if (isOverlap(error)) {
      return Optional.of(
          new ProblemException(
              ErrorCode.RESERVATION_CONFLICT, "A unit is already reserved in this period."));
    }
    if (INVALID_CHARACTER.equals(state)) {
      return Optional.of(
          new ProblemException(
              ErrorCode.VALIDATION_FAILED, "The text contains a character that cannot be stored."));
    }
    if (UNIQUE_VIOLATION.equals(state)) {
      return constraint(error)
          .map(CONSTRAINT_CODES::get)
          .map(code -> new ProblemException(code, code.title() + "."));
    }
    return Optional.empty();
  }

  private static String state(Throwable error) {
    return find(error).map(SQLException::getSQLState).orElse(null);
  }

  private static Optional<String> constraint(Throwable error) {
    return find(error)
        .map(PSQLException::getServerErrorMessage)
        .map(ServerErrorMessage::getConstraint);
  }

  private static Optional<PSQLException> find(Throwable error) {
    for (Throwable cause = error; cause != null; cause = cause.getCause()) {
      if (cause instanceof PSQLException found) {
        return Optional.of(found);
      }
    }
    return Optional.empty();
  }
}
