package com.rentaldesk.customer.infra;

import com.rentaldesk.customer.domain.Customer;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CustomerRepository extends JpaRepository<Customer, UUID> {

  Optional<Customer> findOneById(UUID id);

  Optional<Customer> findFirstByPhoneKeyOrderByCreatedAtDescIdDesc(String phoneKey);

  @Query(
      """
      SELECT c FROM Customer c
      WHERE lower(c.name) LIKE :pattern ESCAPE '\\'
        OR c.phone LIKE :pattern ESCAPE '\\'
        OR c.email LIKE :pattern ESCAPE '\\'
      """)
  Page<Customer> search(String pattern, Pageable page);
}
