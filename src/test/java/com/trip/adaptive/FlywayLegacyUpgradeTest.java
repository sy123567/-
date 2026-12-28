package com.trip.adaptive;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

class FlywayLegacyUpgradeTest {
  @Test
  void existingDdlAutoDatabaseUpgradesWithoutDroppingData() throws Exception {
    String url =
        "jdbc:mysql://127.0.0.1:3306/trip_adaptive_legacy?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai";
    try (Connection connection = DriverManager.getConnection(url, "trip", "trip");
        Statement statement = connection.createStatement()) {
      statement.execute("SET FOREIGN_KEY_CHECKS=0");
      java.util.List<String> existing = new java.util.ArrayList<>();
      try (ResultSet tables = statement.executeQuery("SHOW TABLES")) {
        while (tables.next()) {
          existing.add(tables.getString(1));
        }
      }
      for (String table : existing) {
        statement.execute("DROP TABLE IF EXISTS `" + table + "`");
      }
      statement.execute("SET FOREIGN_KEY_CHECKS=1");
      String baseline =
          Files.readString(Path.of("src/main/resources/db/migration/V1__baseline.sql"));
      for (String raw : baseline.split(";")) {
        String sql = raw.trim();
        if (sql.isEmpty() || sql.startsWith("--") || sql.startsWith("SET ")) continue;
        String legacy = toLegacy(sql);
        if (legacy != null) statement.execute(legacy);
      }
      statement.execute(
          "INSERT INTO users (admin, email, name, password) VALUES (0, 'keep@example.com', 'keep', 'hash')");
    }

    Flyway.configure()
        .dataSource(url, "trip", "trip")
        .locations("classpath:db/migration")
        .baselineOnMigrate(true)
        .baselineVersion("1")
        .load()
        .migrate();

    try (Connection connection = DriverManager.getConnection(url, "trip", "trip");
        Statement statement = connection.createStatement()) {
      ResultSet kept =
          statement.executeQuery("SELECT name FROM users WHERE email = 'keep@example.com'");
      assertThat(kept.next()).isTrue();
      assertThat(kept.getString(1)).isEqualTo("keep");
      assertThat(columnExists(statement, "alternative_plan", "version")).isTrue();
      assertThat(columnExists(statement, "trip", "version")).isTrue();
      assertThat(tableExists(statement, "outbox_message")).isTrue();
      assertThat(tableExists(statement, "idempotency_record")).isTrue();
      assertThat(tableExists(statement, "trip_monitor_lock")).isTrue();
      assertThat(columnExists(statement, "trip_monitor_lock", "fence")).isTrue();
      ResultSet index =
          statement.executeQuery(
              "SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE()"
                  + " AND table_name = 'external_event' AND index_name = 'uk_external_event_idempotency'");
      assertThat(index.next()).isTrue();
      assertThat(index.getInt(1)).isGreaterThan(0);
      ResultSet membershipIndex =
          statement.executeQuery(
              "SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE()"
                  + " AND table_name = 'group_member' AND index_name = 'uk_group_member_group_user'");
      assertThat(membershipIndex.next()).isTrue();
      assertThat(membershipIndex.getInt(1)).isGreaterThan(0);
    }
  }

  private static String toLegacy(String sql) {
    String upper = sql.toUpperCase();
    if (upper.startsWith("CREATE TABLE OUTBOX_MESSAGE")
        || upper.startsWith("CREATE TABLE IDEMPOTENCY_RECORD")
        || upper.startsWith("CREATE TABLE TRIP_MONITOR_LOCK")
        || upper.startsWith("CREATE UNIQUE INDEX UK_EXTERNAL_EVENT")
        || upper.startsWith("CREATE INDEX IDX_EXTERNAL_EVENT")
        || upper.startsWith("CREATE INDEX IDX_IMPACT")
        || upper.startsWith("CREATE INDEX IDX_ALTERNATIVE")
        || upper.startsWith("CREATE INDEX IDX_IDEMPOTENCY")
        || upper.startsWith("CREATE INDEX IDX_OUTBOX")
        || upper.contains("IDEMPOTENCY_RECORD")
        || upper.contains("OUTBOX_MESSAGE")
        || upper.contains("TRIP_MONITOR_LOCK")) {
      return null;
    }
    return sql.replace(" version bigint not null,", "")
        .replace(", version bigint not null", "")
        .replace("version bigint not null, ", "");
  }

  private static boolean tableExists(Statement statement, String table) throws Exception {
    ResultSet rs =
        statement.executeQuery(
            "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = '"
                + table
                + "'");
    return rs.next() && rs.getInt(1) > 0;
  }

  private static boolean columnExists(Statement statement, String table, String column)
      throws Exception {
    ResultSet rs =
        statement.executeQuery(
            "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = '"
                + table
                + "' AND column_name = '"
                + column
                + "'");
    return rs.next() && rs.getInt(1) > 0;
  }
}
