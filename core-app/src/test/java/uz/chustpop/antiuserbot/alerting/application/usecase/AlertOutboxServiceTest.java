package uz.chustpop.antiuserbot.alerting.application.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import uz.chustpop.antiuserbot.alerting.application.port.out.AdminAlertRepository;
import uz.chustpop.antiuserbot.alerting.application.port.out.AdminAlertRepository.StoredAlert;
import uz.chustpop.antiuserbot.alerting.application.port.out.OutboxTaskRepository;
import uz.chustpop.antiuserbot.alerting.application.port.out.OutboxTaskRepository.OutboxTask;
import uz.chustpop.antiuserbot.alerting.application.port.out.TelegramMessagingClient;
import uz.chustpop.antiuserbot.alerting.application.port.out.TelegramMessagingClient.EditMessageCommand;
import uz.chustpop.antiuserbot.alerting.application.port.out.TelegramMessagingClient.TelegramSendResult;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService;

class AlertOutboxServiceTest {

    private static final long ADMIN_CHAT = -100L;
    private static final Instant NOW = Instant.parse("2026-12-26T10:00:00Z");

    @Test
    void rejectedPanelLinkDoesNotBlockTheAlertUpdate() {
        UUID alertId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        OutboxTask task = mock(OutboxTask.class);
        when(task.id()).thenReturn(taskId);
        when(task.taskType()).thenReturn("DISPATCH_ALERT");
        when(task.aggregateId()).thenReturn(alertId);
        when(task.payload()).thenReturn(Map.of());
        OutboxTaskRepository tasks = mock(OutboxTaskRepository.class);
        when(tasks.claimPendingBatch(any(), any(), anyInt())).thenReturn(List.of(task));
        StoredAlert alert = mock(StoredAlert.class);
        when(alert.id()).thenReturn(alertId);
        when(alert.adminChatId()).thenReturn(ADMIN_CHAT);
        when(alert.telegramMessageId()).thenReturn(7L);
        when(alert.resolutionStatus()).thenReturn("OPEN");
        when(alert.riskLevel()).thenReturn("CRITICAL");
        when(alert.renderedText()).thenReturn("Risk: CRITICAL");
        AdminAlertRepository alerts = mock(AdminAlertRepository.class);
        when(alerts.findById(alertId)).thenReturn(Optional.of(alert));
        AntiUserbotProperties properties = mock(AntiUserbotProperties.class, RETURNS_DEEP_STUBS);
        when(properties.telegram().adminChatId()).thenReturn(ADMIN_CHAT);
        when(properties.telegram().adminPanelBaseUrl()).thenReturn("https://bot.example.uz/admin");
        CallbackTokenService tokens = mock(CallbackTokenService.class);
        when(tokens.sign(any(), any())).thenReturn("token");
        TelegramMessagingClient telegram = mock(TelegramMessagingClient.class);
        when(telegram.editMessageText(any()))
                .thenAnswer(
                        call -> {
                            EditMessageCommand edit = call.getArgument(0);
                            return hasLink(edit)
                                    ? new TelegramSendResult.PermanentFailure(
                                            400, "Bad Request: BUTTON_URL_INVALID")
                                    : new TelegramSendResult.NotModified();
                        });

        new AlertOutboxService(
                        tasks,
                        alerts,
                        mock(MemberQueryPort.class),
                        telegram,
                        tokens,
                        properties,
                        new SimpleMeterRegistry(),
                        Clock.fixed(NOW, ZoneOffset.UTC))
                .processPendingBatch();

        verify(tasks, never()).markFailed(any(), anyString(), any());
        verify(tasks).markCompleted(taskId, NOW);
        ArgumentCaptor<EditMessageCommand> edits =
                ArgumentCaptor.forClass(EditMessageCommand.class);
        verify(telegram, times(2)).editMessageText(edits.capture());
        assertThat(edits.getAllValues().get(0)).matches(AlertOutboxServiceTest::hasLink);
        assertThat(edits.getAllValues().get(1).toString()).contains("BAN");
        verify(alerts).markSent(eq(alertId), anyLong(), anyLong(), any());
    }

    private static boolean hasLink(EditMessageCommand edit) {
        return edit.toString().contains("Batafsil");
    }
}
