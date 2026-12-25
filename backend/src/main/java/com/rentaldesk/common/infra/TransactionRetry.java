package com.rentaldesk.common.infra;

import com.rentaldesk.common.domain.ErrorCode;
import com.rentaldesk.common.domain.ProblemException;
import com.rentaldesk.tenant.domain.TenantContext;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs every transaction that changes data of a shop. It takes the first lock of the lock order, a
 * shared lock on the shop row, and repeats the whole unit of work after a deadlock or a collision
 * of random booking references.
 */
@Component
public class TransactionRetry {

  private static final int MAX_ATTEMPTS = 3;
  private static final int MIN_PAUSE_MS = 20;
  private static final int MAX_PAUSE_MS = 100;

  private final TransactionTemplate transaction;
  private final JdbcClient jdbc;

  public TransactionRetry(PlatformTransactionManager manager, JdbcClient jdbc) {
    this.transaction = new TransactionTemplate(manager);
    this.jdbc = jdbc;
  }

  public <T> T write(Supplier<T> work) {
    for (int attempt = 1; ; attempt++) {
      try {
        return transaction.execute(status -> {
          lockShop();
          return work.get();
        });
      } catch (RuntimeException e) {
        if (!SqlErrors.isRetryable(e)) {
          throw e;
        }
        if (attempt == MAX_ATTEMPTS) {
          throw SqlErrors.translate(e).map(RuntimeException.class::cast).orElse(e);
        }
        pause();
      }
    }
  }

  public void run(Runnable work) {
    write(() -> {
      work.run();
      return null;
    });
  }

  private void lockShop() {
    jdbc.sql("SET LOCAL lock_timeout = '5s'").update();
    jdbc.sql("SELECT 1 FROM tenant WHERE id = :tenantId FOR KEY SHARE")
        .param("tenantId", TenantContext.tenantId())
        .query(Integer.class)
        .optional();
  }

  private static void pause() {
    try {
      Thread.sleep(ThreadLocalRandom.current().nextInt(MIN_PAUSE_MS, MAX_PAUSE_MS + 1));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new ProblemException(ErrorCode.LOCK_TIMEOUT, "The server is stopping.");
    }
  }
}
