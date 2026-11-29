package com.example.ordermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.ordermanagement.auth.AppUser;
import com.example.ordermanagement.auth.UserRepository;
import com.example.ordermanagement.security.TokenService;
import com.example.ordermanagement.support.JwtTestProperties;
import com.example.ordermanagement.support.TestSecurity;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Path;
import java.time.Duration;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles(value = "prod", inheritProfiles = false)
@TestPropertySource(properties = "API_DOCS_ENABLED=true")
@Testcontainers
class ProductionConfigurationIT extends JwtTestProperties {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine")
            .withEnv("APP_DB_USER", "production_test_app")
            .withEnv("APP_DB_PASSWORD", TestSecurity.PASSWORD)
            .withCopyFileToContainer(MountableFile.forHostPath(
                    Path.of("deploy/postgres/init-app-user.sh").toAbsolutePath(), 0744),
                    "/docker-entrypoint-initdb.d/10-app-user.sh");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "production_test_app");
        registry.add("spring.datasource.password", () -> TestSecurity.PASSWORD);
    }

    @Autowired private Environment environment;
    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TestRestTemplate http;
    @Autowired private UserRepository users;
    @Autowired private TokenService tokens;

    @BeforeEach
    void cleanFixtures() {
        jdbc.execute("TRUNCATE TABLE app_users, products, customer_orders RESTART IDENTITY CASCADE");
    }

    @Test
    void productionMigratesWithNonSuperuserAndNeverEnablesSchemaRecreationOrFlywayClean() {
        assertThat(environment.getActiveProfiles()).containsExactly("prod");
        assertThat(environment.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
        assertThat(flyway.getConfiguration().isCleanDisabled()).isTrue();
        assertThat(flyway.getConfiguration().isBaselineOnMigrate()).isFalse();
        assertThat(flyway.getConfiguration().isOutOfOrder()).isFalse();
        flyway.validate();
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("11");
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("production_test_app");
        assertThat(jdbc.queryForObject("SELECT rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication "
                + "FROM pg_roles WHERE rolname=current_user", Boolean.class)).isFalse();
        assertThatThrownBy(flyway::clean).isInstanceOf(FlywayException.class).hasMessageContaining("cleanDisabled");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM products", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM app_users", Long.class)).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v3/api-docs", "/v3/api-docs.yaml", "/swagger-ui/index.html", "/swagger-ui.html"})
    void productionDisablesSwaggerEvenWithDevelopmentDocsVariableEnabled(String path) {
        assertThat(http.getForEntity(path, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness"})
    void productionHealthOmitsDatabaseAndConfigurationDetails(String path) {
        var response = http.getForEntity(path, JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().has("components")).isFalse();
        assertThat(response.getBody().has("details")).isFalse();
        assertThat(response.getBody().path("status").asText()).isEqualTo("UP");
        assertThat(response.getBody().toString()).doesNotContain(TestSecurity.PASSWORD, "production_test_app");
    }

    @Test
    void productionKeepsMetricsAdminOnlyAndSensitiveManagementEndpointsDenied() {
        assertThat(http.getForEntity("/actuator/metrics", String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        var customer = users.saveAndFlush(AppUser.customer("production-customer@example.com", TestSecurity.PASSWORD_HASH));
        Long adminId = jdbc.queryForObject("INSERT INTO app_users(email,password_hash,role,created_at) "
                + "VALUES (?,?,'ADMIN',now()) RETURNING id", Long.class,
                "production-admin@example.com", TestSecurity.PASSWORD_HASH);
        var admin = users.findById(adminId).orElseThrow();
        assertThat(http.exchange("/actuator/metrics", HttpMethod.GET, authenticated(customer), JsonNode.class)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(http.exchange("/actuator/metrics", HttpMethod.GET, authenticated(admin), JsonNode.class)
                .getStatusCode()).isEqualTo(HttpStatus.OK);
        for (String endpoint : new String[]{"env", "configprops", "heapdump", "loggers", "health/db"}) {
            assertThat(http.exchange("/actuator/" + endpoint, HttpMethod.GET, authenticated(admin), JsonNode.class)
                    .getStatusCode()).as(endpoint).isEqualTo(HttpStatus.FORBIDDEN);
        }
    }

    @Test
    void productionConfiguresGracefulShutdownAndDoesNotTrustArbitraryForwardedHeaders() {
        assertThat(environment.getProperty("server.shutdown")).isEqualTo("graceful");
        assertThat(environment.getProperty("spring.lifecycle.timeout-per-shutdown-phase", Duration.class))
                .isEqualTo(Duration.ofSeconds(30));
        assertThat(environment.getProperty("spring.task.scheduling.shutdown.await-termination", Boolean.class)).isTrue();
        assertThat(environment.getProperty("spring.task.scheduling.shutdown.await-termination-period", Duration.class))
                .isEqualTo(Duration.ofSeconds(20));
        assertThat(environment.getProperty("server.forward-headers-strategy")).isEqualTo("none");
    }

    private HttpEntity<Void> authenticated(AppUser user) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(tokens.issue(user).accessToken());
        return new HttpEntity<>(headers);
    }
}
