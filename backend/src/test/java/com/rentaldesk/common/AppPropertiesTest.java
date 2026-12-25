package com.rentaldesk.common;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rentaldesk.common.domain.AppProperties;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AppPropertiesTest {

  @ParameterizedTest
  @CsvSource({
    ", a-long-enough-secret-of-32-bytes-or-more, DATABASE_URL",
    "jdbc:postgresql://localhost/db, , JWT_SECRET",
    "jdbc:postgresql://localhost/db, short, JWT_SECRET"
  })
  void refusesToStartWithoutRequiredSettings(String database, String secret, String variable) {
    assertThatThrownBy(
            () -> new AppProperties(database, secret, List.of(), "", true, null, null, null))
        .hasMessageContaining(variable);
  }
}
