package cn.campusmarket.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import cn.campusmarket.CampusMarketApplication;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

@EnabledIfEnvironmentVariable(
    named = "CAMPUS_MARKET_TEST_DB_URL",
    matches = "jdbc:mysql://(?:localhost|127\\.0\\.0\\.1):[0-9]+/campus_market_test")
class DatabaseMigrationTest {
  private static final String INSERT_USER =
      "INSERT INTO market_user (email, email_verified_at) VALUES (?, CURRENT_TIMESTAMP)";
  private static final String FIND_USER_ID = "SELECT id FROM market_user WHERE email = ?";
  private static final String DELETE_USER = "DELETE FROM market_user WHERE email = ?";

  @Test
  void migratesDatabaseAndKeepsUserAfterRestart() {
    String email = UUID.randomUUID() + "@example.edu";
    String databaseUrl = System.getenv("CAMPUS_MARKET_TEST_DB_URL");
    Long userId;

    try (var app = startApplication(databaseUrl)) {
      JdbcTemplate jdbc = app.getBean(JdbcTemplate.class);
      assertEquals(1, jdbc.update(INSERT_USER, email));
      userId = jdbc.queryForObject(FIND_USER_ID, Long.class, email);
      assertNotNull(userId);
      assertThrows(
          DuplicateKeyException.class,
          () -> jdbc.update(INSERT_USER, email.toUpperCase(Locale.ROOT)));
    }

    try (var restarted = startApplication(databaseUrl)) {
      JdbcTemplate jdbc = restarted.getBean(JdbcTemplate.class);
      try {
        assertEquals(userId, jdbc.queryForObject(FIND_USER_ID, Long.class, email));
      } finally {
        jdbc.update(DELETE_USER, email);
      }
    }
  }

  private ConfigurableApplicationContext startApplication(String databaseUrl) {
    return new SpringApplicationBuilder(CampusMarketApplication.class)
        .web(WebApplicationType.NONE)
        .run(
            "--spring.datasource.url=" + databaseUrl,
            "--spring.datasource.username=${CAMPUS_MARKET_TEST_DB_USER}",
            "--spring.datasource.password=${CAMPUS_MARKET_TEST_DB_PASSWORD}");
  }
}
