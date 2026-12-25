package com.rentaldesk.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rentaldesk.common.infra.DatabaseUrl;
import org.junit.jupiter.api.Test;

class DatabaseUrlTest {

  @Test
  void convertsAConnectionString() {
    assertThat(
            DatabaseUrl.parse(
                "postgresql://app:p%40ss+1@db.example.com/shop?sslmode=require&channel_binding=require"))
        .isEqualTo(
            new DatabaseUrl(
                "jdbc:postgresql://db.example.com:5432/shop?sslmode=require&channelBinding=require",
                "app",
                "p@ss+1"));
  }

  @Test
  void keepsAJdbcAddress() {
    String address = "jdbc:postgresql://localhost:5441/shop";

    assertThat(DatabaseUrl.parse(address).jdbcUrl()).isEqualTo(address);
  }

  @Test
  void refusesOtherDatabases() {
    assertThatThrownBy(() -> DatabaseUrl.parse("mysql://localhost/shop"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
