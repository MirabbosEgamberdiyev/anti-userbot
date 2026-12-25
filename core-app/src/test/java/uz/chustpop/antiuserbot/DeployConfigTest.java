package uz.chustpop.antiuserbot;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** Checks on the deployment files that no compiler or unit test would notice. */
class DeployConfigTest {

    private static final Path DEPLOY = locateDeployDir();

    @Test
    void prometheusSendsAlertsToTheAlertmanagerServiceOfTheComposeFile() throws IOException {
        Map<String, Object> alerting = map(yaml("prometheus/prometheus.yml").get("alerting"));
        Map<String, Object> alertmanager = map(list(alerting.get("alertmanagers")).getFirst());
        Map<String, Object> staticConfig = map(list(alertmanager.get("static_configs")).getFirst());
        assertThat(list(staticConfig.get("targets"))).containsExactly("alertmanager:9093");

        Map<String, Object> services = map(yaml("docker-compose.yml").get("services"));
        assertThat(services).containsKey("alertmanager");
        assertThat(list(map(services.get("alertmanager")).get("ports")))
                .allSatisfy(port -> assertThat(port.toString()).startsWith("127.0.0.1:"));
    }

    @Test
    void everyAlertSeverityIsRoutedToAReceiverThatWritesToTelegram() throws IOException {
        Map<String, Object> config = yaml("alertmanager/alertmanager.yml.tmpl");
        Map<String, Object> route = map(config.get("route"));
        Set<String> telegramReceivers = new TreeSet<>();
        for (Object receiver : list(config.get("receivers"))) {
            if (map(receiver).get("telegram_configs") != null) {
                telegramReceivers.add(map(receiver).get("name").toString());
            }
        }
        List<String> used = new ArrayList<>();
        used.add(route.get("receiver").toString());
        if (route.get("routes") != null) {
            list(route.get("routes")).stream()
                    .map(r -> map(r).get("receiver"))
                    .filter(Objects::nonNull)
                    .forEach(r -> used.add(r.toString()));
        }
        assertThat(telegramReceivers).containsAll(used);
    }

    @Test
    void secretsComeFromTheEnvironmentOnly() throws IOException {
        String template = Files.readString(DEPLOY.resolve("alertmanager/alertmanager.yml.tmpl"));
        assertThat(template)
                .contains("bot_token_file:")
                .contains("chat_id: ${TELEGRAM_CHAT_ID}")
                .doesNotContain("bot_token:");
        Map<String, Object> alertmanager =
                map(map(yaml("docker-compose.yml").get("services")).get("alertmanager"));
        assertThat(alertmanager).doesNotContainKey("env_file");
        assertThat(map(alertmanager.get("environment")).values())
                .allSatisfy(value -> assertThat(value.toString()).startsWith("${"));
    }

    @Test
    void workerContainerReceivesOnlyTheVariablesItUses() throws IOException {
        Map<String, Object> worker =
                map(map(yaml("docker-compose.yml").get("services")).get("monitor-worker"));

        assertThat(worker).doesNotContainKey("env_file");
        assertThat(map(worker.get("environment")))
                .containsOnlyKeys(
                        "CORE_APP_BASE_URL",
                        "INTERNAL_API_SECRET",
                        "MONITOR_WORKER_ID",
                        "TDLIB_ENABLED",
                        "TDLIB_API_ID",
                        "TDLIB_API_HASH",
                        "TDLIB_PHONE_NUMBER",
                        "TDLIB_SESSION_DIR");
    }

    /** The poller waits 60 s between attempts, and up to 30 s more for a database connection. */
    @Test
    void failuresAtTheSlowestRetryPaceStillRaiseAnAlert() throws IOException {
        assertThat(firesWhenCounterRisesEvery(60, 3600, "TelegramPollingErrors")).isTrue();
        assertThat(firesWhenCounterRisesEvery(120, 3600, "TelegramUpdateRetries")).isTrue();
    }

    @Test
    void shortNetworkFailureDoesNotRaiseAPollingAlert() throws IOException {
        assertThat(firesWhenCounterRisesEvery(5, 60, "TelegramPollingErrors")).isFalse();
    }

    /** Evaluates "increase(counter[Nm]) > X for Mm" every 15 s for an hour. */
    private static boolean firesWhenCounterRisesEvery(
            int seconds, int failureLastsSeconds, String alert) throws IOException {
        Map<String, Object> group =
                map(list(yaml("prometheus/alerts.yml").get("groups")).getFirst());
        Map<String, Object> rule =
                list(group.get("rules")).stream()
                        .map(r -> map(r))
                        .filter(r -> alert.equals(r.get("alert")))
                        .findFirst()
                        .orElseThrow();
        Matcher expr =
                Pattern.compile("increase\\(.*\\[(\\d+)m]\\)+ > (\\d+)")
                        .matcher(rule.get("expr").toString());
        assertThat(expr.find()).isTrue();
        int window = Integer.parseInt(expr.group(1)) * 60;
        int threshold = Integer.parseInt(expr.group(2));
        int holdFor = Integer.parseInt(rule.get("for").toString().replace("m", "")) * 60;

        int trueSince = -1;
        for (int now = 0; now <= 3600; now += 15) {
            int counted = Math.min(now, failureLastsSeconds) / seconds;
            int countedBefore =
                    Math.min(Math.max(now - window, 0), failureLastsSeconds) / seconds;
            if (counted - countedBefore <= threshold) {
                trueSince = -1;
            } else if (trueSince < 0) {
                trueSince = now;
            }
            if (trueSince >= 0 && now - trueSince >= holdFor) {
                return true;
            }
        }
        return false;
    }

    private static Map<String, Object> yaml(String file) throws IOException {
        return map(new Yaml().load(Files.readString(DEPLOY.resolve(file))));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        assertThat(value).isInstanceOf(Map.class);
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object value) {
        assertThat(value).isInstanceOf(List.class);
        return (List<Object>) value;
    }

    private static Path locateDeployDir() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            if (Files.isRegularFile(dir.resolve("deploy/docker-compose.yml"))) {
                return dir.resolve("deploy");
            }
        }
        throw new IllegalStateException("deploy/ directory not found above the working directory");
    }
}
