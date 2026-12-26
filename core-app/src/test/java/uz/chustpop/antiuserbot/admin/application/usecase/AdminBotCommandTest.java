package uz.chustpop.antiuserbot.admin.application.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import uz.chustpop.antiuserbot.admin.application.port.out.GroupAccessPort;
import uz.chustpop.antiuserbot.admin.application.port.out.GroupAccessPort.GroupAccess;
import uz.chustpop.antiuserbot.admin.application.port.out.TelegramPublicChatLookupPort;
import uz.chustpop.antiuserbot.admin.application.port.out.TelegramPublicChatLookupPort.PublicChatInfo;
import uz.chustpop.antiuserbot.admin.application.port.out.WorkerControlPort;
import uz.chustpop.antiuserbot.admin.application.port.out.WorkerControlPort.AuthRelayResult;
import uz.chustpop.antiuserbot.admin.application.port.out.WorkerControlPort.WorkerControlStatus;
import uz.chustpop.antiuserbot.admin.application.usecase.AdminAuthService.IssuedCode;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort.OutboxSnapshot;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.DetectionStats;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase.ExternalSourceView;
import uz.chustpop.antiuserbot.externalsource.application.port.in.MonitorWorkerHeartbeatUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.ManageWhitelistUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.RecordAdminActionUseCase.AdminAction;
import uz.chustpop.antiuserbot.monitoring.application.port.in.LinkMonitoredGroupUseCase;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberQueryPort.MemberSnapshot;
import uz.chustpop.antiuserbot.monitoring.application.port.in.UpdateDeduplicationPort;
import uz.chustpop.antiuserbot.monitoring.domain.event.AdminChatCommandEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.BotMembershipUpdatedEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.TelegramCallbackReceivedEvent;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.config.HmacCallbackTokenService;
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider.LinkedGroup;

class AdminBotCommandTest {

    private AdminNotificationPort notificationPort;
    private ManageExternalSourcesUseCase externalSourcesUseCase;
    private ManageWhitelistUseCase whitelistUseCase;
    private MemberQueryPort memberQueryPort;
    private LinkMonitoredGroupUseCase linkMonitoredGroupUseCase;
    private MonitoredGroupProvider monitoredGroupProvider;
    private TelegramPublicChatLookupPort publicChatLookupPort;
    private WorkerControlPort workerControlPort;
    private AdminAuthService authService;
    private GroupAccessPort groupAccess;
    private HmacCallbackTokenService callbackTokens;
    private final RecordAdminActionUseCase auditUseCase = mock(RecordAdminActionUseCase.class);
    private AdminBotCommandService service;
    private Instant now;
    private final Set<Long> seenUpdates = new HashSet<>();
    private MonitorWorkerHeartbeatUseCase workerHeartbeatUseCase;
    private DetectionQueryPort detectionQueryPort;
    private DetectionSettingsProvider settingsProvider;
    private AntiUserbotProperties props;

    @BeforeEach
    void setUp() {
        now = Instant.parse("2026-12-21T10:00:00Z");
        notificationPort = mock(AdminNotificationPort.class);
        externalSourcesUseCase = mock(ManageExternalSourcesUseCase.class);
        workerHeartbeatUseCase = mock(MonitorWorkerHeartbeatUseCase.class);
        detectionQueryPort = mock(DetectionQueryPort.class);
        whitelistUseCase = mock(ManageWhitelistUseCase.class);
        memberQueryPort = mock(MemberQueryPort.class);
        linkMonitoredGroupUseCase = mock(LinkMonitoredGroupUseCase.class);
        monitoredGroupProvider = mock(MonitoredGroupProvider.class);
        settingsProvider = mock(DetectionSettingsProvider.class);
        publicChatLookupPort = mock(TelegramPublicChatLookupPort.class);
        workerControlPort = mock(WorkerControlPort.class);
        authService = mock(AdminAuthService.class);
        groupAccess = mock(GroupAccessPort.class);
        when(groupAccess.find(any()))
                .thenReturn(
                        Optional.of(
                                new GroupAccess(
                                        -100777888L, "Chust Pop Taksi", "supergroup", true, true)));

        when(settingsProvider.configuredAdminTelegramIds()).thenReturn(List.of(910000001L));
        when(notificationPort.outboxSnapshot()).thenReturn(new OutboxSnapshot(0, 0, 0, 0));
        when(detectionQueryPort.getStats(any(), any()))
                .thenReturn(new DetectionStats(4, 3, 1, 2, 0, 0.0));
        when(workerControlPort.fetchStatus())
                .thenReturn(
                        Optional.of(
                                new WorkerControlStatus(
                                        "AUTH_REQUIRED",
                                        "WAIT_CODE",
                                        "OTP kod kutilmoqda",
                                        0,
                                        true,
                                        false)));
        when(monitoredGroupProvider.linkedGroup()).thenReturn(Optional.empty());

        props =
                new AntiUserbotProperties(
                        new AntiUserbotProperties.TelegramProperties(
                                "https://api.telegram.org",
                                "token",
                                "secret",
                                0L,
                                910000001L,
                                List.of(910000001L),
                                1000L,
                                "http://localhost:18080/admin",
                                true,
                                null,
                                true),
                        new AntiUserbotProperties.SecurityProperties(
                                "internal",
                                "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
                                "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
                                "YWJjZGVmZ2hpamtsbW5vcHFyc3R1dnd4eXowMTIzNDU=",
                                "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="),
                        new AntiUserbotProperties.DetectionProperties(
                                0.85, 24, 30, 3, 5, 5, 72, 24, 7, 24, 10, 90, 365, 10L, 30),
                        null,
                        null);
        callbackTokens = new HmacCallbackTokenService(props);
        service = serviceAt(now);
    }

