package com.rentaldesk.ledger.infra;

import com.rentaldesk.ledger.domain.Payment;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {}
