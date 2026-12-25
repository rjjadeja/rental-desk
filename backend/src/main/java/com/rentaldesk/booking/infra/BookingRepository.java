package com.rentaldesk.booking.infra;

import com.rentaldesk.booking.domain.Booking;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;

public interface BookingRepository extends JpaRepository<Booking, UUID> {

  /** Hibernate's value for SKIP LOCKED. */
  String SKIP_LOCKED = "-2";

  Optional<Booking> findOneById(UUID id);

  /** The first read of a booking in a transition, so that it cannot be stale. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT b FROM Booking b WHERE b.id = :id")
  Optional<Booking> lock(UUID id);

  /** For jobs: a booking that a request is changing right now is left alone. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = SKIP_LOCKED))
  @Query("SELECT b FROM Booking b WHERE b.id = :id")
  Optional<Booking> lockUnlessBusy(UUID id);
}
