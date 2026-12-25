package com.rentaldesk.booking;

import static com.rentaldesk.booking.domain.BookingAction.ACCEPT;
import static com.rentaldesk.booking.domain.BookingAction.CANCEL;
import static com.rentaldesk.booking.domain.BookingAction.CLOSE;
import static com.rentaldesk.booking.domain.BookingAction.CONFIRM;
import static com.rentaldesk.booking.domain.BookingAction.EXPIRE;
import static com.rentaldesk.booking.domain.BookingAction.HANDOVER;
import static com.rentaldesk.booking.domain.BookingAction.RETURN;
import static com.rentaldesk.booking.domain.BookingStatus.CANCELLED;
import static com.rentaldesk.booking.domain.BookingStatus.CLOSED;
import static com.rentaldesk.booking.domain.BookingStatus.CONFIRMED;
import static com.rentaldesk.booking.domain.BookingStatus.EXPIRED;
import static com.rentaldesk.booking.domain.BookingStatus.HANDED_OVER;
import static com.rentaldesk.booking.domain.BookingStatus.HOLD;
import static com.rentaldesk.booking.domain.BookingStatus.QUOTE;
import static com.rentaldesk.booking.domain.BookingStatus.RETURNED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rentaldesk.booking.domain.BookingAction;
import com.rentaldesk.booking.domain.BookingStateMachine;
import com.rentaldesk.booking.domain.BookingStatus;
import com.rentaldesk.common.domain.ErrorCode;
import com.rentaldesk.common.domain.ProblemException;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class BookingStateMachineTest {

  private record Transition(BookingStatus from, BookingAction action, BookingStatus to) {}

  private static final List<Transition> LEGAL =
      List.of(
          new Transition(QUOTE, ACCEPT, HOLD),
          new Transition(QUOTE, CANCEL, CANCELLED),
          new Transition(QUOTE, EXPIRE, EXPIRED),
          new Transition(HOLD, CONFIRM, CONFIRMED),
          new Transition(HOLD, CANCEL, CANCELLED),
          new Transition(HOLD, EXPIRE, EXPIRED),
          new Transition(CONFIRMED, HANDOVER, HANDED_OVER),
          new Transition(CONFIRMED, CANCEL, CANCELLED),
          new Transition(HANDED_OVER, RETURN, RETURNED),
          new Transition(RETURNED, CLOSE, CLOSED));

  static Stream<Arguments> everyTransition() {
    return Arrays.stream(BookingStatus.values())
        .flatMap(from ->
            Stream.of(ACCEPT, CONFIRM, HANDOVER, RETURN, CLOSE, CANCEL, EXPIRE)
                .map(action -> Arguments.of(from, action)));
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("everyTransition")
  void onlyListedTransitionsAreLegal(BookingStatus from, BookingAction action) {
    LEGAL.stream()
        .filter(legal -> legal.from() == from && legal.action() == action)
        .findFirst()
        .ifPresentOrElse(
            legal -> assertThat(BookingStateMachine.next(from, action)).isEqualTo(legal.to()),
            () ->
                assertThatThrownBy(() -> BookingStateMachine.next(from, action))
                    .isInstanceOfSatisfying(
                        ProblemException.class,
                        problem -> {
                          assertThat(problem.code()).isEqualTo(ErrorCode.INVALID_TRANSITION);
                          assertThat(problem.members()).containsEntry("currentStatus", from);
                        }));
  }

  @ParameterizedTest
  @EnumSource(BookingStatus.class)
  void finishedBookingsAllowNothing(BookingStatus status) {
    assertThat(BookingStateMachine.actions(status).isEmpty())
        .isEqualTo(Set.of(CLOSED, CANCELLED, EXPIRED).contains(status));
  }

  @ParameterizedTest
  @EnumSource(BookingStatus.class)
  void damageCanOnlyBeAddedAfterTheReturn(BookingStatus status) {
    if (status == RETURNED) {
      BookingStateMachine.requireAllowed(status, BookingAction.ADD_DAMAGE);
    } else {
      assertThatThrownBy(() -> BookingStateMachine.requireAllowed(status, BookingAction.ADD_DAMAGE))
          .isInstanceOfSatisfying(
              ProblemException.class,
              problem ->
                  assertThat(problem.code()).isEqualTo(ErrorCode.ACTION_NOT_ALLOWED_IN_STATUS));
    }
  }
}
