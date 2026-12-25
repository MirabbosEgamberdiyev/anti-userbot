package uz.chustpop.antiuserbot.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import it.tdlight.client.InputParameter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import uz.chustpop.antiuserbot.worker.client.CoreAppHttpClient;
import uz.chustpop.antiuserbot.worker.config.MonitorWorkerProperties;
import uz.chustpop.antiuserbot.worker.config.MonitorWorkerProperties.TdlibProperties;
import uz.chustpop.antiuserbot.worker.service.PassiveExternalMessageRelay;
import uz.chustpop.antiuserbot.worker.tdlib.TdlibAuthCoordinator;
import uz.chustpop.antiuserbot.worker.web.TdlibControlController;
import uz.chustpop.antiuserbot.worker.web.WorkerInternalSecretFilter;

class TdlibAuthCoordinatorAndControllerTest {

    @Test
    void deliversOtpAndPasswordFuturesAndEnforcesInternalSecret() throws Exception {
        MonitorWorkerProperties props =
                new MonitorWorkerProperties(
                        "worker-1",
                        "http://localhost:8080",
                        "top-secret",
                        new TdlibProperties(
                                true, 123, "hash", "+998901234567", "./tmp", 60000L, 30000L));
        PassiveExternalMessageRelay relay =
                new PassiveExternalMessageRelay(
                        mock(CoreAppHttpClient.class), props, new SimpleMeterRegistry());
        TdlibAuthCoordinator coordinator = new TdlibAuthCoordinator(relay);

        CompletableFuture<String> codeFuture =
                coordinator.onParameterRequest(InputParameter.ASK_CODE, null);
        assertThat(relay.currentAuthState()).isEqualTo("WAIT_CODE");
        assertThat(coordinator.currentStatus().awaitingCode()).isTrue();

        MockMvc mvc =
                MockMvcBuilders.standaloneSetup(new TdlibControlController(coordinator))
                        .addFilters(new WorkerInternalSecretFilter(props))
                        .build();

        // Missing secret -> 401
        mvc.perform(get("/internal/v1/tdlib/status")).andExpect(status().isUnauthorized());

        // Valid secret delivers code
        mvc.perform(
                        post("/internal/v1/tdlib/auth/code")
                                .header("X-Internal-Secret", "top-secret")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"code\":\"12 345\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted").value(true));

        assertThat(codeFuture.get()).isEqualTo("12345");
    }

    @Test
    void mistypedCodeAndPasswordCanBeEnteredAgain() {
        MonitorWorkerProperties props =
                new MonitorWorkerProperties(
                        "worker-1",
                        "http://localhost:8080",
                        "top-secret",
                        new TdlibProperties(
                                true, 123, "hash", "+998901234567", "./tmp", 60000L, 30000L));
        PassiveExternalMessageRelay relay =
                new PassiveExternalMessageRelay(
                        mock(CoreAppHttpClient.class), props, new SimpleMeterRegistry());
        TdlibAuthCoordinator coordinator = new TdlibAuthCoordinator(relay);
        List<String> resent = new ArrayList<>();
        coordinator.registerRetrySender((parameter, value) -> resent.add(parameter + ":" + value));

        // TDLib does not ask again after a wrong code; it just stays in the same state.
        coordinator.onParameterRequest(InputParameter.ASK_CODE, null);
        assertThat(coordinator.submitCode("11111").accepted()).isTrue();
        assertThat(coordinator.submitCode("22 222").accepted()).isTrue();
        coordinator.onParameterRequest(InputParameter.ASK_PASSWORD, null);
        assertThat(coordinator.submitPassword("wrong").accepted()).isTrue();
        assertThat(coordinator.submitPassword("right").accepted()).isTrue();
        assertThat(resent).containsExactly("ASK_CODE:22222", "ASK_PASSWORD:right");

        relay.updateTdlibState("UP", "READY", "");
        assertThat(coordinator.submitCode("33333").accepted()).isFalse();
        assertThat(coordinator.submitPassword("late").accepted()).isFalse();
    }
}