    private AdminBotCommandService serviceAt(Instant at) {
        UpdateDeduplicationPort dedup = (updateId, type, receivedAt) -> seenUpdates.add(updateId);
        return new AdminBotCommandService(
                notificationPort,
                externalSourcesUseCase,
                workerHeartbeatUseCase,
                detectionQueryPort,
                whitelistUseCase,
                memberQueryPort,
                new MonitoredGroupControlService(
                        notificationPort,
                        linkMonitoredGroupUseCase,
                        monitoredGroupProvider,
                        externalSourcesUseCase,
                        groupAccess,
                        callbackTokens,
                        auditUseCase,
                        props,
                        Clock.fixed(at, ZoneOffset.UTC)),
                monitoredGroupProvider,
                settingsProvider,
                publicChatLookupPort,
                workerControlPort,
                authService,
                callbackTokens,
                props,
                dedup,
                auditUseCase,
                Clock.fixed(at, ZoneOffset.UTC));
    }

    @Test
    void authorizedAdminStartShowsStatusAndTdlibState() {
        service.handleCommand(
                new AdminChatCommandEvent(
                        910000001L, 910000001L, "admin_user", 1L, "/start@PosbonOnlineBot", now));

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(notificationPort).sendToAdminChat(captor.capture());
        assertThat(captor.getValue())
                .contains("PosbonOnlineBot (Anti-Userbot)")
                .contains("910000001")
                .contains("ULANMAGAN")
                .contains("WAIT_CODE");
    }

    @Test
    void unauthorizedActorOrChatGetsNoDataButOneRateLimitedNotice() {
        // Stranger in a private chat with the bot: no status data, one short refusal.
        service.handleCommand(new AdminChatCommandEvent(999999L, 999999L, "/start", now));
        service.handleCommand(new AdminChatCommandEvent(999999L, 999999L, "/stats", now));
        // Configured admin, but outside the admin chat: told where commands work.
        service.handleCommand(new AdminChatCommandEvent(-1009999L, 910000001L, "/status", now));

        verify(notificationPort, never()).sendToAdminChat(any());
        verify(notificationPort, times(1))
                .sendToChat(eq(999999L), contains("faqat guruh ma'murlari uchun"));
        verify(notificationPort).sendToChat(eq(-1009999L), contains("faqat admin chatida"));
        verify(detectionQueryPort, never()).getStats(any(), any());
    }

    @Test
    void unauthorizedNoticeIsRepeatedOnlyAfterThirtyMinutes() {
        service.handleCommand(new AdminChatCommandEvent(999999L, 999999L, "/start", now));
        service.handleCommand(new AdminChatCommandEvent(999999L, 999999L, "/start", now));
        verify(notificationPort, times(1)).sendToChat(eq(999999L), any());
    }

    @Test
    void failingCommandReportsErrorToAdminChatInsteadOfThrowing() {
        when(externalSourcesUseCase.listAll()).thenThrow(new IllegalStateException("db down"));

        service.handleCommand(new AdminChatCommandEvent(910000001L, 910000001L, "/sources", now));

        verify(notificationPort).sendToAdminChat(contains("Buyruq bajarilmadi (/sources)"));
    }

