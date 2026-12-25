package com.rentaldesk.common.infra;

import com.rentaldesk.common.domain.AppProperties;
import com.rentaldesk.tenant.domain.TenantContext;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Clock;
import java.util.UUID;
import org.hibernate.cfg.MultiTenancySettings;
import org.hibernate.context.spi.CurrentTenantIdentifierResolver;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class PersistenceConfig {

  /** No shop has this id, so a query without a context finds nothing and a write fails. */
  private static final UUID NO_TENANT = new UUID(0, 0);

  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }

  @Bean
  @ConfigurationProperties("spring.datasource.hikari")
  HikariDataSource dataSource(AppProperties properties) {
    DatabaseUrl url = DatabaseUrl.parse(properties.databaseUrl());
    HikariDataSource dataSource = new HikariDataSource();
    dataSource.setJdbcUrl(url.jdbcUrl());
    dataSource.setUsername(url.user());
    dataSource.setPassword(url.password());
    return dataSource;
  }

  @Bean
  HibernatePropertiesCustomizer tenantCustomizer() {
    return settings ->
        settings.put(
            MultiTenancySettings.MULTI_TENANT_IDENTIFIER_RESOLVER, new ContextTenantResolver());
  }

  /** Gives Hibernate the shop of the current request for every {@code @TenantId} column. */
  static final class ContextTenantResolver implements CurrentTenantIdentifierResolver<UUID> {

    @Override
    public UUID resolveCurrentTenantIdentifier() {
      return TenantContext.find().map(TenantContext.Scope::tenantId).orElse(NO_TENANT);
    }

    @Override
    public boolean validateExistingCurrentSessions() {
      return true;
    }
  }
}
