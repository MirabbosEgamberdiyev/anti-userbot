package uz.chustpop.antiuserbot.shared.config;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Refuses to start when the role the application connects as cannot use the application's tables.
 *
 * <p>Flyway runs as the schema owner and grants table privileges to the runtime role named by the
 * {@code app_db_user} placeholder. When that name does not match the role in {@code
 * spring.datasource.username}, every query fails with "permission denied" while the health checks
 * stay green. Checking once, right after the migrations and before the web server and the
 * schedulers start, turns that silent outage into a startup failure that names the problem.
 *
 * <p>Append-only tables ({@code evidence}, {@code admin_audit_log}) need only SELECT and INSERT;
 * every other table also needs UPDATE.
 */
@Component
public class DatabasePrivilegeVerifier implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(DatabasePrivilegeVerifier.class);

    static final String MISSING_PRIVILEGES_SQL =
            """
            SELECT c.relname
            FROM pg_class c
            JOIN pg_namespace n ON n.oid = c.relnamespace
            WHERE n.nspname = current_schema()
              AND c.relkind IN ('r', 'p')
              AND c.relname <> 'flyway_schema_history'
              AND NOT (
                    has_table_privilege(c.oid, 'SELECT')
                AND has_table_privilege(c.oid, 'INSERT')
                AND (c.relname IN ('evidence', 'admin_audit_log', 'detection_feedback')
                     OR has_table_privilege(c.oid, 'UPDATE')))
            ORDER BY c.relname
            """;

    private final JdbcTemplate jdbcTemplate;

    public DatabasePrivilegeVerifier(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void afterPropertiesSet() {
        verify();
    }

    /** Throws {@link IllegalStateException} naming the tables the current role cannot use. */
    public void verify() {
        String role = jdbcTemplate.queryForObject("SELECT current_user", String.class);
        List<String> missing = jdbcTemplate.queryForList(MISSING_PRIVILEGES_SQL, String.class);
        Boolean canPurge =
                jdbcTemplate.queryForObject(
                        "SELECT to_regprocedure('purge_expired_evidence(timestamptz)') IS NULL"
                                + " OR has_function_privilege("
                                + "'purge_expired_evidence(timestamptz)', 'EXECUTE')",
                        Boolean.class);
        if (!missing.isEmpty() || !Boolean.TRUE.equals(canPurge)) {
            throw new IllegalStateException(
                    "Database role '"
                            + role
                            + "' lacks the runtime privileges on "
                            + (missing.isEmpty() ? "purge_expired_evidence()" : missing)
                            + ". Flyway grants them to the role named by APP_DB_USER (default:"
                            + " spring.datasource.username); make both name the same role and"
                            + " restart, or grant the privileges by hand.");
        }
        log.info("Database runtime privileges verified for role '{}'", role);
    }
}
