package com.rentaldesk.ledger.infra;

import com.rentaldesk.ledger.domain.DamageReport;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DamageReportRepository extends JpaRepository<DamageReport, UUID> {}
