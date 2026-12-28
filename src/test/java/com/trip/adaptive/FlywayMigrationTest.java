package com.trip.adaptive;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class FlywayMigrationTest {
  @Autowired JdbcTemplate jdbc;

  @Test
  void baselineAppliedAndHardeningObjectsExist() {
    Integer versions =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM flyway_schema_history WHERE success = 1 AND version IN ('1','2','3')",
            Integer.class);
    assertThat(versions).isEqualTo(3);
    assertThat(tableExists("outbox_message")).isTrue();
    assertThat(tableExists("idempotency_record")).isTrue();
    assertThat(tableExists("trip_monitor_lock")).isTrue();
    Integer indexCount =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM information_schema.statistics"
                + " WHERE table_schema = DATABASE() AND table_name = 'external_event'"
                + " AND index_name = 'uk_external_event_idempotency'",
            Integer.class);
    assertThat(indexCount).isGreaterThan(0);
    Integer versionColumn =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM information_schema.columns"
                + " WHERE table_schema = DATABASE() AND table_name = 'alternative_plan'"
                + " AND column_name = 'version'",
            Integer.class);
    assertThat(versionColumn).isEqualTo(1);
    Integer membershipIndex =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM information_schema.statistics"
                + " WHERE table_schema = DATABASE() AND table_name = 'group_member'"
                + " AND index_name = 'uk_group_member_group_user'",
            Integer.class);
    assertThat(membershipIndex).isGreaterThan(0);
  }

  private boolean tableExists(String table) {
    Integer count =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM information_schema.tables"
                + " WHERE table_schema = DATABASE() AND table_name = ?",
            Integer.class,
            table);
    return count != null && count > 0;
  }
}
