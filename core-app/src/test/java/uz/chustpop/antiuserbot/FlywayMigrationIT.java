package uz.chustpop.antiuserbot;

import static org.assertj.core.api.Assertions.assertThat;

import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PostgresTestcontainersConfig.class)
@ActiveProfiles("test")
class FlywayMigrationIT {

    @Autowired private DataSource dataSource;

    @Autowired private TestRestTemplate restTemplate;

    @Test
    void flywayAppliedAllMandatoryTablesAndHealthIsUp() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        Integer tableCount =
                jdbc.queryForObject(
                        """
                SELECT count(*) FROM information_schema.tables
                WHERE table_schema = 'public'
                  AND table_name IN (
                    'processed_updates', 'members', 'member_username_history',
                    'group_messages', 'ad_fingerprints', 'external_sources',
                    'external_messages', 'leak_matches', 'evidence',
                    'risk_assessments', 'admin_alerts', 'moderation_decisions',
                    'whitelist', 'admin_audit_log', 'settings',
                    'worker_heartbeats', 'outbox_tasks'
                  )
                """,
                        Integer.class);
        assertThat(tableCount).isEqualTo(17);

        ResponseEntity<String> health = restTemplate.getForEntity("/actuator/health", String.class);
        assertThat(health.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(health.getBody()).contains("\"status\":\"UP\"");
    }
}
