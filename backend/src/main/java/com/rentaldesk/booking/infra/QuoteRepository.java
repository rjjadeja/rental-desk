package com.rentaldesk.booking.infra;

import com.rentaldesk.booking.domain.Quote;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface QuoteRepository extends JpaRepository<Quote, UUID> {

  Optional<Quote> findOneById(UUID id);
}
