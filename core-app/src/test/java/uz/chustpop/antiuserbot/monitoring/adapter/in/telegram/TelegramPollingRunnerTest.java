package uz.chustpop.antiuserbot.monitoring.adapter.in.telegram;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;
import uz.chustpop.antiuserbot.monitoring.application.port.in.ProcessTelegramUpdateUseCase;
import uz.chustpop.antiuserbot.monitoring.application.port.in.ProcessTelegramUpdateUseCase.TelegramUpdateCommand;
import uz.chustpop.antiuserbot.monitoring.application.port.out.BotRuntimeStateRepository;
import uz.chustpop.antiuserbot.monitoring.domain.event.AdminChatCommandEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.BotMembershipUpdatedEvent;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;

class TelegramPollingRunnerTest {

    private WireMockServer wireMock;
    private ProcessTelegramUpdateUseCase processUseCase;
    private ApplicationEventPublisher eventPublisher;
    private BotRuntimeStateRepository runtimeStateRepository;
    private TelegramPollingRunner poller;
    private SimpleMeterRegistry meterRegistry;

    @BeforeEach
    void setUp() {
        wireMock = new WireMockServer(WireMockConfiguration.options().dynamicPort());
        wireMock.start();

        AntiUserbotProperties props =
                new AntiUserbotProperties(
                        new AntiUserbotProperties.TelegramProperties(
                                wireMock.baseUrl(),
                                "poll-token",
                                "secret",
                                -1001L,
                                -1002L,
                                List.of(100001L),
                                List.of(100001L),
                                1000L,
                                "https://admin.local",
                                true,
                                null,
                                true,
                                ""),
                        new AntiUserbotProperties.SecurityProperties(
                                "internal",
                                "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
                                "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
                                "YWJjZGVmZ2hpamtsbW5vcHFyc3R1dnd4eXowMTIzNDU=",
                                null),
                        new AntiUserbotProperties.DetectionProperties(
                                0.85, 24, 30, 3, 5, 5, 72, 24, 7, 24, 10, 90, 365, 10L, 30),
                        null,
                        null);

        processUseCase = mock(ProcessTelegramUpdateUseCase.class);
        when(processUseCase.process(any())).thenReturn(true);
        eventPublisher = mock(ApplicationEventPublisher.class);
        runtimeStateRepository = mock(BotRuntimeStateRepository.class);
        when(runtimeStateRepository.findPollingNextOffset()).thenReturn(Optional.empty());
        MonitoredGroupProvider groupProvider =
                new MonitoredGroupProvider() {
                    @Override
                    public long monitoredGroupId() {
                        return -1001L;
                    }

                    @Override
                    public Optional<LinkedGroup> linkedGroup() {
                        return Optional.of(new LinkedGroup(-1001L, "Test", "CONFIG"));
                    }
                };
        TelegramUpdateDispatcher dispatcher =
                new TelegramUpdateDispatcher(
                        processUseCase,
                        eventPublisher,
                        props,
                        groupProvider,
                        new TransactionTemplate(mock(PlatformTransactionManager.class)),
                        Clock.systemUTC());
        meterRegistry = new SimpleMeterRegistry();
        poller =
                new TelegramPollingRunner(
                        dispatcher,
                        new UpdateFailureTracker(meterRegistry),
                        RestClient.builder(),
                        props,
                        runtimeStateRepository,
                        new ObjectMapper(),
                        meterRegistry);
    }

    @AfterEach
    void tearDown() {
        wireMock.stop();
    }

