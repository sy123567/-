package com.trip.adaptive.controller;

import java.time.Duration;
import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.trip.adaptive.cache.ResilientRedisCache;

/**
 * 只在 {@code app.perf.enabled=true} 时注册。同一条热点行，一条路径每次打 MySQL，另一条走 {@link ResilientRedisCache}（命中直接返回，未命中
 * SETNX 互斥重建）。
 */
@RestController
@RequestMapping("/api/perf")
@ConditionalOnProperty(name = "app.perf.enabled", havingValue = "true")
public class PerfHotReadController {
  private static final Duration TTL = Duration.ofMinutes(30);
  private static final String SQL =
      "SELECT id, title, source, place_name, start_time, trip_id FROM external_event WHERE id = ?";

  private final JdbcTemplate jdbc;
  private final ResilientRedisCache cache;

  public PerfHotReadController(JdbcTemplate jdbc, ResilientRedisCache cache) {
    this.jdbc = jdbc;
    this.cache = cache;
  }

  @GetMapping("/hot/db")
  public Map<String, Object> direct(@RequestParam(defaultValue = "1") long id) {
    return jdbc.queryForMap(SQL, id);
  }

  @GetMapping("/hot/cache")
  public String cached(@RequestParam(defaultValue = "1") long id) {
    String value = cache.resolve("perf:hot:" + id, TTL, () -> serialize(jdbc.queryForMap(SQL, id)));
    return value == null ? "" : value;
  }

  private static String serialize(Map<String, Object> row) {
    return row.get("id")
        + "|"
        + row.get("title")
        + "|"
        + row.get("source")
        + "|"
        + row.get("place_name")
        + "|"
        + row.get("start_time")
        + "|"
        + row.get("trip_id");
  }
}
