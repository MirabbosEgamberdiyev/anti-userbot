package uz.chustpop.antiuserbot.admin.application.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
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
import uz.chustpop.antiuserbot.admin.application.port.in.ManageDetectionSettingsUseCase;
import uz.chustpop.antiuserbot.admin.application.port.in.ManageDetectionSettingsUseCase.VersionedDetectionSettings;
import uz.chustpop.antiuserbot.admin.application.port.out.GroupAccessPort;
import uz.chustpop.antiuserbot.admin.application.port.out.GroupAccessPort.GroupAccess;
import uz.chustpop.antiuserbot.admin.application.port.out.TelegramPublicChatLookupPort;
import uz.chustpop.antiuserbot.admin.application.port.out.TelegramPublicChatLookupPort.PublicChatInfo;
import uz.chustpop.antiuserbot.admin.application.port.out.WorkerControlPort;
import uz.chustpop.antiuserbot.admin.application.port.out.WorkerControlPort.AuthRelayResult;
import uz.chustpop.antiuserbot.admin.application.port.out.WorkerControlPort.WorkerControlStatus;
import uz.chustpop.antiuserbot.admin.application.usecase.AdminAuthService.IssuedCode;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort.NoticeButton;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort.OutboxSnapshot;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.DetectionStats;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.EvidenceView;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.RiskSnapshot;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.SuspiciousMemberDetail;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.SuspiciousMemberPage;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.SuspiciousMemberSummary;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase;
import uz.chustpop.antiuserbot.externalsource.application.port.in.ManageExternalSourcesUseCase.ExternalSourceView;
import uz.chustpop.antiuserbot.externalsource.application.port.in.MonitorWorkerHeartbeatUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.DecisionAction;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.DecisionResult;
import uz.chustpop.antiuserbot.moderation.application.port.in.ManageWhitelistUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.ModerationHistoryQueryPort;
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
import uz.chustpop.antiuserbot.shared.domain.DetectionSettingsProvider.DetectionThresholds;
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
    private ExecuteModerationDecisionUseCase moderationUseCase;
    private ModerationHistoryQueryPort moderationHistoryQueryPort;
    private ManageDetectionSettingsUseCase detectionSettingsUseCase;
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
        moderationUseCase = mock(ExecuteModerationDecisionUseCase.class);
        moderationHistoryQueryPort = mock(ModerationHistoryQueryPort.class);
        detectionSettingsUseCase = mock(ManageDetectionSettingsUseCase.class);
        when(groupAccess.find(any()))
                .thenReturn(
                        Optional.of(
                                new GroupAccess(
                                        -100777888L, "Chust Pop Taksi", "supergroup", true, true)));
        when(groupAccess.botUsername()).thenReturn(Optional.of("PosbonOnlineBot"));
        when(detectionSettingsUseCase.getSettings())
                .thenReturn(
                        new VersionedDetectionSettings(
                                new DetectionThresholds(0.85, 24, 30, 3, 5, 5, 72), 1L));
        when(moderationHistoryQueryPort.findDecisionsForMember(any())).thenReturn(List.of());

        when(settingsProvider.configuredAdminTelegramIds())
                .thenReturn(List.of(910000001L, 910000002L));
        when(settingsProvider.configuredOwnerTelegramIds()).thenReturn(List.of(910000001L));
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
                                List.of(910000001L, 910000002L),
                                List.of(910000001L),
                                1000L,
                                "http://localhost:18080/admin",
                                true,
                                null,
                                true,
                                ""),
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
        Clock fixedClock = Clock.fixed(at, ZoneOffset.UTC);
        MonitoredGroupControlService groupControl =
                new MonitoredGroupControlService(
                        notificationPort,
                        linkMonitoredGroupUseCase,
                        monitoredGroupProvider,
                        null,
                        externalSourcesUseCase,
                        groupAccess,
                        publicChatLookupPort,
                        callbackTokens,
                        auditUseCase,
                        props,
                        fixedClock);
        AdminBotOperationsCommandService operationsService =
                new AdminBotOperationsCommandService(
                        notificationPort,
                        externalSourcesUseCase,
                        workerHeartbeatUseCase,
                        whitelistUseCase,
                        memberQueryPort,
                        monitoredGroupProvider,
                        publicChatLookupPort,
                        workerControlPort);
        AdminBotMenuService menuService =
                new AdminBotMenuService(
                        notificationPort,
                        externalSourcesUseCase,
                        workerHeartbeatUseCase,
                        detectionQueryPort,
                        whitelistUseCase,
                        memberQueryPort,
                        groupControl,
                        monitoredGroupProvider,
                        null,
                        null,
                        settingsProvider,
                        publicChatLookupPort,
                        workerControlPort,
                        authService,
                        moderationUseCase,
                        moderationHistoryQueryPort,
                        detectionSettingsUseCase,
                        groupAccess,
                        callbackTokens,
                        auditUseCase,
                        props,
                        fixedClock);
        return new AdminBotCommandService(
                notificationPort,
                externalSourcesUseCase,
                detectionQueryPort,
                groupControl,
                menuService,
                operationsService,
                null,
                null,
                null,
                monitoredGroupProvider,
                settingsProvider,
                authService,
                callbackTokens,
                props,
                dedup,
                auditUseCase,
                fixedClock);
    }

    @Test
    @SuppressWarnings("unchecked")
    void authorizedAdminStartShowsInteractiveHubAndTdlibState() {
        service.handleCommand(
                new AdminChatCommandEvent(
                        910000001L, 910000001L, "admin_user", 1L, "/start@PosbonOnlineBot", now));

        ArgumentCaptor<String> textCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<List<NoticeButton>>> buttonsCaptor =
                ArgumentCaptor.forClass(List.class);
        verify(notificationPort).sendToAdminChat(textCaptor.capture(), buttonsCaptor.capture());
        assertThat(textCaptor.getValue())
                .contains("PosbonOnlineBot — Boshqaruv Markazi")
                .doesNotContain("Anti-Userbot")
                .contains("910000001")
                .contains("ULANMAGAN")
                .contains("WAIT_CODE");
        List<NoticeButton> allButtons =
                buttonsCaptor.getValue().stream().flatMap(List::stream).toList();
        assertThat(allButtons).hasSizeGreaterThanOrEqualTo(10);
        assertThat(allButtons)
                .allSatisfy(
                        b -> {
                            assertThat(b.callbackData()).isNotBlank();
                            assertThat(
                                            b.callbackData()
                                                    .getBytes(
                                                            java.nio.charset.StandardCharsets.UTF_8)
                                                    .length)
                                    .isLessThanOrEqualTo(64);
                        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void unauthorizedActorOrChatGetsNoDataButPublicWelcomeAndRateLimitedNotice() {
        // Stranger in a private chat with /start: gets welcoming onboarding buttons, zero admin
        // data.
        service.handleCommand(new AdminChatCommandEvent(999999L, 999999L, "/start", now));
        service.handleCommand(new AdminChatCommandEvent(999999L, 999999L, "/stats", now));
        // Configured admin, but outside the admin chat: told where commands work.
        service.handleCommand(new AdminChatCommandEvent(-1009999L, 910000001L, "/status", now));

        verify(notificationPort, never()).sendToAdminChat(any());
        verify(notificationPort, never()).sendToAdminChat(any(), any());
        ArgumentCaptor<List<List<NoticeButton>>> pubButtons = ArgumentCaptor.forClass(List.class);
        verify(notificationPort, times(1))
                .sendToChat(eq(999999L), contains("3 oddiy qadam"), pubButtons.capture());
        assertThat(pubButtons.getValue().stream().flatMap(List::stream).map(NoticeButton::text))
                .anyMatch(t -> t.contains("Guruhga qo'shish"))
                .anyMatch(t -> t.contains("Kanalga qo'shish"))
                .anyMatch(t -> t.contains("Qanday ishlaydi"));
        verify(notificationPort).sendToChat(eq(-1009999L), contains("faqat admin chatida"));
        verify(detectionQueryPort, never()).getStats(any(), any());
    }

    @Test
    void unauthorizedNoticeIsRepeatedOnlyAfterThirtyMinutes() {
        service.handleCommand(new AdminChatCommandEvent(999999L, 999999L, "/start", now));
        service.handleCommand(new AdminChatCommandEvent(999999L, 999999L, "/start", now));
        verify(notificationPort, times(1)).sendToChat(eq(999999L), any(), any());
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
        verify(notificationPort).sendToAdminChat(contains("-100777888"), anyList());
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

    @Test
    void promotionWithoutBanUsersRightShowsActionableWarningInsteadOfLinkButton() {
        when(groupAccess.find("-100777999"))
                .thenReturn(
                        Optional.of(
                                new GroupAccess(
                                        -100777999L, "Test Guruh", "supergroup", true, false)));

        service.handleBotMembershipUpdate(
                new BotMembershipUpdatedEvent(
                        -100777999L, "Test Guruh", "supergroup", "administrator", 910000001L, now));

        verify(notificationPort).sendToAdminChat(contains("Ban users"), anyList());
        verify(notificationPort, never()).sendToChat(eq(910000001L), any(), any());
    }

    @Test
    void interactiveMenuNavigatesSuspectsDetailConfirmsBanAndHandlesForwardPrompt() {
        UUID memberId = UUID.randomUUID();
        when(detectionQueryPort.listSuspiciousMembers(eq("CRITICAL"), eq(null), eq(50)))
                .thenReturn(
                        new SuspiciousMemberPage(
                                List.of(
                                        new SuspiciousMemberSummary(
                                                memberId,
                                                555001L,
                                                "bot_user",
                                                "Botir",
                                                "MEMBER",
                                                "CRITICAL",
                                                95,
                                                "[A3] Avtomatik nusxa",
                                                now)),
                                null));
        when(detectionQueryPort.getMemberDetail(555001L))
                .thenReturn(
                        Optional.of(
                                new SuspiciousMemberDetail(
                                        memberId,
                                        555001L,
                                        "bot_user",
                                        List.of("old_bot"),
                                        "Botir",
                                        null,
                                        "t.me/fast_taxi",
                                        false,
                                        now,
                                        "MEMBER",
                                        new RiskSnapshot("CRITICAL", 95, "Avtomatik", true, now),
                                        List.of(),
                                        List.of(
                                                new EvidenceView(
                                                        UUID.randomUUID(),
                                                        "A3",
                                                        now,
                                                        "https://t.me/src/1",
                                                        "4s nusxa")))));
        when(moderationUseCase.execute(any()))
                .thenReturn(
                        new DecisionResult(
                                true, false, false, "BANNED", "BAN bajarildi", UUID.randomUUID()));

        // 1. Open CRITICAL suspects list via signed menu callback
        String listToken = callbackTokens.signAdminCallback('R', "list:CRITICAL:0");
        service.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        910L, "cb-list", 910000001L, "adm", 910000001L, 50L, listToken, now));
        verify(notificationPort)
                .editChatMessage(eq(910000001L), eq(50L), contains("555001"), any());

        // 2. Open member detail
        String detToken = callbackTokens.signAdminCallback('R', "det:555001");
        service.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        911L, "cb-det", 910000001L, "adm", 910000001L, 50L, detToken, now));
        verify(notificationPort)
                .editChatMessage(eq(910000001L), eq(50L), contains("t.me/fast_taxi"), any());

        // 3. Click BAN -> asks 2-step confirmation (does NOT ban yet)
        String actBan = callbackTokens.signAdminCallback('R', "act:B:555001");
        service.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        912L, "cb-act", 910000001L, "adm", 910000001L, 50L, actBan, now));
        verify(moderationUseCase, never()).execute(any());

        // 4. Confirm BAN -> executes via ExecuteModerationDecisionUseCase
        String okBan = callbackTokens.signAdminCallback('R', "ok:B:555001");
        service.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        913L, "cb-ok", 910000001L, "adm", 910000001L, 50L, okBan, now));
        verify(moderationUseCase)
                .execute(
                        org.mockito.ArgumentMatchers.argThat(
                                cmd ->
                                        cmd.targetTelegramUserId() == 555001L
                                                && cmd.action() == DecisionAction.BAN));

        // 5. Public onboarding "Qanday ishlaydi?" callback works in private chat without leaking
        // admin data
        String howToken = callbackTokens.signAdminCallback('I', "how");
        service.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        914L, "cb-pub", 888888L, "stranger", 888888L, 77L, howToken, now));
        verify(notificationPort)
                .editChatMessage(eq(888888L), eq(77L), contains("qanday ishlaydi"), any());

        // 6. Start interactive "Set Group" prompt and forward a message from a supergroup
        String addGroupToken = callbackTokens.signAdminCallback('G', "add");
        service.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        915L, "cb-gadd", 910000001L, "adm", 910000001L, 50L, addGroupToken, now));
        service.handleCommand(
                new AdminChatCommandEvent(
                        910000001L,
                        910000001L,
                        "adm",
                        51L,
                        "Forwarded ad",
                        now,
                        -100777888L,
                        "Chust Pop Taksi",
                        "chustpop",
                        "supergroup"));
        verify(notificationPort).sendToAdminChat(contains("-100777888"), anyList());
    }

    @Test
    @SuppressWarnings("unchecked")
    void regularAdminCannotMintOwnerLoginCodeViaSlashOrMenuAndAttemptIsAudited() {
        // 910000002L is in ADMIN list but NOT in OWNER list (only 910000001L is OWNER)
        service.handleCommand(
                new AdminChatCommandEvent(
                        910000001L, 910000002L, "regular_admin", 101L, "/web_login owner", now));

        verify(authService, never()).issueOneTimeCode(910000002L, "OWNER");
        verify(notificationPort).sendToAdminChat(contains("TELEGRAM_OWNER_USER_IDS"));

        // Clicking signed OWNER button in menu from non-owner is also rejected and audited
        String ownerMenuToken = callbackTokens.signAdminCallback('P', "owner");
        service.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        920L,
                        "cb-owner-deny",
                        910000002L,
                        "regular_admin",
                        910000001L,
                        60L,
                        ownerMenuToken,
                        now));
        verify(authService, never()).issueOneTimeCode(910000002L, "OWNER");
        verify(notificationPort)
                .answerCallback(eq("cb-owner-deny"), contains("OWNER kodi faqat"), eq(true));

        ArgumentCaptor<AdminAction> audits = ArgumentCaptor.forClass(AdminAction.class);
        verify(auditUseCase, times(2)).record(audits.capture());
        assertThat(audits.getAllValues())
                .extracting(AdminAction::action)
                .containsExactly(
                        "UNAUTHORIZED_OWNER_LOGIN_ATTEMPT", "UNAUTHORIZED_OWNER_LOGIN_ATTEMPT");
        assertThat(audits.getAllValues())
                .allSatisfy(a -> assertThat(a.actorTelegramId()).isEqualTo(910000002L));

        // Panel menu hides OWNER button for regular admin and explains HTTP vs HTTPS URL
        String panelMenuToken = callbackTokens.signAdminCallback('P', "menu");
        service.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        921L,
                        "cb-panel-adm",
                        910000002L,
                        "regular_admin",
                        910000001L,
                        60L,
                        panelMenuToken,
                        now));
        ArgumentCaptor<String> panelText = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<List<NoticeButton>>> panelButtons = ArgumentCaptor.forClass(List.class);
        verify(notificationPort)
                .editChatMessage(
                        eq(910000001L), eq(60L), panelText.capture(), panelButtons.capture());
        assertThat(panelText.getValue())
                .contains("http://localhost:18080/admin")
                .contains("HTTPS domen");
        assertThat(panelButtons.getValue().stream().flatMap(List::stream).map(NoticeButton::text))
                .anyMatch(t -> t.contains("ADMIN kirish kodi"))
                .noneMatch(t -> t.contains("OWNER"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void slashCommandsSendInteractiveInlineButtonCards() {
        when(detectionQueryPort.listSuspiciousMembers(eq(null), eq(null), eq(50)))
                .thenReturn(new SuspiciousMemberPage(List.of(), null));
        when(externalSourcesUseCase.listAll()).thenReturn(List.of());
        when(notificationPort.digestText()).thenReturn(Optional.empty());

        for (String cmd : List.of("/group", "/sources", "/suspects", "/stats", "/digest")) {
            service.handleCommand(new AdminChatCommandEvent(910000001L, 910000001L, cmd, now));
        }

        ArgumentCaptor<String> texts = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<List<NoticeButton>>> keyboards = ArgumentCaptor.forClass(List.class);
        verify(notificationPort, times(5)).sendToAdminChat(texts.capture(), keyboards.capture());

        assertThat(texts.getAllValues().get(0)).contains("qo'shilmagan");
        assertThat(texts.getAllValues().get(1)).contains("Tashqi kuzatiladigan manbalar");
        assertThat(texts.getAllValues().get(2)).contains("Shubhali a'zolar");
        assertThat(texts.getAllValues().get(3)).contains("statistika");
        assertThat(texts.getAllValues().get(4)).contains("o‘rtacha xavfli yangi holatlar");

        for (List<List<NoticeButton>> rows : keyboards.getAllValues()) {
            List<NoticeButton> flat = rows.stream().flatMap(List::stream).toList();
            assertThat(flat).extracting(NoticeButton::text).anyMatch(t -> t.contains("Bosh menyu"));
            assertThat(flat)
                    .allSatisfy(
                            b ->
                                    assertThat(
                                                    b.callbackData()
                                                            .getBytes(
                                                                    java.nio.charset
                                                                            .StandardCharsets.UTF_8)
                                                            .length)
                                            .isLessThanOrEqualTo(64));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void extraSlashCommandsAndTdlibDisabledAndHelpFormattingAreClean() {
        when(workerControlPort.isConfigured()).thenReturn(false);
        when(workerHeartbeatUseCase.latestStatus()).thenReturn(Optional.empty());
        when(whitelistUseCase.countWhitelisted()).thenReturn(0L);
        when(whitelistUseCase.listWhitelisted(eq(5), eq(0))).thenReturn(List.of());
        when(externalSourcesUseCase.listActive()).thenReturn(List.of());

        for (String cmd : List.of("/whitelist", "/tdlib", "/tdlib_status", "/status", "/help")) {
            service.handleCommand(new AdminChatCommandEvent(910000001L, 910000001L, cmd, now));
        }

        ArgumentCaptor<String> texts = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<List<NoticeButton>>> keyboards = ArgumentCaptor.forClass(List.class);
        verify(notificationPort, times(5)).sendToAdminChat(texts.capture(), keyboards.capture());

        assertThat(texts.getAllValues().get(0))
                .contains("Oq ro'yxat (0 ta)")
                .doesNotContain("B/C signallari")
                .doesNotContain("A1/A3");
        assertThat(texts.getAllValues().get(1))
                .contains("hozircha o‘chirilgan")
                .doesNotContain("TDLib")
                .doesNotContain("TDLIB_ENABLED")
                .doesNotContain("AUTH_REQUIRED")
                .doesNotContain("signal hali kelmagan");
        assertThat(keyboards.getAllValues().get(1).stream().flatMap(List::stream))
                .extracting(NoticeButton::text)
                .noneMatch(t -> t.contains("OTP") || t.contains("2FA"));
        assertThat(texts.getAllValues().get(2))
                .contains("hozircha o‘chirilgan")
                .doesNotContain("TDLib");
        assertThat(texts.getAllValues().get(3)).contains("Boshqaruv Markazi").contains("24 soat");
        assertThat(texts.getAllValues().get(4))
                .contains("Web Admin Panel")
                .doesNotContain("/admin");
    }

    @Test
    @SuppressWarnings("unchecked")
    void statsAndPanelAndWhitelistDoNotLeakInternalJargonOrEnglishMixedLabels() {
        when(externalSourcesUseCase.listActive()).thenReturn(List.of());
        service.handleCommand(new AdminChatCommandEvent(910000001L, 910000001L, "/stats", now));
        ArgumentCaptor<String> statsText = ArgumentCaptor.forClass(String.class);
        verify(notificationPort).sendToAdminChat(statsText.capture(), anyList());
        assertThat(statsText.getValue())
                .contains("kutilmoqda")
                .contains("jarayonda")
                .contains("24 soat")
                .doesNotContain("pending")
                .doesNotContain("processing");

        String panelToken = callbackTokens.signAdminCallback('P', "menu");
        service.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        991L,
                        "cb-panel-clean",
                        910000001L,
                        "owner_admin",
                        910000001L,
                        70L,
                        panelToken,
                        now));
        ArgumentCaptor<String> panelText = ArgumentCaptor.forClass(String.class);
        verify(notificationPort)
                .editChatMessage(eq(910000001L), eq(70L), panelText.capture(), anyList());
        assertThat(panelText.getValue()).doesNotContain("ADMIN_PANEL_BASE_URL");
    }

    @Test
    @SuppressWarnings("unchecked")
    void publicOnboardingShowsFaqPricingAndRateLimitsLeadRequests() {
        long visitorId = 777001L;
        service.handleCommand(new AdminChatCommandEvent(visitorId, visitorId, "/start", now));

        ArgumentCaptor<String> welcomeText = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<List<NoticeButton>>> welcomeBtns = ArgumentCaptor.forClass(List.class);
        verify(notificationPort)
                .sendToChat(eq(visitorId), welcomeText.capture(), welcomeBtns.capture());
        assertThat(welcomeText.getValue())
                .contains("3 oddiy qadam")
                .doesNotContain("SimHash")
                .doesNotContain("A1/A3")
                .doesNotContain("TDLib")
                .doesNotContain("PENDING_APPROVAL");
        List<NoticeButton> flatWelcome =
                welcomeBtns.getValue().stream().flatMap(List::stream).toList();
        assertThat(flatWelcome)
                .extracting(NoticeButton::text)
                .anyMatch(t -> t.contains("Savol-javob"))
                .anyMatch(t -> t.contains("Bepul va Premium"))
                .anyMatch(t -> t.contains("Buyurtma"));
        assertThat(flatWelcome)
                .filteredOn(b -> b.callbackData() != null)
                .allSatisfy(
                        b ->
                                assertThat(
                                                b.callbackData()
                                                        .getBytes(
                                                                java.nio.charset.StandardCharsets
                                                                        .UTF_8)
                                                        .length)
                                        .isLessThanOrEqualTo(64));

        // FAQ view (5 Q&As, no technical jargon)
        service.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        950L,
                        "cb-faq",
                        visitorId,
                        "visitor",
                        visitorId,
                        81L,
                        callbackTokens.signAdminCallback('I', "faq"),
                        now));
        ArgumentCaptor<String> faqText = ArgumentCaptor.forClass(String.class);
        verify(notificationPort)
                .editChatMessage(eq(visitorId), eq(81L), faqText.capture(), anyList());
        assertThat(faqText.getValue())
                .contains("1️⃣")
                .contains("5️⃣")
                .doesNotContain("SimHash")
                .doesNotContain("TDLib");

        // Pricing view (Free + Premium + Audit, no hardcoded price)
        service.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        951L,
                        "cb-plans",
                        visitorId,
                        "visitor",
                        visitorId,
                        82L,
                        callbackTokens.signAdminCallback('I', "plans"),
                        now));
        ArgumentCaptor<String> plansText = ArgumentCaptor.forClass(String.class);
        verify(notificationPort)
                .editChatMessage(eq(visitorId), eq(82L), plansText.capture(), anyList());
        assertThat(plansText.getValue())
                .contains("Bepul")
                .contains("Premium")
                .contains("Buyurtma asosida audit")
                .contains("kelishiladi");

        // Lead requests notify owner up to 2 times per hour, 3rd is rate-limited
        service.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        952L,
                        "cb-l1",
                        visitorId,
                        "visitor",
                        visitorId,
                        83L,
                        callbackTokens.signAdminCallback('I', "lead:prem"),
                        now));
        service.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        953L,
                        "cb-l2",
                        visitorId,
                        "visitor",
                        visitorId,
                        83L,
                        callbackTokens.signAdminCallback('I', "lead:aud"),
                        now));
        service.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        954L,
                        "cb-l3",
                        visitorId,
                        "visitor",
                        visitorId,
                        83L,
                        callbackTokens.signAdminCallback('I', "lead:prem"),
                        now));
        verify(notificationPort, times(2)).sendToAdminChat(contains("Yangi mijoz so'rovi"));
        verify(notificationPort).answerCallback(eq("cb-l3"), contains("2 ta"), eq(true));
    }

    @Test
    void clientMenuLabelsArePureUzbekAndHandleUnnamedAndAdminMembers() {
        var dotMember =
                new uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort
                        .ChatMemberSummary(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        555123L,
                        null,
                        ".",
                        "",
                        null,
                        null,
                        "UNKNOWN",
                        0,
                        null,
                        now,
                        null,
                        null,
                        null,
                        null,
                        false);
        assertThat(ClientBotMenuService.formatDisplayName(dotMember))
                .isEqualTo("Nomsiz (ID 555123)");
        assertThat(ClientBotMenuService.statusUz("MEMBER")).isEqualTo("Faol");
        assertThat(ClientBotMenuService.statusUz("LEFT")).isEqualTo("Chiqib ketgan");
        assertThat(ClientBotMenuService.statusUz("RESTRICTED")).isEqualTo("Cheklangan");
        assertThat(ClientBotMenuService.statusUz("KICKED")).isEqualTo("Bloklangan");
        assertThat(ClientBotMenuService.statusUz("ADMINISTRATOR")).contains("Admin");
        assertThat(ClientBotMenuService.statusUz("UNKNOWN")).isEqualTo("Noma'lum");
        assertThat(ClientBotMenuService.riskUz("CRITICAL")).isEqualTo("Juda xavfli");
        assertThat(ClientBotMenuService.riskUz("HIGH")).isEqualTo("Xavfli");
        assertThat(ClientBotMenuService.riskUz("MEDIUM")).isEqualTo("O'rtacha");
        assertThat(ClientBotMenuService.riskUz("LOW")).isEqualTo("Xavfsiz");
        assertThat(
                        ClientBotMenuService.roleUz(
                                uz.chustpop.antiuserbot.admin.domain.ClientRoleType.CLIENT_ADMIN))
                .isEqualTo("Boshqaruvchi");
        assertThat(
                        ClientBotMenuService.roleUz(
                                uz.chustpop.antiuserbot.admin.domain.ClientRoleType.CLIENT_VIEWER))
                .isEqualTo("Kuzatuvchi");
    }

    @Test
    @SuppressWarnings("unchecked")
    void ownerRoleSwitcherWorksAcrossAllRolesAndIsStrictlyDeniedForNonOwners() {
        var monitoredChatPort =
                mock(
                        uz.chustpop.antiuserbot.monitoring.application.port.in.MonitoredChatPort
                                .class);
        var memberDir =
                mock(
                        uz.chustpop.antiuserbot.monitoring.application.port.in
                                .MemberDirectoryQueryPort.class);
        var chatAuth = mock(ChatAccessAuthorizationService.class);
        var activeChat =
                new uz.chustpop.antiuserbot.monitoring.domain.MonitoredChat(
                        UUID.randomUUID(),
                        -1001903454669L,
                        "SUPERGROUP",
                        "TEST GROUP",
                        "test_group",
                        uz.chustpop.antiuserbot.monitoring.domain.MonitoredChatStatus.ACTIVE,
                        910000001L,
                        "owner",
                        "Owner",
                        910000001L,
                        now,
                        null,
                        910000001L,
                        true,
                        true,
                        now,
                        now,
                        0L);
        when(monitoredChatPort.listAll()).thenReturn(List.of(activeChat));
        when(monitoredChatPort.listByStatus(
                        uz.chustpop.antiuserbot.monitoring.domain.MonitoredChatStatus.ACTIVE))
                .thenReturn(List.of(activeChat));
        when(monitoredChatPort.listByStatus(
                        uz.chustpop.antiuserbot.monitoring.domain.MonitoredChatStatus
                                .PENDING_APPROVAL))
                .thenReturn(List.of());
        when(monitoredChatPort.listByStatus(
                        uz.chustpop.antiuserbot.monitoring.domain.MonitoredChatStatus
                                .WAITING_ADMIN))
                .thenReturn(List.of());
        when(monitoredChatPort.findById(activeChat.id())).thenReturn(Optional.of(activeChat));
        var stats =
                new uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort
                        .ChatMemberStats(10, 8, 2, 1, 0, 1, 3, 0);
        when(memberDir.getMemberStats(activeChat.id())).thenReturn(stats);
        when(detectionQueryPort.getStatsForChat(eq(activeChat.id()), any(), any()))
                .thenReturn(new DetectionStats(2, 1, 1, 0, 0, 0.0));
        when(memberDir.listMembers(any()))
                .thenReturn(
                        new uz.chustpop.antiuserbot.monitoring.application.port.in
                                .MemberDirectoryQueryPort.ChatMemberPage(List.of(), null, stats));

        Clock fixedClock = Clock.fixed(now, ZoneOffset.UTC);
        UpdateDeduplicationPort dedup = mock(UpdateDeduplicationPort.class);
        when(dedup.markUpdateIfNew(anyLong(), any(), any()))
                .thenAnswer(inv -> seenUpdates.add(inv.getArgument(0)));
        MonitoredGroupControlService groupControl =
                new MonitoredGroupControlService(
                        notificationPort,
                        linkMonitoredGroupUseCase,
                        monitoredGroupProvider,
                        monitoredChatPort,
                        externalSourcesUseCase,
                        groupAccess,
                        publicChatLookupPort,
                        callbackTokens,
                        auditUseCase,
                        props,
                        fixedClock);
        AdminBotOperationsCommandService ops =
                new AdminBotOperationsCommandService(
                        notificationPort,
                        externalSourcesUseCase,
                        workerHeartbeatUseCase,
                        whitelistUseCase,
                        memberQueryPort,
                        monitoredGroupProvider,
                        publicChatLookupPort,
                        workerControlPort);
        AdminBotMenuService menu =
                new AdminBotMenuService(
                        notificationPort,
                        externalSourcesUseCase,
                        workerHeartbeatUseCase,
                        detectionQueryPort,
                        whitelistUseCase,
                        memberQueryPort,
                        groupControl,
                        monitoredGroupProvider,
                        monitoredChatPort,
                        null,
                        settingsProvider,
                        publicChatLookupPort,
                        workerControlPort,
                        authService,
                        moderationUseCase,
                        moderationHistoryQueryPort,
                        detectionSettingsUseCase,
                        groupAccess,
                        callbackTokens,
                        auditUseCase,
                        props,
                        fixedClock);
        ClientBotMenuService clientMenu =
                new ClientBotMenuService(
                        chatAuth,
                        monitoredChatPort,
                        memberDir,
                        detectionQueryPort,
                        externalSourcesUseCase,
                        moderationUseCase,
                        whitelistUseCase,
                        publicChatLookupPort,
                        authService,
                        notificationPort,
                        callbackTokens,
                        props,
                        Clock.fixed(now, ZoneOffset.UTC));
        AdminBotCommandService cmdService =
                new AdminBotCommandService(
                        notificationPort,
                        externalSourcesUseCase,
                        detectionQueryPort,
                        groupControl,
                        menu,
                        ops,
                        null,
                        clientMenu,
                        null,
                        monitoredGroupProvider,
                        settingsProvider,
                        authService,
                        callbackTokens,
                        props,
                        dedup,
                        auditUseCase,
                        fixedClock);

        // 1. Real OWNER sees the bottom role switch button and OWNER-only buttons.
        cmdService.handleCommand(new AdminChatCommandEvent(910000001L, 910000001L, "/start", now));
        ArgumentCaptor<List<List<NoticeButton>>> ownerBtns = ArgumentCaptor.forClass(List.class);
        verify(notificationPort).sendToAdminChat(any(), ownerBtns.capture());
        List<NoticeButton> lastOwnerRow = ownerBtns.getValue().getLast();
        assertThat(lastOwnerRow)
                .extracting(NoticeButton::text)
                .containsExactly("🌐 Til: O‘zbek", "🎭 Rol: OWNER ▾");

        // 2. Regular ADMIN does NOT see the role switch button and cannot trigger ROLE_SWITCH.
        org.mockito.Mockito.clearInvocations(notificationPort);
        cmdService.handleCommand(new AdminChatCommandEvent(910000001L, 910000002L, "/start", now));
        ArgumentCaptor<List<List<NoticeButton>>> adminBtns = ArgumentCaptor.forClass(List.class);
        verify(notificationPort).sendToAdminChat(any(), adminBtns.capture());
        assertThat(adminBtns.getValue().stream().flatMap(List::stream))
                .extracting(NoticeButton::text)
                .noneMatch(t -> t.contains("Rol:"));

        String switchMenuTok =
                callbackTokens.signAdminCallback(AdminBotMenuService.ROLE_SWITCH, "menu");
        cmdService.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        5001L,
                        "cb-deny-admin",
                        910000002L,
                        "reg_admin",
                        910000001L,
                        10L,
                        switchMenuTok,
                        now));
        verify(notificationPort)
                .answerCallback(eq("cb-deny-admin"), contains("Ruxsat yo'q"), eq(true));

        cmdService.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        5002L,
                        "cb-deny-stranger",
                        777001L,
                        "stranger",
                        777001L,
                        10L,
                        callbackTokens.signAdminCallback(
                                AdminBotMenuService.ROLE_SWITCH, "set:OWNER"),
                        now));
        verify(notificationPort)
                .answerCallback(eq("cb-deny-stranger"), contains("Ruxsat yo'q"), eq(true));

        // 3. OWNER opens role switcher menu; all callbacks <= 64 bytes.
        org.mockito.Mockito.clearInvocations(notificationPort);
        cmdService.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        5003L,
                        "cb-open-sw",
                        910000001L,
                        "owner",
                        910000001L,
                        20L,
                        switchMenuTok,
                        now));
        ArgumentCaptor<List<List<NoticeButton>>> swBtns = ArgumentCaptor.forClass(List.class);
        verify(notificationPort)
                .editChatMessage(
                        eq(910000001L), eq(20L), contains("Rolni almashtirish"), swBtns.capture());
        assertThat(swBtns.getValue().stream().flatMap(List::stream))
                .allSatisfy(
                        b ->
                                assertThat(
                                                b.callbackData()
                                                        .getBytes(
                                                                java.nio.charset.StandardCharsets
                                                                        .UTF_8)
                                                        .length)
                                        .isLessThanOrEqualTo(64));

        // 4. Switch to ADMIN -> OWNER-only controls hidden, switch button stays.
        org.mockito.Mockito.clearInvocations(notificationPort);
        cmdService.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        5004L,
                        "cb-set-adm",
                        910000001L,
                        "owner",
                        910000001L,
                        20L,
                        callbackTokens.signAdminCallback(
                                AdminBotMenuService.ROLE_SWITCH, "set:ADMIN"),
                        now));
        ArgumentCaptor<String> admViewText = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<List<NoticeButton>>> admViewBtns = ArgumentCaptor.forClass(List.class);
        verify(notificationPort)
                .editChatMessage(
                        eq(910000001L), eq(20L), admViewText.capture(), admViewBtns.capture());
        assertThat(admViewText.getValue())
                .contains("Ko'rish rejimi")
                .contains("Yordamchi boshqaruvchi");
        assertThat(admViewBtns.getValue().stream().flatMap(List::stream))
                .extracting(NoticeButton::text)
                .noneMatch(t -> t.contains("So'rovlar"))
                .noneMatch(t -> t.contains("Guruhlar va Mijozlar"));
        assertThat(admViewBtns.getValue().getLast())
                .extracting(NoticeButton::text)
                .containsExactly("🌐 Til: O‘zbek", "🎭 Rol: ADMIN ▾");

        // 5. Switch to CLIENT_ADMIN -> real Client hub with write controls + switch button.
        org.mockito.Mockito.clearInvocations(notificationPort);
        cmdService.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        5005L,
                        "cb-set-ca",
                        910000001L,
                        "owner",
                        910000001L,
                        20L,
                        callbackTokens.signAdminCallback(
                                AdminBotMenuService.ROLE_SWITCH, "set:CLIENT_ADMIN"),
                        now));
        ArgumentCaptor<String> caText = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<List<NoticeButton>>> caBtns = ArgumentCaptor.forClass(List.class);
        verify(notificationPort)
                .editChatMessage(eq(910000001L), eq(20L), caText.capture(), caBtns.capture());
        assertThat(caText.getValue()).contains("Boshqaruvchi").contains("TEST GROUP");
        assertThat(caBtns.getValue().stream().flatMap(List::stream))
                .extracting(NoticeButton::text)
                .anyMatch(t -> t.contains("Tashqi manbalar"));
        assertThat(caBtns.getValue().getLast())
                .extracting(NoticeButton::text)
                .containsExactly("🎭 Rol: Boshqaruvchi ▾");

        // 6. Switch to CLIENT_VIEWER -> read-only Client hub (no Tashqi manbalar / Xabar chati).
        org.mockito.Mockito.clearInvocations(notificationPort);
        cmdService.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        5006L,
                        "cb-set-cv",
                        910000001L,
                        "owner",
                        910000001L,
                        20L,
                        callbackTokens.signAdminCallback(
                                AdminBotMenuService.ROLE_SWITCH, "set:CLIENT_VIEWER"),
                        now));
        ArgumentCaptor<String> cvText = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<List<NoticeButton>>> cvBtns = ArgumentCaptor.forClass(List.class);
        verify(notificationPort)
                .editChatMessage(eq(910000001L), eq(20L), cvText.capture(), cvBtns.capture());
        assertThat(cvText.getValue()).contains("Kuzatuvchi");
        assertThat(cvBtns.getValue().stream().flatMap(List::stream))
                .extracting(NoticeButton::text)
                .noneMatch(t -> t.contains("Tashqi manbalar"))
                .noneMatch(t -> t.contains("Xabar chati"));
        assertThat(cvBtns.getValue().getLast())
                .extracting(NoticeButton::text)
                .containsExactly("🎭 Rol: Kuzatuvchi ▾");

        // 7. Switch to PUBLIC -> onboarding view with switch button preserved on FAQ.
        org.mockito.Mockito.clearInvocations(notificationPort);
        cmdService.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        5007L,
                        "cb-set-pub",
                        910000001L,
                        "owner",
                        910000001L,
                        20L,
                        callbackTokens.signAdminCallback(
                                AdminBotMenuService.ROLE_SWITCH, "set:PUBLIC"),
                        now));
        ArgumentCaptor<String> pubText = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<List<NoticeButton>>> pubBtns = ArgumentCaptor.forClass(List.class);
        verify(notificationPort)
                .editChatMessage(eq(910000001L), eq(20L), pubText.capture(), pubBtns.capture());
        assertThat(pubText.getValue()).contains("3 oddiy qadam");
        assertThat(pubBtns.getValue().getLast())
                .extracting(NoticeButton::text)
                .containsExactly("🎭 Rol: Oddiy ▾");

        org.mockito.Mockito.clearInvocations(notificationPort);
        cmdService.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        5008L,
                        "cb-pub-faq",
                        910000001L,
                        "owner",
                        910000001L,
                        20L,
                        callbackTokens.signAdminCallback(AdminBotMenuService.PUBLIC_INFO, "faq"),
                        now));
        ArgumentCaptor<List<List<NoticeButton>>> faqBtns = ArgumentCaptor.forClass(List.class);
        verify(notificationPort)
                .editChatMessage(eq(910000001L), eq(20L), contains("1️⃣"), faqBtns.capture());
        assertThat(faqBtns.getValue().getLast())
                .extracting(NoticeButton::text)
                .containsExactly("🎭 Rol: Oddiy ▾");

        // 8. Switch back to OWNER -> OWNER buttons restored.
        org.mockito.Mockito.clearInvocations(notificationPort);
        cmdService.handleAdminCallback(
                new TelegramCallbackReceivedEvent(
                        5009L,
                        "cb-set-own",
                        910000001L,
                        "owner",
                        910000001L,
                        20L,
                        callbackTokens.signAdminCallback(
                                AdminBotMenuService.ROLE_SWITCH, "set:OWNER"),
                        now));
        ArgumentCaptor<List<List<NoticeButton>>> restoredBtns = ArgumentCaptor.forClass(List.class);
        verify(notificationPort)
                .editChatMessage(
                        eq(910000001L),
                        eq(20L),
                        contains("Boshqaruv Markazi"),
                        restoredBtns.capture());
        assertThat(restoredBtns.getValue().stream().flatMap(List::stream))
                .extracting(NoticeButton::text)
                .anyMatch(t -> t.contains("So'rovlar"))
                .anyMatch(t -> t.contains("Guruhlar va Mijozlar"));
        assertThat(restoredBtns.getValue().getLast())
                .extracting(NoticeButton::text)
                .containsExactly("🌐 Til: O‘zbek", "🎭 Rol: OWNER ▾");
    }

    @Test
    @SuppressWarnings("unchecked")
    void clientSuspectsPaginationNamesBackContextSearchSourcesAndPublicDemoWork() {
        var monitoredChatPort =
                mock(
                        uz.chustpop.antiuserbot.monitoring.application.port.in.MonitoredChatPort
                                .class);
        var memberDir =
                mock(
                        uz.chustpop.antiuserbot.monitoring.application.port.in
                                .MemberDirectoryQueryPort.class);
        var chatAuth = mock(ChatAccessAuthorizationService.class);
        var activeChat =
                new uz.chustpop.antiuserbot.monitoring.domain.MonitoredChat(
                        UUID.randomUUID(),
                        -1001903454669L,
                        "SUPERGROUP",
                        "TEST GROUP",
                        "test_group",
                        uz.chustpop.antiuserbot.monitoring.domain.MonitoredChatStatus.ACTIVE,
                        910000001L,
                        "owner",
                        "Owner",
                        910000001L,
                        now,
                        null,
                        910000001L,
                        true,
                        true,
                        now,
                        now,
                        0L);
        String cid = activeChat.id().toString().substring(0, 8);
        when(monitoredChatPort.listAll()).thenReturn(List.of(activeChat));
        when(monitoredChatPort.listByStatus(
                        uz.chustpop.antiuserbot.monitoring.domain.MonitoredChatStatus.ACTIVE))
                .thenReturn(List.of(activeChat));
        when(monitoredChatPort.findById(activeChat.id())).thenReturn(Optional.of(activeChat));

        List<SuspiciousMemberSummary> sixSuspects =
                List.of(
                        new SuspiciousMemberSummary(
                                UUID.randomUUID(),
                                101L,
                                null,
                                "Fazliddin",
                                "MEMBER",
                                "LOW",
                                5,
                                "s",
                                now),
                        new SuspiciousMemberSummary(
                                UUID.randomUUID(),
                                102L,
                                null,
                                "Javohir",
                                "MEMBER",
                                "LOW",
                                5,
                                "s",
                                now),
                        new SuspiciousMemberSummary(
                                UUID.randomUUID(),
                                103L,
                                "user3",
                                "U3",
                                "MEMBER",
                                "LOW",
                                5,
                                "s",
                                now),
                        new SuspiciousMemberSummary(
                                UUID.randomUUID(),
                                104L,
                                "user4",
                                "U4",
                                "MEMBER",
                                "LOW",
                                5,
                                "s",
                                now),
                        new SuspiciousMemberSummary(
                                UUID.randomUUID(),
                                105L,
                                "user5",
                                "U5",
                                "MEMBER",
                                "LOW",
                                5,
                                "s",
                                now),
                        new SuspiciousMemberSummary(
                                UUID.randomUUID(),
                                106L,
                                "user6",
                                "U6",
                                "MEMBER",
                                "LOW",
                                5,
                                "s",
                                now));
        when(detectionQueryPort.listSuspiciousMembersForChat(
                        eq(activeChat.id()), eq(null), eq(null), eq(100)))
                .thenReturn(new SuspiciousMemberPage(sixSuspects, null));

        var fazSummary =
                new uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort
                        .ChatMemberSummary(
                        UUID.randomUUID(),
                        activeChat.id(),
                        101L,
                        null,
                        "Fazliddin",
                        "Aliyev",
                        "Salom",
                        true,
                        "MEMBER",
                        3,
                        now.minusSeconds(3600),
                        now,
                        null,
                        "LOW",
                        5,
                        "Profil tekshirildi",
                        true);
        when(memberDir.findMemberInChat(activeChat.id(), 101L)).thenReturn(Optional.of(fazSummary));
        when(detectionQueryPort.getMemberDetailForChat(activeChat.id(), 101L))
                .thenReturn(Optional.empty());
        when(memberDir.listNotes(eq(activeChat.id()), eq(fazSummary.memberId()), eq(3)))
                .thenReturn(List.of());

        var tenantSrc =
                new ExternalSourceView(
                        UUID.randomUUID(),
                        activeChat.id(),
                        -100777888L,
                        "comp_taxi",
                        "Comp Taxi",
                        "CHANNEL",
                        "ACTIVE",
                        null,
                        now,
                        now,
                        1L);
        when(externalSourcesUseCase.listForChat(activeChat.id())).thenReturn(List.of(tenantSrc));

        Clock fixedClock = Clock.fixed(now, ZoneOffset.UTC);
        ClientBotMenuService clientMenu =
                new ClientBotMenuService(
                        chatAuth,
                        monitoredChatPort,
                        memberDir,
                        detectionQueryPort,
                        externalSourcesUseCase,
                        moderationUseCase,
                        whitelistUseCase,
                        publicChatLookupPort,
                        authService,
                        notificationPort,
                        callbackTokens,
                        props,
                        Clock.fixed(now, ZoneOffset.UTC));

        // 1. Suspects page 1 shows real name "Fazliddin" (not Nomsiz) AND "Keyingi" button
        clientMenu.handleClientCallbackPreview(
                new TelegramCallbackReceivedEvent(
                        7001L, "cb-sus1", 910000001L, "owner", 910000001L, 30L, "x", now),
                "sus:" + cid + ":ALL:0",
                uz.chustpop.antiuserbot.admin.domain.ClientRoleType.CLIENT_ADMIN,
                NoticeButton.callback("Rol", "dummy"));
        ArgumentCaptor<String> susText = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<List<NoticeButton>>> susBtns = ArgumentCaptor.forClass(List.class);
        verify(notificationPort)
                .editChatMessage(eq(910000001L), eq(30L), susText.capture(), susBtns.capture());
        assertThat(susText.getValue())
                .contains("Fazliddin")
                .contains("Sahifa 1/2")
                .doesNotContain("Nomsiz");
        assertThat(susBtns.getValue().stream().flatMap(List::stream))
                .extracting(NoticeButton::text)
                .anyMatch(t -> t.contains("Keyingi"));

        // 2. Detail opened from Suspects shows full metadata, whitelist-remove button, and back to
        // Shubhali a'zolar
        org.mockito.Mockito.clearInvocations(notificationPort);
        clientMenu.handleClientCallbackPreview(
                new TelegramCallbackReceivedEvent(
                        7002L, "cb-det-s", 910000001L, "owner", 910000001L, 30L, "x", now),
                "d:" + cid + ":101:s",
                uz.chustpop.antiuserbot.admin.domain.ClientRoleType.CLIENT_ADMIN,
                NoticeButton.callback("Rol", "dummy"));
        ArgumentCaptor<String> detText = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<List<NoticeButton>>> detBtns = ArgumentCaptor.forClass(List.class);
        verify(notificationPort)
                .editChatMessage(eq(910000001L), eq(30L), detText.capture(), detBtns.capture());
        assertThat(detText.getValue())
                .contains("Oxirgi faollik")
                .contains("Profil rasmi: Bor")
                .contains("Bio: Salom");
        assertThat(detBtns.getValue().stream().flatMap(List::stream))
                .extracting(NoticeButton::text)
                .anyMatch(t -> t.contains("Shubhali a'zolar"))
                .anyMatch(t -> t.contains("chiqarish"));

        // 3. Tenant sources view shows pause/delete buttons
        org.mockito.Mockito.clearInvocations(notificationPort);
        clientMenu.handleClientCallbackPreview(
                new TelegramCallbackReceivedEvent(
                        7003L, "cb-src", 910000001L, "owner", 910000001L, 30L, "x", now),
                "src:" + cid,
                uz.chustpop.antiuserbot.admin.domain.ClientRoleType.CLIENT_ADMIN,
                NoticeButton.callback("Rol", "dummy"));
        ArgumentCaptor<List<List<NoticeButton>>> srcBtns = ArgumentCaptor.forClass(List.class);
        verify(notificationPort)
                .editChatMessage(eq(910000001L), eq(30L), contains("Comp Taxi"), srcBtns.capture());
        assertThat(srcBtns.getValue().stream().flatMap(List::stream))
                .extracting(NoticeButton::text)
                .anyMatch(t -> t.contains("Comp Taxi"))
                .anyMatch(t -> t.contains("O'chirish"));

        // 4. Member search prompt works and queries MemberDirectoryQueryPort
        org.mockito.Mockito.clearInvocations(notificationPort);
        when(memberDir.listMembers(any()))
                .thenReturn(
                        new uz.chustpop.antiuserbot.monitoring.application.port.in
                                .MemberDirectoryQueryPort.ChatMemberPage(
                                List.of(fazSummary),
                                null,
                                new uz.chustpop.antiuserbot.monitoring.application.port.in
                                        .MemberDirectoryQueryPort.ChatMemberStats(
                                        82, 39, 13, 2, 9, 34, 0, 1)));
        clientMenu.handleClientCallbackPreview(
                new TelegramCallbackReceivedEvent(
                        7004L, "cb-qmem", 910000001L, "owner", 910000001L, 30L, "x", now),
                "qmem:" + cid,
                uz.chustpop.antiuserbot.admin.domain.ClientRoleType.CLIENT_VIEWER,
                NoticeButton.callback("Rol", "dummy"));
        assertThat(clientMenu.hasPendingPrompt(910000001L)).isTrue();
        clientMenu.handlePendingInputPreview(
                new AdminChatCommandEvent(910000001L, 910000001L, "Fazliddin", now),
                uz.chustpop.antiuserbot.admin.domain.ClientRoleType.CLIENT_VIEWER,
                NoticeButton.callback("Rol", "dummy"));
        verify(notificationPort).sendToChat(eq(910000001L), contains("Fazliddin"), anyList());

        // 5. Public welcome fixes channel URL (no restrict_members) & adds Demo alert
        org.mockito.Mockito.clearInvocations(notificationPort);
        service.handleCommand(new AdminChatCommandEvent(888001L, 888001L, "/start", now));
        ArgumentCaptor<String> pubWelcome = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<List<NoticeButton>>> pubBtns = ArgumentCaptor.forClass(List.class);
        verify(notificationPort).sendToChat(eq(888001L), pubWelcome.capture(), pubBtns.capture());
        assertThat(pubWelcome.getValue()).doesNotContain("userbot");
        List<NoticeButton> flatPub = pubBtns.getValue().stream().flatMap(List::stream).toList();
        assertThat(flatPub)
                .filteredOn(b -> b.text().contains("Kanalga qo'shish"))
                .allSatisfy(b -> assertThat(b.url()).doesNotContain("restrict_members"));
        assertThat(flatPub)
                .extracting(NoticeButton::text)
                .anyMatch(t -> t.contains("Namuna ogohlantirish"));
    }

    @Test
    void configuredAdminOutsideAdminChatDoesNotLeakAdminChatId() {
        // Configured admin (910000002) messages bot from private chat (910000002 != adminChatId
        // 910000001)
        service.handleCommand(new AdminChatCommandEvent(910000002L, 910000002L, "/start", now));

        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(notificationPort).sendToChat(eq(910000002L), msg.capture());
        assertThat(msg.getValue()).contains("admin chatida ishlaydi").doesNotContain("910000001");
    }

    @Test
    void ownerPreviewModeBlocksRealModerationAndSourceMutations() {
        var monitoredChatPort =
                mock(
                        uz.chustpop.antiuserbot.monitoring.application.port.in.MonitoredChatPort
                                .class);
        var memberDir =
                mock(
                        uz.chustpop.antiuserbot.monitoring.application.port.in
                                .MemberDirectoryQueryPort.class);
        var chatAuth = mock(ChatAccessAuthorizationService.class);
        UUID chatUuid = UUID.randomUUID();
        var activeChat =
                new uz.chustpop.antiuserbot.monitoring.domain.MonitoredChat(
                        chatUuid,
                        -1001903454669L,
                        "SUPERGROUP",
                        "TEST GROUP",
                        "test_group",
                        uz.chustpop.antiuserbot.monitoring.domain.MonitoredChatStatus.ACTIVE,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        true,
                        true,
                        now,
                        now,
                        1L);
        when(monitoredChatPort.listByStatus(
                        uz.chustpop.antiuserbot.monitoring.domain.MonitoredChatStatus.ACTIVE))
                .thenReturn(List.of(activeChat));
        when(monitoredChatPort.findById(chatUuid)).thenReturn(Optional.of(activeChat));
        when(memberDir.findMemberInChat(chatUuid, 555001L)).thenReturn(Optional.empty());

        var clientMenu =
                new ClientBotMenuService(
                        chatAuth,
                        monitoredChatPort,
                        memberDir,
                        detectionQueryPort,
                        externalSourcesUseCase,
                        moderationUseCase,
                        whitelistUseCase,
                        publicChatLookupPort,
                        authService,
                        notificationPort,
                        callbackTokens,
                        props,
                        Clock.fixed(now, ZoneOffset.UTC));

        String cid = chatUuid.toString().substring(0, 8);
        NoticeButton roleBtn = NoticeButton.callback("Rol", "dummy");

        // 1. BAN in preview mode must NEVER invoke moderationUseCase
        clientMenu.handleClientCallbackPreview(
                new TelegramCallbackReceivedEvent(
                        8001L, "cb-prev-ban", 910000001L, "owner", 910000001L, 40L, "x", now),
                "ok:" + cid + ":B:555001",
                uz.chustpop.antiuserbot.admin.domain.ClientRoleType.CLIENT_ADMIN,
                roleBtn);
        verify(moderationUseCase, never()).execute(any());
        verify(notificationPort)
                .answerCallback(eq("cb-prev-ban"), contains("Ko‘rish rejimi"), eq(true));

        // 2. Delete external source in preview mode must NEVER invoke externalSourcesUseCase.remove
        clientMenu.handleClientCallbackPreview(
                new TelegramCallbackReceivedEvent(
                        8002L, "cb-prev-del", 910000001L, "owner", 910000001L, 40L, "x", now),
                "sdelo:" + cid + ":11111111",
                uz.chustpop.antiuserbot.admin.domain.ClientRoleType.CLIENT_ADMIN,
                roleBtn);
        verify(externalSourcesUseCase, never()).remove(any(), any());
        verify(notificationPort)
                .answerCallback(eq("cb-prev-del"), contains("Ko‘rish rejimi"), eq(true));
    }
}