    @Test
    void webLoginDefaultsToAdminRoleAndOwnerMustBeExplicit() {
        when(authService.issueOneTimeCode(910000001L, "ADMIN"))
                .thenReturn(new IssuedCode("ABCDE-23456", "ADMIN", now.plusSeconds(300)));
        when(authService.issueOneTimeCode(910000001L, "OWNER"))
                .thenReturn(new IssuedCode("FGHJK-23456", "OWNER", now.plusSeconds(300)));

        service.handleCommand(new AdminChatCommandEvent(910000001L, 910000001L, "/web_login", now));
        service.handleCommand(
                new AdminChatCommandEvent(910000001L, 910000001L, "/web_login owner", now));

        verify(authService).issueOneTimeCode(910000001L, "ADMIN");
        verify(authService).issueOneTimeCode(910000001L, "OWNER");
        verify(notificationPort).sendToAdminChat(contains("ABCDE-23456"));
        verify(notificationPort).sendToAdminChat(contains("FGHJK-23456"));
    }

    @Test
    void stateChangingCommandsAreAuditedWithoutCodesOrPasswords() {
        when(authService.issueOneTimeCode(910000001L, "OWNER"))
                .thenReturn(new IssuedCode("FGHJK-23456", "OWNER", now.plusSeconds(300)));
        when(workerControlPort.submitCode("54321"))
                .thenReturn(new AuthRelayResult(true, "OTP kod TDLib ga yuborildi"));

        service.handleCommand(
                new AdminChatCommandEvent(910000001L, 910000001L, "/web_login owner", now));
        service.handleCommand(
                new AdminChatCommandEvent(
                        910000001L, 910000001L, "boss", 91L, "/tdlib_code 54321", now));
        service.handleCommand(new AdminChatCommandEvent(910000001L, 910000001L, "/sources", now));

        ArgumentCaptor<AdminAction> audit = ArgumentCaptor.forClass(AdminAction.class);
        verify(auditUseCase, times(2)).record(audit.capture());
        AdminAction login = audit.getAllValues().get(0);
        assertThat(login.action()).isEqualTo("BOT_COMMAND");
        assertThat(login.actorTelegramId()).isEqualTo(910000001L);
        assertThat(login.details())
                .containsEntry("command", "/web_login")
                .containsEntry("argument", "owner")
                .containsEntry("outcome", "OK");
        AdminAction otp = audit.getAllValues().get(1);
        assertThat(otp.details()).containsEntry("command", "/tdlib_code");
        assertThat(otp.details()).doesNotContainKey("argument");
        assertThat(audit.getAllValues().toString())
                .doesNotContain("54321")
                .doesNotContain("FGHJK-23456");
    }

    @Test
    void addSourceRejectsNonNegativeChatIds() {
        service.handleCommand(
                new AdminChatCommandEvent(910000001L, 910000001L, "/add_source 12345", now));
        verify(externalSourcesUseCase, never()).registerOrReactivate(any());
    }

    @Test
    void managesSourcesWhitelistTdlibCodeAndWebLogin() {
        when(publicChatLookupPort.lookupPublicChat("@chust_taxi"))
                .thenReturn(
                        Optional.of(
                                new PublicChatInfo(
                                        -10090001L, "chust_taxi", "Chust Taksi", "CHANNEL")));
        UUID srcId = UUID.randomUUID();
        when(externalSourcesUseCase.registerOrReactivate(any()))
                .thenReturn(
                        new ExternalSourceView(
                                srcId,
                                -10090001L,
                                "chust_taxi",
                                "Chust Taksi",
                                "CHANNEL",
                                "ACTIVE",
                                "https://t.me/chust_taxi",
                                now,
                                now,
                                0));

        service.handleCommand(
                new AdminChatCommandEvent(910000001L, 910000001L, "/add_source @chust_taxi", now));
        verify(notificationPort).sendToAdminChat(contains("Tashqi manba qo'shildi: Chust Taksi"));

        when(memberQueryPort.findByUsername("@ali_driver"))
                .thenReturn(
                        Optional.of(
                                new MemberSnapshot(
                                        UUID.randomUUID(),
                                        777L,
                                        "ali_driver",
                                        "Ali",
                                        null,
                                        null,
                                        true,
                                        now,
                                        "MEMBER",
                                        true,
                                        false)));
        when(whitelistUseCase.addToWhitelist(eq(777L), eq(910000001L), any(), any()))
                .thenReturn(true);
        service.handleCommand(
                new AdminChatCommandEvent(
                        910000001L, 910000001L, "/whitelist_add @ali_driver Haydovchi", now));
        verify(notificationPort).sendToAdminChat(contains("Oq ro'yxatga qo'shildi: ID 777"));

        when(workerControlPort.submitCode("54321"))
                .thenReturn(new AuthRelayResult(true, "OTP kod TDLib ga yuborildi"));
        service.handleCommand(
                new AdminChatCommandEvent(
                        910000001L, 910000001L, "admin_user", 88L, "/tdlib_code 54321", now));
        verify(notificationPort).deleteMessage(910000001L, 88L);
        verify(notificationPort).sendToAdminChat(contains("OTP kod TDLib ga yuborildi"));

        when(authService.issueOneTimeCode(910000001L, "ADMIN"))
                .thenReturn(new IssuedCode("ABCDE-23456", "ADMIN", now.plusSeconds(300)));
        service.handleCommand(new AdminChatCommandEvent(910000001L, 910000001L, "/web_login", now));
        verify(notificationPort).sendToAdminChat(contains("ABCDE-23456"));
    }

