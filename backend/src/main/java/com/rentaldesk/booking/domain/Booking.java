package com.rentaldesk.booking.domain;

import com.rentaldesk.availability.domain.RentalPeriod;
import com.rentaldesk.common.domain.AssignedIdEntity;
import com.rentaldesk.common.domain.Money;
import com.rentaldesk.common.domain.Texts;
import com.rentaldesk.tenant.domain.LateFeeRule;
import com.rentaldesk.tenant.domain.LateFeeType;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.TenantId;

/** A booking in any stage, from quote to closed. */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Booking extends AssignedIdEntity {

  private static final int MAX_NOTES = 2000;

  @Id private UUID id;
  @TenantId private UUID tenantId;
  private String reference;
  private UUID customerId;

  @Enumerated(EnumType.STRING)
  private BookingStatus status;

  @Enumerated(EnumType.STRING)
  private BookingSource source;

  private Instant startAt;
  private Instant endAt;
  private int rentalDays;
  private BigDecimal dailyTotal;
  private BigDecimal rentalTotal;
  private BigDecimal depositTotal;
  private BigDecimal advanceDue;

  @Enumerated(EnumType.STRING)
  private LateFeeType lateFeeType;

  private BigDecimal lateFeeValue;
  private int lateGraceMinutes;
  private BigDecimal lateFeeTotal = Money.ZERO;
  private BigDecimal damageTotal = Money.ZERO;
  private BigDecimal depositApplied = Money.ZERO;
  private BigDecimal writtenOff = Money.ZERO;
  private Instant holdExpiresAt;
  private Instant confirmedAt;
  private Instant handedOverAt;
  private Instant returnedAt;
  private Instant closedAt;
  private Instant cancelledAt;
  private Instant expiredAt;
  private Instant overdueFlaggedAt;
  private String cancelReason;
  private String notes;
  private String idempotencyKey;
  private UUID createdBy;
  private Instant createdAt;
  private Instant updatedAt;
  @Version private int version;

  /** What a new quote or hold starts with. */
  public record Draft(
      BookingSource source,
      UUID customerId,
      LateFeeRule lateFeeRule,
      String notes,
      String idempotencyKey,
      UUID createdBy) {}

  static Booking create(BookingStatus status, Draft draft, Instant now) {
    Booking booking = new Booking();
    booking.id = UUID.randomUUID();
    booking.reference = BookingReference.random();
    booking.status = status;
    booking.source = draft.source();
    booking.customerId = draft.customerId();
    booking.lateFeeType = draft.lateFeeRule().type();
    booking.lateFeeValue = draft.lateFeeRule().value();
    booking.lateGraceMinutes = draft.lateFeeRule().graceMinutes();
    booking.notes = draft.notes();
    booking.idempotencyKey = draft.idempotencyKey();
    booking.createdBy = draft.createdBy();
    booking.createdAt = now;
    booking.updatedAt = now;
    return booking;
  }

  void price(RentalPeriod period, int days, Totals totals) {
    startAt = period.startAt();
    endAt = period.endAt();
    rentalDays = days;
    dailyTotal = totals.dailyTotal();
    rentalTotal = totals.rentalTotal();
    depositTotal = totals.depositTotal();
    advanceDue = totals.advanceDue();
  }

  void assignTo(UUID newCustomerId) {
    customerId = newCustomerId;
  }

  void replaceNotes(String newNotes) {
    notes = newNotes;
  }

  void addNote(String note) {
    notes = Texts.append(notes, note, MAX_NOTES);
  }

  void touch(Instant now) {
    updatedAt = now;
  }

  void holdUntil(Instant deadline) {
    holdExpiresAt = deadline;
  }

  void accept(Instant deadline, Instant now) {
    move(BookingAction.ACCEPT, now);
    holdExpiresAt = deadline;
  }

  void confirm(Instant now) {
    move(BookingAction.CONFIRM, now);
    confirmedAt = now;
  }

  void handOver(Instant now) {
    move(BookingAction.HANDOVER, now);
    handedOverAt = now;
  }

  void takeBack(Instant returned, BigDecimal lateFee, Instant now) {
    move(BookingAction.RETURN, now);
    returnedAt = returned;
    lateFeeTotal = lateFee;
  }

  void addDamage(BigDecimal charge, Instant now) {
    damageTotal = Money.requireStorable(damageTotal.add(charge));
    touch(now);
  }

  void close(BigDecimal appliedDeposit, BigDecimal writeOff, Instant now) {
    move(BookingAction.CLOSE, now);
    closedAt = now;
    depositApplied = appliedDeposit;
    writtenOff = writeOff;
  }

  void cancel(String reason, Instant now) {
    move(BookingAction.CANCEL, now);
    cancelledAt = now;
    cancelReason = reason;
  }

  void expire(Instant now) {
    move(BookingAction.EXPIRE, now);
    expiredAt = now;
  }

  void flagOverdue(Instant now) {
    overdueFlaggedAt = now;
    touch(now);
  }

  private void move(BookingAction action, Instant now) {
    status = BookingStateMachine.next(status, action);
    touch(now);
  }

  public RentalPeriod period() {
    return new RentalPeriod(startAt, endAt);
  }

  public LateFeeRule lateFeeRule() {
    return new LateFeeRule(lateFeeType, lateFeeValue, lateGraceMinutes);
  }

  public boolean isOverdue(Instant now) {
    return status == BookingStatus.HANDED_OVER && endAt.isBefore(now);
  }
}
