package com.rentaldesk.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.rentaldesk.booking.domain.ReservationMaintenance;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Base of all tests that need the application. One server and one database serve the whole suite;
 * every test creates its own shop.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(IntegrationTest.TestBeans.class)
public abstract class IntegrationTest {

  protected static final ZoneId KOLKATA = ZoneId.of("Asia/Kolkata");
  protected static final LlmStub LLM = new LlmStub();

  private static final long DATABASE_MEMORY = 256L * 1024 * 1024;
  private static final PostgreSQLContainer DATABASE =
      new PostgreSQLContainer("postgres:16-alpine")
          .withCommand("postgres", "-c", "fsync=off", "-c", "max_connections=40")
          .withCreateContainerCmdModifier(
              command -> command.getHostConfig().withMemory(DATABASE_MEMORY));

  static {
    DATABASE.start();
  }

  @LocalServerPort private int port;
  @Autowired protected MutableClock clock;
  @Autowired protected SwitchableLlmClient model;
  @Autowired protected JdbcClient jdbc;
  @Autowired protected ReservationMaintenance maintenance;

  @TestConfiguration(proxyBeanMethods = false)
  static class TestBeans {

    @Bean
    @Primary
    MutableClock testClock() {
      return new MutableClock();
    }

    @Bean
    @Primary
    SwitchableLlmClient testLlmClient(JsonMapper json) {
      return new SwitchableLlmClient(LLM, json);
    }
  }

  @DynamicPropertySource
  static void settings(DynamicPropertyRegistry registry) {
    registry.add(
        "rental-desk.database-url",
        () ->
            "postgresql://%s:%s@%s:%d/%s"
                .formatted(
                    DATABASE.getUsername(),
                    DATABASE.getPassword(),
                    DATABASE.getHost(),
                    DATABASE.getFirstMappedPort(),
                    DATABASE.getDatabaseName()));
    registry.add("rental-desk.jwt-secret", () -> "a-secret-only-for-tests-0123456789abcdef");
    registry.add("rental-desk.client-ip-header", () -> "X-Test-Address");
    registry.add("rental-desk.demo.enabled", () -> "true");
    registry.add("rental-desk.jobs.enabled", () -> "false");
    registry.add("rental-desk.llm.max-per-minute", () -> "1000");
    registry.add("spring.datasource.hikari.maximum-pool-size", () -> "20");
  }

  @BeforeEach
  void resetFakes() {
    clock.reset();
    LLM.reset();
    model.use("gemini", "");
  }

  protected String baseUrl() {
    return "http://localhost:" + port;
  }

  protected Api visitor() {
    return new Api(baseUrl());
  }

  protected TestShop newShop() {
    return newShop("Asia/Kolkata");
  }

  protected TestShop newShop(String timezone) {
    return TestShop.create(baseUrl(), timezone);
  }

  /** A moment in January 2027 in the timezone of the test shops. The clock starts on the 5th. */
  protected static Instant jan(int day, int hour) {
    return LocalDate.of(2027, 1, 1).plusDays(day - 1L).atTime(hour, 0).atZone(KOLKATA).toInstant();
  }

  /** One run takes a limited number, and other tests leave bookings behind. */
  protected void expireAllDue() {
    int found;
    do {
      found = maintenance.expireDue();
    } while (found > 0);
  }

  /** Looks for double bookings in the whole database, without trusting the application. */
  protected void assertNoOverlaps() {
    Integer units =
        jdbc.sql(
                """
                SELECT count(*) FROM unit_reservation a
                JOIN unit_reservation b ON a.unit_id = b.unit_id AND a.id < b.id
                 AND a.period && b.period
                WHERE a.active AND b.active
                """)
            .query(Integer.class)
            .single();
    assertThat(units).as("overlapping reservations of one unit").isZero();
  }

  protected int peakReserved(String itemId) {
    return jdbc.sql(
            """
            SELECT coalesce(max(total), 0) FROM (
                SELECT (SELECT sum(o.quantity) FROM bulk_reservation o
                        WHERE o.item_id = r.item_id AND o.active
                          AND o.period @> lower(r.period)) AS total
                FROM bulk_reservation r
                WHERE r.item_id = CAST(:item AS uuid) AND r.active) peaks
            """)
        .param("item", itemId)
        .query(Integer.class)
        .single();
  }
}
