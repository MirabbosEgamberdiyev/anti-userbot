package uz.chustpop.antiuserbot;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * Every core-app metric that deploy/prometheus/alerts.yml or the Grafana dashboard queries is
 * exported right after startup, before any event happened: a counter that only appears on its first
 * increment leaves panels empty and makes the rules blind to a fresh deployment.
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PostgresTestcontainersConfig.class)
@ActiveProfiles("test")
@AutoConfigureMetrics
class MetricsContractIT {

    private static final Pattern ALERT_EXPR = Pattern.compile("(?m)^\\s*expr:\\s*(.+)$");
    private static final Pattern DASHBOARD_EXPR = Pattern.compile("\"expr\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern IDENTIFIER = Pattern.compile("\\b([a-z][a-z0-9_]*_[a-z0-9_]+)\\b");
    private static final Set<String> PROMQL_WORDS =
            Set.of(
                    "max_over_time",
                    "min_over_time",
                    "avg_over_time",
                    "sum_over_time",
                    "count_over_time",
                    "last_over_time",
                    "histogram_quantile",
                    "label_replace",
                    "group_left",
                    "group_right",
                    "absent_over_time",
                    "clamp_min",
                    "clamp_max");

    @Autowired private TestRestTemplate restTemplate;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private MeterRegistry meterRegistry;

    /**
     * The outbox gauges feed the OutboxStuck alert: they must report the real backlog (the stats
     * query used to fail on every scrape, leaving NaN and a rule that could never fire).
     */
    @Test
    void outboxGaugesReportTheRealBacklog() {
        jdbcTemplate.execute("TRUNCATE TABLE outbox_tasks");
        try {
            // Due tomorrow so the running outbox scheduler leaves them alone.
            insertTask("PENDING", "now() - interval '20 minutes'", "now() + interval '1 day'");
            insertTask("PENDING", "now() - interval '5 minutes'", "now() + interval '1 day'");
            insertTask("PROCESSING", "now()", "now() + interval '1 day'");
            insertTask("FAILED", "now() - interval '1 hour'", "now()");
            insertTask("FAILED", "now() - interval '30 hours'", "now()");
            insertTask("COMPLETED", "now() - interval '2 hours'", "now()");

            // The gauges cache one snapshot for 5 s; wait for a fresh one.
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(15);
            while (gauge("outbox_pending_tasks") != 2.0 && System.nanoTime() < deadline) {
                sleepQuietly(250);
            }
            assertThat(gauge("outbox_pending_tasks")).isEqualTo(2.0);
            assertThat(gauge("outbox_processing_tasks")).isEqualTo(1.0);
            assertThat(gauge("outbox_failed_tasks_24h")).isEqualTo(1.0);
            assertThat(gauge("outbox_oldest_pending_seconds")).isBetween(1190.0, 1300.0);
        } finally {
            jdbcTemplate.execute("TRUNCATE TABLE outbox_tasks");
        }
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private double gauge(String name) {
        return meterRegistry.get(name).gauge().value();
    }

    /** {@code updated_at} and {@code created_at} share {@code at}, as for a task touched once. */
    private void insertTask(String status, String at, String availableAt) {
        jdbcTemplate.update(
                "INSERT INTO outbox_tasks (id, task_type, aggregate_id, payload, status, attempts,"
                        + " available_at, created_at, updated_at) VALUES (gen_random_uuid(),"
                        + " 'SEND_NOTICE', gen_random_uuid(), '{}'::jsonb, ?, 1, "
                        + availableAt
                        + ", "
                        + at
                        + ", "
                        + at
                        + ")",
                status);
    }

    @Test
    void everyMetricUsedByAlertsAndDashboardsIsExportedAtStartup() throws IOException {
        Path deploy = locateDeployDir();
        Set<String> used = new TreeSet<>();
        collect(Files.readString(deploy.resolve("prometheus/alerts.yml")), ALERT_EXPR, used);
        collect(
                Files.readString(deploy.resolve("grafana/dashboards/anti-userbot-overview.json")),
                DASHBOARD_EXPR,
                used);
        // worker_* series come from monitor-worker (checked by its own test); "up" is Prometheus'.
        used.removeIf(name -> name.startsWith("worker_"));
        assertThat(used).as("metric names found in alerts/dashboard").hasSizeGreaterThan(10);

        ResponseEntity<String> scrape =
                restTemplate.getForEntity("/actuator/prometheus", String.class);
        assertThat(scrape.getStatusCode()).isEqualTo(HttpStatus.OK);
        Set<String> exported = new TreeSet<>();
        for (String line : scrape.getBody().split("\n")) {
            if (!line.isBlank() && !line.startsWith("#")) {
                exported.add(line.split("[{ ]", 2)[0]);
            }
        }

        assertThat(exported).as("series exported by core-app at startup").containsAll(used);
    }

    private static void collect(String text, Pattern exprPattern, Set<String> into) {
        Matcher expr = exprPattern.matcher(text);
        while (expr.find()) {
            String cleaned =
                    expr.group(1)
                            .replaceAll("\\{[^}]*}", "")
                            .replaceAll("\\[[^]]*]", "")
                            .replaceAll("\"[^\"]*\"", "");
            Matcher id = IDENTIFIER.matcher(cleaned);
            while (id.find()) {
                if (!PROMQL_WORDS.contains(id.group(1))) {
                    into.add(id.group(1));
                }
            }
        }
    }

    private static Path locateDeployDir() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path candidate = dir.resolve("deploy/prometheus/alerts.yml");
            if (Files.exists(candidate)) {
                return dir.resolve("deploy");
            }
        }
        throw new IllegalStateException("deploy/ directory not found above the working directory");
    }
}