    @Test
    void pollsUpdatesDispatchesMessageAndPersistsNextOffset() {
        wireMock.stubFor(
                get(urlPathEqualTo("/botpoll-token/getUpdates"))
                        .withQueryParam("offset", equalTo("0"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                """
                                                {
                                                  "ok": true,
                                                  "result": [
                                                    {
                                                      "update_id": 500,
                                                      "message": {
                                                        "message_id": 10,
                                                        "from": {"id": 777, "is_bot": false, "first_name": "Ali"},
                                                        "chat": {"id": -1001, "type": "supergroup"},
                                                        "date": 1700000000,
                                                        "text": "Odam bor Chustdan Toshkentga"
                                                      }
                                                    }
                                                  ]
                                                }
                                                """)));

        wireMock.stubFor(
                get(urlPathEqualTo("/botpoll-token/getUpdates"))
                        .withQueryParam("offset", equalTo("501"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody("{\"ok\":true,\"result\":[]}")));

        int count1 = poller.pollOnce(0);
        int count2 = poller.pollOnce(0);

        assertThat(count1).isEqualTo(1);
        assertThat(count2).isZero();

        ArgumentCaptor<TelegramUpdateCommand> captor =
                ArgumentCaptor.forClass(TelegramUpdateCommand.class);
        verify(processUseCase).process(captor.capture());
        assertThat(captor.getValue().updateId()).isEqualTo(500L);
        assertThat(captor.getValue().text()).contains("Odam bor");
        verify(runtimeStateRepository).savePollingNextOffset(eq(501L), any());

        wireMock.verify(
                getRequestedFor(urlPathEqualTo("/botpoll-token/getUpdates"))
                        .withQueryParam("offset", equalTo("501")));
    }

    @Test
    void loadsPersistedOffsetOnStartupAndResumesFromIt() {
        when(runtimeStateRepository.findPollingNextOffset()).thenReturn(Optional.of(900L));
        wireMock.stubFor(
                get(urlPathEqualTo("/botpoll-token/getMe"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"result\":{\"id\":911,\"username\":\"PosbonOnlineBot\"}}")));
        wireMock.stubFor(
                get(urlPathEqualTo("/botpoll-token/deleteWebhook"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody("{\"ok\":true,\"result\":true}")));
        wireMock.stubFor(
                get(urlPathEqualTo("/botpoll-token/getUpdates"))
                        .withQueryParam("offset", equalTo("900"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody("{\"ok\":true,\"result\":[]}")));

        poller.initializeBotSession();
        poller.pollOnce(0);

        wireMock.verify(
                getRequestedFor(urlPathEqualTo("/botpoll-token/getUpdates"))
                        .withQueryParam("offset", equalTo("900")));
    }

    @Test
    void pollsAdminSlashCommandAndMyChatMemberEvents() {
        wireMock.stubFor(
                get(urlPathEqualTo("/botpoll-token/getUpdates"))
                        .withQueryParam("offset", equalTo("0"))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                """
                                                {
                                                  "ok": true,
                                                  "result": [
                                                    {
                                                      "update_id": 600,
                                                      "message": {
                                                        "message_id": 11,
                                                        "from": {"id": 100001, "is_bot": false, "first_name": "Admin", "username": "adm"},
                                                        "chat": {"id": -1002, "type": "private"},
                                                        "date": 1700000000,
                                                        "text": "/start"
                                                      }
                                                    },
                                                    {
                                                      "update_id": 601,
                                                      "my_chat_member": {
                                                        "chat": {"id": -100555, "type": "supergroup", "title": "Chust Taksi"},
                                                        "from": {"id": 100001, "is_bot": false},
                                                        "date": 1700000001,
                                                        "new_chat_member": {"user": {"id": 911, "is_bot": true}, "status": "administrator"}
                                                      }
                                                    }
                                                  ]
                                                }
                                                """)));

        int count = poller.pollOnce(0);

        assertThat(count).isEqualTo(2);
        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, org.mockito.Mockito.times(2)).publishEvent(captor.capture());
        assertThat(captor.getAllValues().get(0)).isInstanceOf(AdminChatCommandEvent.class);
        AdminChatCommandEvent cmd = (AdminChatCommandEvent) captor.getAllValues().get(0);
        assertThat(cmd.chatId()).isEqualTo(-1002L);
        assertThat(cmd.actorTelegramUserId()).isEqualTo(100001L);
        assertThat(cmd.messageId()).isEqualTo(11L);
        assertThat(cmd.text()).isEqualTo("/start");

        assertThat(captor.getAllValues().get(1)).isInstanceOf(BotMembershipUpdatedEvent.class);
        BotMembershipUpdatedEvent mem = (BotMembershipUpdatedEvent) captor.getAllValues().get(1);
        assertThat(mem.chatId()).isEqualTo(-100555L);
        assertThat(mem.newStatus()).isEqualTo("administrator");
    }

    private void stubUpdates(long offset, String resultJson) {
        wireMock.stubFor(
                get(urlPathEqualTo("/botpoll-token/getUpdates"))
                        .withQueryParam("offset", equalTo(String.valueOf(offset)))
                        .willReturn(
                                aResponse()
                                        .withHeader("Content-Type", "application/json")
                                        .withBody("{\"ok\":true,\"result\":" + resultJson + "}")));
    }

    private static String groupMessage(long updateId, long messageId) {
        return """
                {"update_id": %d, "message": {"message_id": %d,
                  "from": {"id": 777, "is_bot": false, "first_name": "Ali"},
                  "chat": {"id": -1001, "type": "supergroup"},
                  "date": 1700000000, "text": "Odam bor"}}"""
                .formatted(updateId, messageId);
    }

