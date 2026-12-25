package com.rentaldesk.customer.domain;

import com.rentaldesk.common.domain.AssignedIdEntity;
import com.rentaldesk.common.domain.Texts;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.TenantId;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Customer extends AssignedIdEntity {

  @Id private UUID id;
  @TenantId private UUID tenantId;
  private String name;
  private String phone;
  private String phoneKey;
  private String email;
  private String notes;

  @Enumerated(EnumType.STRING)
  private CustomerSource source;

  private Instant createdAt;
  private Instant updatedAt;

  static Customer create(CustomerDetails details, CustomerSource source, Instant now) {
    Customer customer = new Customer();
    customer.id = UUID.randomUUID();
    customer.source = source;
    customer.createdAt = now;
    customer.apply(details, now);
    return customer;
  }

  void apply(CustomerDetails details, Instant now) {
    name = details.name();
    phone = details.phone();
    phoneKey = Texts.phoneKey(details.phone());
    email = details.email();
    notes = details.notes();
    updatedAt = now;
  }
}
