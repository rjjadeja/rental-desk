package com.rentaldesk.tenant;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Hibernate adds the shop to its own queries. Native SQL has to do it itself. */
class NativeQueryTest {

  private static final Pattern SQL =
      Pattern.compile(
          "\"\"\"\\s*((?:SELECT|INSERT|UPDATE|DELETE|WITH)\\b.*?)\"\"\""
              + "|\"((?:SELECT|INSERT|UPDATE|DELETE) [^\"]*)\"",
          Pattern.DOTALL);

  /** Work for all shops, sign in before the shop is known, and the lock statements. */
  private static final Set<String> CROSS_SHOP_FILES =
      Set.of(
          "MaintenanceQueries.java",
          "CleanupQueries.java",
          "CredentialRepository.java",
          "DemoRepository.java");

  @Test
  void everyNativeStatementNamesTheShop() throws IOException {
    List<String> violations = new ArrayList<>();
    int statements = 0;
    try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
      for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
        String source = Files.readString(file);
        // Statements in @Query are entity queries, to which Hibernate adds the shop.
        if (CROSS_SHOP_FILES.contains(file.getFileName().toString()) || source.contains("@Query")) {
          continue;
        }
        Matcher matcher = SQL.matcher(source);
        while (matcher.find()) {
          String sql = matcher.group(1) == null ? matcher.group(2) : matcher.group(1);
          statements++;
          if (!sql.contains(":tenantId") && !"SELECT 1".equals(sql.strip())) {
            violations.add(file.getFileName() + ": " + sql);
          }
        }
      }
    }
    assertThat(statements).isGreaterThan(30);
    assertThat(violations).isEmpty();
  }
}