    @Test
    void failedUpdateKeepsOffsetSoTelegramRedeliversItInOrder() {
        when(processUseCase.process(argThat(c -> c != null && c.updateId() == 700L)))
                .thenThrow(new IllegalStateException("db down"))
                .thenReturn(true);
        stubUpdates(0, "[" + groupMessage(699, 1) + "," + groupMessage(700, 2) + "]");
        stubUpdates(700, "[" + groupMessage(700, 2) + "]");

        assertThatThrownBy(() -> poller.pollOnce(0))
                .isInstanceOf(TelegramPollingRunner.UpdateRetryPendingException.class);
        // 699 succeeded, 700 failed: the next poll starts at 700, not 701.
        verify(runtimeStateRepository).savePollingNextOffset(eq(700L), any());
        verify(runtimeStateRepository, never()).savePollingNextOffset(eq(701L), any());

        assertThat(poller.pollOnce(0)).isEqualTo(1);
        verify(runtimeStateRepository).savePollingNextOffset(eq(701L), any());
        assertThat(
                        meterRegistry
                                .get("telegram_update_failures_total")
                                .tag("channel", "polling")
                                .tag("outcome", "retry")
                                .counter()
                                .count())
                .isEqualTo(1.0);
    }

    @Test
    void poisonUpdateIsSkippedAfterMaxAttemptsSoPollingIsNotStuck() {
        when(processUseCase.process(any())).thenThrow(new IllegalStateException("always"));
        stubUpdates(0, "[" + groupMessage(800, 3) + "]");

        for (int i = 1; i < UpdateFailureTracker.MAX_ATTEMPTS; i++) {
            assertThatThrownBy(() -> poller.pollOnce(0))
                    .isInstanceOf(TelegramPollingRunner.UpdateRetryPendingException.class);
        }
        assertThat(poller.pollOnce(0)).isZero();

        verify(runtimeStateRepository).savePollingNextOffset(eq(801L), any());
        assertThat(
                        meterRegistry
                                .get("telegram_update_failures_total")
                                .tag("channel", "polling")
                                .tag("outcome", "dropped")
                                .counter()
                                .count())
                .isEqualTo(1.0);
    }

    @Test
    void databaseOutageNeverCostsAnUpdateHoweverLongItLasts() {
        int outagePolls = UpdateFailureTracker.MAX_ATTEMPTS * 3;
        AtomicInteger calls = new AtomicInteger();
        when(processUseCase.process(any()))
                .thenAnswer(
                        inv -> {
                            if (calls.incrementAndGet() <= outagePolls) {
                                throw new CannotCreateTransactionException(
                                        "Could not open JDBC Connection for transaction",
                                        new SQLTransientConnectionException("pool timeout"));
                            }
                            return true;
                        });
        stubUpdates(0, "[" + groupMessage(810, 4) + "]");

        for (int i = 0; i < outagePolls; i++) {
            assertThatThrownBy(() -> poller.pollOnce(0))
                    .isInstanceOf(TelegramPollingRunner.UpdateRetryPendingException.class);
        }
        verify(runtimeStateRepository, never()).savePollingNextOffset(anyLong(), any());

        assertThat(poller.pollOnce(0)).isEqualTo(1);
        verify(runtimeStateRepository).savePollingNextOffset(eq(811L), any());
    }

    @Test
    void outageAttemptsDoNotUseUpTheAttemptsOfAPoisonUpdate() {
        AtomicInteger calls = new AtomicInteger();
        when(processUseCase.process(any()))
                .thenAnswer(
                        inv -> {
                            if (calls.incrementAndGet() <= UpdateFailureTracker.MAX_ATTEMPTS) {
                                throw new DataAccessResourceFailureException(
                                        "terminating connection",
                                        new SQLException("admin shutdown", "57P01"));
                            }
                            // A value PostgreSQL can never store: Spring reports it as a resource
                            // failure too, but the update itself is at fault.
                            throw new DataAccessResourceFailureException(
                                    "program limit", new SQLException("index row size", "54000"));
                        });
        stubUpdates(0, "[" + groupMessage(820, 5) + "]");

        for (int i = 1; i < UpdateFailureTracker.MAX_ATTEMPTS * 2; i++) {
            assertThatThrownBy(() -> poller.pollOnce(0))
                    .isInstanceOf(TelegramPollingRunner.UpdateRetryPendingException.class);
        }
        assertThat(poller.pollOnce(0)).isZero();
        verify(runtimeStateRepository).savePollingNextOffset(eq(821L), any());
    }

    @Test
    void duplicateAdminCommandUpdateIsNotExecutedAgain() {
        when(processUseCase.process(any())).thenReturn(false);
        stubUpdates(
                0,
                """
                [{"update_id": 650, "message": {"message_id": 12,
                  "from": {"id": 100001, "is_bot": false, "first_name": "Admin"},
                  "chat": {"id": -1002, "type": "supergroup"},
                  "date": 1700000000, "text": "/web_login owner"}}]""");

        assertThat(poller.pollOnce(0)).isEqualTo(1);

        verify(eventPublisher, never()).publishEvent(any());
    }
}
