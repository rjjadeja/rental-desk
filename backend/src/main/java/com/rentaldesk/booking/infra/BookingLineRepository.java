package com.rentaldesk.booking.infra;

import com.rentaldesk.booking.domain.BookingLine;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface BookingLineRepository extends JpaRepository<BookingLine, UUID> {

  List<BookingLine> findByBookingId(UUID bookingId);

  @Modifying(flushAutomatically = true)
  @Query("DELETE FROM BookingLine l WHERE l.bookingId = :bookingId")
  void deleteLines(UUID bookingId);
}
