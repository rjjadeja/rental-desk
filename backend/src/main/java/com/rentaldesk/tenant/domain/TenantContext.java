package com.rentaldesk.tenant.domain;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Shop and actor of the current thread. It must be set before a transaction starts, because the
 * persistence session reads the shop when it opens.
 */
public final class TenantContext {

  private static final ThreadLocal<Scope> CURRENT = new ThreadLocal<>();

  /** The shop a thread works for and who acts. */
  public record Scope(UUID tenantId, Actor actor) {}

  /** Restores the previous shop when it is closed. */
  public record Binding(Scope previous) implements AutoCloseable {

    @Override
    public void close() {
      if (previous == null) {
        CURRENT.remove();
      } else {
        CURRENT.set(previous);
      }
    }
  }

  private TenantContext() {}

  public static Binding bind(UUID tenantId, Actor actor) {
    Binding binding = new Binding(CURRENT.get());
    CURRENT.set(new Scope(tenantId, actor));
    return binding;
  }

  public static <T> T call(UUID tenantId, Actor actor, Supplier<T> work) {
    try (Binding binding = bind(tenantId, actor)) {
      return work.get();
    }
  }

  public static void run(UUID tenantId, Actor actor, Runnable work) {
    try (Binding binding = bind(tenantId, actor)) {
      work.run();
    }
  }

  public static Optional<Scope> find() {
    return Optional.ofNullable(CURRENT.get());
  }

  public static UUID tenantId() {
    return current().tenantId();
  }

  public static Actor actor() {
    return current().actor();
  }

  private static Scope current() {
    return find().orElseThrow(() -> new IllegalStateException("No shop is set for this thread"));
  }
}
