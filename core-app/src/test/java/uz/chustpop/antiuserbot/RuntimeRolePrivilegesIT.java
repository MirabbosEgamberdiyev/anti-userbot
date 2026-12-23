package uz.chustpop.antiuserbot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import uz.chustpop.antiuserbot.shared.config.DatabasePrivilegeVerifier;

/**
 * Production layout: Flyway migrates as the owner, the application connects as a separate,
 * least-privilege role. The role here has a non-default name and APP_DB_USER is not set, the way a
 * container started without the compose env file sees it. Before the fix V6 granted nothing to that
 * role and every query failed with "permission denied" while readiness stayed green.
 */
@SpringBootTest
@ActiveProfiles("test")
class RuntimeRolePrivilegesIT {

    private static final String RUNTIME_ROLE = "custom_runtime_role";
    private static final String RUNTIME_PASSWORD = "runtime_test_pw";

    @SuppressWarnings("resource")
    private static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:16-alpine")
                    .withDatabaseName("anti_userbot_roles")
                    .withUsername("anti_userbot_owner")
                    .withPassword("owner_test_pw");

    static {
        POSTGRES.start();
        execAsOwner(
                "CREATE ROLE "
                        + RUNTIME_ROLE
                        + " LOGIN PASSWORD '"
                        + RUNTIME_PASSWORD
                        + "'; CREATE ROLE no_grants_role LOGIN PASSWORD 'none_pw';");
    }

    /**
     * Exactly the variables the core-app container receives; APP_DB_USER is deliberately absent.
     */
    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("SPRING_DATASOURCE_URL", POSTGRES::getJdbcUrl);
        registry.add("SPRING_DATASOURCE_USERNAME", () -> RUNTIME_ROLE);
        registry.add("SPRING_DATASOURCE_PASSWORD", () -> RUNTIME_PASSWORD);
        registry.add("SPRING_FLYWAY_USER", POSTGRES::getUsername);
        registry.add("SPRING_FLYWAY_PASSWORD", POSTGRES::getPassword);
    }

    @AfterAll
    static void stop() {
        POSTGRES.stop();
    }

    @Autowired private JdbcTemplate jdbcTemplate;

    @Test
    void applicationRunsAsTheRuntimeRoleWithTheGrantsItNeeds() {
        assertThat(jdbcTemplate.queryForObject("SELECT current_user", String.class))
                .isEqualTo(RUNTIME_ROLE);
        assertThat(
                        jdbcTemplate.queryForList(
                                "SELECT relname FROM pg_class WHERE relname IN ('outbox_tasks',"
                                        + " 'members', 'admin_login_codes', 'bot_runtime_state')"
                                        + " AND has_table_privilege(oid, 'INSERT')"
                                        + " AND has_table_privilege(oid, 'UPDATE')",
                                String.class))
                .containsExactlyInAnyOrder(
                        "outbox_tasks", "members", "admin_login_codes", "bot_runtime_state");
        // A real write path through the runtime role.
        jdbcTemplate.update(
                "INSERT INTO processed_updates (update_id, update_type, received_at)"
                        + " VALUES (424242, 'message', now())");
        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT count(*) FROM processed_updates WHERE update_id = 424242",
                                Long.class))
                .isEqualTo(1L);
    }

    @Test
    void appendOnlyTablesStayAppendOnlyForTheRuntimeRole() {
        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT has_table_privilege('evidence', 'INSERT')"
                                        + " AND NOT has_table_privilege('evidence', 'UPDATE')"
                                        + " AND NOT has_table_privilege('evidence', 'DELETE')"
                                        + " AND has_table_privilege('admin_audit_log', 'INSERT')"
                                        + " AND NOT has_table_privilege('admin_audit_log',"
                                        + " 'UPDATE')"
                                        + " AND NOT has_table_privilege('admin_audit_log',"
                                        + " 'DELETE')",
                                Boolean.class))
                .isTrue();
    }

    @Test
    void verifierRefusesARoleWithoutGrants() {
        DriverManagerDataSource ungranted =
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), "no_grants_role", "none_pw");
        DatabasePrivilegeVerifier verifier =
                new DatabasePrivilegeVerifier(new JdbcTemplate(ungranted));

        assertThatThrownBy(verifier::verify)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no_grants_role")
                .hasMessageContaining("outbox_tasks")
                .hasMessageContaining("APP_DB_USER");
    }

    private static void execAsOwner(String sql) {
        try (Connection c =
                        DriverManager.getConnection(
                                POSTGRES.getJdbcUrl(),
                                POSTGRES.getUsername(),
                                POSTGRES.getPassword());
                Statement st = c.createStatement()) {
            st.execute(sql);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
