package uz.chustpop.antiuserbot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@Import(PostgresTestcontainersConfig.class)
@ActiveProfiles("test")
class AppendOnlyPrivilegeIT {

    @Autowired private DataSource dataSource;

    @Autowired private JdbcTemplate jdbcTemplate;

    @Test
    void appRoleCanInsertIntoAppendOnlyTablesButCannotUpdateOrDelete() throws Exception {
        jdbcTemplate.execute(
                """
                DO $$
                BEGIN
                    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'anti_userbot_app') THEN
                        CREATE ROLE anti_userbot_app LOGIN PASSWORD 'app_test_pw';
                    END IF;
                END
                $$;
                """);
        jdbcTemplate.execute("GRANT USAGE ON SCHEMA public TO anti_userbot_app");
        jdbcTemplate.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON members TO anti_userbot_app");
        jdbcTemplate.execute("REVOKE ALL ON evidence, admin_audit_log FROM anti_userbot_app");
        jdbcTemplate.execute(
                "GRANT SELECT, INSERT ON evidence, admin_audit_log TO anti_userbot_app");

        UUID memberId = UUID.randomUUID();
        UUID evidenceId = UUID.randomUUID();
        UUID auditId = UUID.randomUUID();

        String jdbcUrl = dataSource.getConnection().getMetaData().getURL();
        try (Connection conn =
                        DriverManager.getConnection(jdbcUrl, "anti_userbot_app", "app_test_pw");
                Statement st = conn.createStatement()) {
            st.executeUpdate(
                    """
                    INSERT INTO members (
                        id, telegram_user_id, membership_status, first_seen_at, last_seen_at,
                        created_at, updated_at, version
                    ) VALUES ('%s', 888777666, 'MEMBER', now(), now(), now(), now(), 0)
                    ON CONFLICT (telegram_user_id) DO NOTHING
                    """
                            .formatted(memberId));

            int evInserted =
                    st.executeUpdate(
                            """
                            INSERT INTO evidence (
                                id, member_id, signal_code, occurred_at, summary, details, dedup_key, created_at
                            ) VALUES (
                                '%s', (SELECT id FROM members WHERE telegram_user_id = 888777666),
                                'C2', now(), 'test', '{}'::jsonb, 'priv-test-%s', now()
                            )
                            """
                                    .formatted(evidenceId, evidenceId));
            assertThat(evInserted).isEqualTo(1);

            int auditInserted =
                    st.executeUpdate(
                            """
                            INSERT INTO admin_audit_log (
                                id, actor_role, action, details, occurred_at, created_at
                            ) VALUES ('%s', 'ADMIN', 'TEST', '{}'::jsonb, now(), now())
                            """
                                    .formatted(auditId));
            assertThat(auditInserted).isEqualTo(1);

            assertThatThrownBy(
                            () ->
                                    st.executeUpdate(
                                            "UPDATE evidence SET summary = 'tampered' WHERE id = '"
                                                    + evidenceId
                                                    + "'"))
                    .hasMessageContaining("permission denied");

            assertThatThrownBy(
                            () ->
                                    st.executeUpdate(
                                            "DELETE FROM evidence WHERE id = '" + evidenceId + "'"))
                    .hasMessageContaining("permission denied");

            assertThatThrownBy(
                            () ->
                                    st.executeUpdate(
                                            "UPDATE admin_audit_log SET action = 'TAMPERED' WHERE id = '"
                                                    + auditId
                                                    + "'"))
                    .hasMessageContaining("permission denied");

            assertThatThrownBy(
                            () ->
                                    st.executeUpdate(
                                            "DELETE FROM admin_audit_log WHERE id = '"
                                                    + auditId
                                                    + "'"))
                    .hasMessageContaining("permission denied");
        }
    }
}
