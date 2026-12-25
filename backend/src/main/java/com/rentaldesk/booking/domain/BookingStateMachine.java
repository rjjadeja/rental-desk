package com.rentaldesk.booking.domain;

import static com.rentaldesk.booking.domain.BookingAction.ACCEPT;
import static com.rentaldesk.booking.domain.BookingAction.ADD_DAMAGE;
import static com.rentaldesk.booking.domain.BookingAction.ADD_PAYMENT;
import static com.rentaldesk.booking.domain.BookingAction.CANCEL;
import static com.rentaldesk.booking.domain.BookingAction.CLOSE;
import static com.rentaldesk.booking.domain.BookingAction.CONFIRM;
import static com.rentaldesk.booking.domain.BookingAction.EDIT;
import static com.rentaldesk.booking.domain.BookingAction.EXPIRE;
import static com.rentaldesk.booking.domain.BookingAction.HANDOVER;
import static com.rentaldesk.booking.domain.BookingAction.REASSIGN_UNITS;
import static com.rentaldesk.booking.domain.BookingAction.RETURN;

import com.rentaldesk.common.domain.ErrorCode;
import com.rentaldesk.common.domain.ProblemException;
import java.util.List;
import java.util.Map;

/** The legal transitions of a booking and the actions that are possible in each status. */
public final class BookingStateMachine {

  private static final Map<BookingStatus, Map<BookingAction, BookingStatus>> TRANSITIONS =
      Map.of(
          BookingStatus.QUOTE,
          Map.of(
              ACCEPT, BookingStatus.HOLD,
              CANCEL, BookingStatus.CANCELLED,
              EXPIRE, BookingStatus.EXPIRED),
          BookingStatus.HOLD,
          Map.of(
              CONFIRM, BookingStatus.CONFIRMED,
              CANCEL, BookingStatus.CANCELLED,
              EXPIRE, BookingStatus.EXPIRED),
          BookingStatus.CONFIRMED,
          Map.of(
              HANDOVER, BookingStatus.HANDED_OVER,
              CANCEL, BookingStatus.CANCELLED),
          BookingStatus.HANDED_OVER,
          Map.of(RETURN, BookingStatus.RETURNED),
          BookingStatus.RETURNED,
          Map.of(CLOSE, BookingStatus.CLOSED));

  private static final Map<BookingStatus, List<BookingAction>> ACTIONS =
      Map.of(
          BookingStatus.QUOTE, List.of(EDIT, ACCEPT, CANCEL),
          BookingStatus.HOLD, List.of(EDIT, CONFIRM, CANCEL, REASSIGN_UNITS),
          BookingStatus.CONFIRMED, List.of(EDIT, HANDOVER, CANCEL, ADD_PAYMENT, REASSIGN_UNITS),
          BookingStatus.HANDED_OVER, List.of(EDIT, RETURN, ADD_PAYMENT),
          BookingStatus.RETURNED, List.of(EDIT, CLOSE, ADD_PAYMENT, ADD_DAMAGE));

  private BookingStateMachine() {}

  /** The status after a transition. Anything that is not listed is refused. */
  public static BookingStatus next(BookingStatus from, BookingAction action) {
    BookingStatus next = TRANSITIONS.getOrDefault(from, Map.of()).get(action);
    if (next == null) {
      throw new ProblemException(
              ErrorCode.INVALID_TRANSITION, "This step is not possible in status " + from + ".")
          .with("currentStatus", from);
    }
    return next;
  }

  public static List<BookingAction> actions(BookingStatus status) {
    return ACTIONS.getOrDefault(status, List.of());
  }

  /** For actions that do not change the status. */
  public static void requireAllowed(BookingStatus status, BookingAction action) {
    if (!actions(status).contains(action)) {
      throw notAllowed(status);
    }
  }

  static ProblemException notAllowed(BookingStatus status) {
    return new ProblemException(
            ErrorCode.ACTION_NOT_ALLOWED_IN_STATUS, "Not possible in status " + status + ".")
        .with("currentStatus", status);
  }
}