    @Test
    void botPromotionAndSignedAdminCallbackLinkMonitoredGroup() {
        service.handleBotMembershipUpdate(
                new BotMembershipUpdatedEvent(
                        -100777888L,
                        "Chust Pop Taksi",
                        "supergroup",
                        "administrator",
                        910000001L,
                        now));

        ArgumentCaptor<
                        List<
                                List<
                                        uz.chustpop.antiuserbot.alerting.application.port.in
                                                .AdminNotificationPort.NoticeButton>>>
                buttons = ArgumentCaptor.forClass(List.class);
        verify(notificationPort)
                .sendToChat(eq(910000001L), contains("-100777888"), buttons.capture());
        String signedLink = buttons.getValue().get(0).get(0).callbackData();
        assertThat(signedLink.getBytes(java.nio.charset.StandardCharsets.UTF_8).length)
                .isLessThanOrEqualTo(64);
        when(linkMonitoredGroupUseCase.linkGroup(eq(-100777888L), any()))
                .thenReturn(new LinkedGroup(-100777888L, "Telegram Group", "RUNTIME_LINK"));

        service.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        900L, "cb-1", 910000001L, "admin_user", 910000001L, 12L, signedLink, now));

        verify(linkMonitoredGroupUseCase).linkGroup(eq(-100777888L), any());
        verify(notificationPort).answerCallback(eq("cb-1"), contains("-100777888"), eq(false));
        verify(notificationPort).sendToAdminChat(contains("-100777888"));
        verify(linkMonitoredGroupUseCase, never()).unlinkGroup();
        verify(notificationPort, never()).deleteMessage(anyLong(), anyLong());

        // Telegram redelivers the same callback update: it must not link twice.
        service.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        900L, "cb-1", 910000001L, "admin_user", 910000001L, 12L, signedLink, now));
        verify(linkMonitoredGroupUseCase, times(1)).linkGroup(anyLong(), any());
    }

    @Test
    void linkButtonExpiresAfter24Hours() {
        String payload = "-100777888:" + Long.toString(now.getEpochSecond(), 36);
        String signedLink = callbackTokens.signAdminCallback('L', payload);
        AdminBotCommandService later = serviceAt(now.plus(java.time.Duration.ofHours(25)));

        later.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        901L, "cb-2", 910000001L, "admin_user", 910000001L, 12L, signedLink, now));

        verify(linkMonitoredGroupUseCase, never()).linkGroup(anyLong(), any());
        verify(notificationPort).answerCallback(eq("cb-2"), contains("muddati tugagan"), eq(true));
    }

    @Test
    void linkCallbackFromNonAdminOrForgedSignatureIsRefused() {
        String payload = "-100777888:" + Long.toString(now.getEpochSecond(), 36);
        String signedLink = callbackTokens.signAdminCallback('L', payload);

        service.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        902L, "cb-3", 910000001L, "x", 424242L, 12L, signedLink, now));
        String forged = signedLink.substring(0, signedLink.length() - 1) + "A";
        if (forged.equals(signedLink)) {
            forged = signedLink.substring(0, signedLink.length() - 1) + "B";
        }
        service.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        903L, "cb-4", 910000001L, "m", 910000001L, 12L, forged, now));

        verify(linkMonitoredGroupUseCase, never()).linkGroup(anyLong(), any());
        verify(notificationPort).answerCallback(eq("cb-3"), eq("Ruxsat yo'q"), eq(true));
        verify(notificationPort).answerCallback(eq("cb-4"), contains("imzosi"), eq(true));
    }

    @Test
    void promotionByStrangerIsIgnoredAndDemotionInMonitoredGroupWarns() {
        service.handleBotMembershipUpdate(
                new BotMembershipUpdatedEvent(
                        -100111L, "Begona guruh", "supergroup", "administrator", 424242L, now));
        verify(notificationPort, never()).sendToChat(anyLong(), any(), any());

        when(monitoredGroupProvider.isMonitored(-100777888L)).thenReturn(true);
        service.handleBotMembershipUpdate(
                new BotMembershipUpdatedEvent(
                        -100777888L,
                        "Chust Pop Taksi",
                        "supergroup",
                        "member",
                        910000001L,
                        now,
                        "administrator"));
        verify(notificationPort).sendWarningToAdminChat(contains("admin huquqi olib tashlandi"));
    }
}
