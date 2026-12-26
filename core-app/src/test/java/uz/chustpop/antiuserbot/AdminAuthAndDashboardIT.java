package uz.chustpop.antiuserbot;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import uz.chustpop.antiuserbot.admin.application.usecase.AdminAuthService;
import uz.chustpop.antiuserbot.admin.application.usecase.AdminAuthService.IssuedCode;

@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(PostgresTestcontainersConfig.class)
@ActiveProfiles("test")
class AdminAuthAndDashboardIT {

    @Autowired private TestRestTemplate restTemplate;
    @Autowired private AdminAuthService authService;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private ApplicationContext applicationContext;

    @BeforeEach
    void clean() {
        jdbcTemplate.execute("TRUNCATE TABLE admin_login_codes CASCADE");
    }

    @Test
    void exchangesSingleUseBotLoginCodeForJwtAndServesCspProtectedAdminUi() throws Exception {
        IssuedCode issued = authService.issueOneTimeCode(910000001L, "OWNER");

        HttpHeaders jsonHeaders = new HttpHeaders();
        jsonHeaders.setContentType(MediaType.APPLICATION_JSON);

        ResponseEntity<String> tokenRes =
                restTemplate.postForEntity(
                        "/api/v1/auth/token",
                        new HttpEntity<>("{\"code\":\"" + issued.code() + "\"}", jsonHeaders),
                        String.class);
        assertThat(tokenRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode tokenJson = objectMapper.readTree(tokenRes.getBody());
        String jwt = tokenJson.path("accessToken").asString();
        assertThat(jwt).isNotBlank();
        assertThat(tokenJson.path("role").asString()).isEqualTo("OWNER");

        // Replaying the same single-use code must fail with 401
        ResponseEntity<String> replayRes =
                restTemplate.postForEntity(
                        "/api/v1/auth/token",
                        new HttpEntity<>("{\"code\":\"" + issued.code() + "\"}", jsonHeaders),
                        String.class);
        assertThat(replayRes.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // Exchanged JWT grants access to OWNER audit-log, system overview, and stats APIs
        HttpHeaders authHeaders = new HttpHeaders();
        authHeaders.setBearerAuth(jwt);
        ResponseEntity<String> overviewRes =
                restTemplate.exchange(
                        "/api/v1/system/overview",
                        HttpMethod.GET,
                        new HttpEntity<>(authHeaders),
                        String.class);
        assertThat(overviewRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(overviewRes.getBody())
                .contains("\"monitoredGroup\"")
                .contains("\"worker\"")
                .contains("\"outbox\"");

        ResponseEntity<String> auditRes =
                restTemplate.exchange(
                        "/api/v1/audit-log",
                        HttpMethod.GET,
                        new HttpEntity<>(authHeaders),
                        String.class);
        assertThat(auditRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        // The successful login itself is in the audit log, without the code or the token.
        assertThat(auditRes.getBody()).contains("ADMIN_WEB_LOGIN").contains("910000001");
        assertThat(auditRes.getBody()).doesNotContain(issued.code()).doesNotContain(jwt);

        // Static Admin Dashboard + CSP headers
        ResponseEntity<String> htmlRes =
                restTemplate.getForEntity("/admin/index.html", String.class);
        assertThat(htmlRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(htmlRes.getBody()).contains("PosbonOnlineBot Admin");
        assertThat(htmlRes.getHeaders().getFirst("Content-Security-Policy"))
                .contains("script-src 'self'");
        assertThat(restTemplate.getForEntity("/admin/app.js", String.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(restTemplate.getForEntity("/admin/app.css", String.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }

    @Test
    void runsOnPureSpringJdbcWithoutJpaOrHibernateBeans() {
        assertThat(applicationContext.getBeanNamesForType(JdbcTemplate.class)).isNotEmpty();
        assertThat(applicationContext.containsBean("entityManagerFactory")).isFalse();
        assertThat(applicationContext.containsBean("jpaMappingContext")).isFalse();
    }
}
