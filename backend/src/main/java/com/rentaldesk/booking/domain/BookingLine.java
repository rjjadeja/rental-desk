package com.rentaldesk.booking.domain;

import com.rentaldesk.catalogue.domain.Item;
import com.rentaldesk.common.domain.AssignedIdEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.math.BigDecimal;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.TenantId;

/** A quantity of one item with the prices that were valid when the line was written. */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class BookingLine extends AssignedIdEntity {

  @Id private UUID id;
  @TenantId private UUID tenantId;
  private UUID bookingId;
  private UUID itemId;
  private int quantity;
  private BigDecimal rate;
  private BigDecimal deposit;
  private int bufferHours;

  static BookingLine create(UUID bookingId, Item item, int quantity) {
    BookingLine line = new BookingLine();
    line.id = UUID.randomUUID();
    line.bookingId = bookingId;
    line.itemId = item.getId();
    line.quantity = quantity;
    line.rate = item.getDailyRate();
    line.deposit = item.getDeposit();
    line.bufferHours = item.getBufferHours();
    return line;
  }

  void useBuffer(int hours) {
    bufferHours = hours;
  }
}
