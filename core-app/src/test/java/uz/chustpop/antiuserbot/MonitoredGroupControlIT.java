package uz.chustpop.antiuserbot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.DecisionAction;
import uz.chustpop.antiuserbot.moderation.application.port.in.ExecuteModerationDecisionUseCase.ModerationCommand;
import uz.chustpop.antiuserbot.monitoring.application.port.in.LinkMonitoredGroupUseCase;
import uz.chustpop.antiuserbot.shared.domain.CallbackTokenService.CallbackAction;

/** Admins alone decide which group is watched, and nothing of another group mixes into it. */
class MonitoredGroupControlIT extends TelegramFlowTestSupport {

    private static final long ADMIN = 100001L;
    private static final long STRANGER = 999_999L;
    private static final long NEW_GROUP = -1005550002L;
    private static final long LEAKER = 74002L;
    private static final long BOT_ID = 4242L;
    private static final Pattern BUTTON = Pattern.compile("\"callback_data\":\"([^\"]+)\"");

    @Autowired private ExecuteModerationDecisionUseCase moderation;
    @Autowired private LinkMonitoredGroupUseCase linkMonitoredGroupUseCase;

    private long nextUpdate = 7_400_000L;

    @BeforeEach
    void botIsAnAdminOfTheNewGroup() {
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getMe"))
                        .willReturn(
                                jsonResponse("{\"ok\":true,\"result\":{\"id\":" + BOT_ID + "}}")));
        stubGroup(NEW_GROUP, "Yangi guruh");
        stubBot("{\"status\":\"administrator\",\"can_restrict_members\":true}");
        stubOk("/leaveChat", "{\"ok\":true,\"result\":true}");
    }

    @AfterEach
    void backToTheConfiguredGroup() {
        jdbcTemplate.update(
                "DELETE FROM bot_runtime_state WHERE state_key = 'telegram.monitored_group'");
    }

    @Test
    void adminChoosesTheGroupAndIsToldWhichOneItReplaces() {
        command("/set_group " + NEW_GROUP);
        String reply = lastMessage();
        assertThat(reply)
                .contains("Yangi guruh")
                .contains(String.valueOf(NEW_GROUP))
                .contains("faol ishga tushdi");

        groupMessage(NEW_GROUP, 2, 74010L, AD_ONE);
        groupMessage(MONITORED_GROUP_ID, 3, 74011L, AD_TWO);
        assertThat(storedMessages(NEW_GROUP)).isEqualTo(1);
        assertThat(storedMessages(MONITORED_GROUP_ID)).isEqualTo(1);
        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT count(*) FROM admin_audit_log WHERE action ="
                                        + " 'MONITORED_GROUP_LINKED' AND actor_telegram_id ="
                                        + " ?",
                                Integer.class,
                                ADMIN))
                .isEqualTo(1);
        command("/group");
        assertThat(lastMessage()).contains("Yangi guruh").contains(String.valueOf(NEW_GROUP));
    }

    @Test
    void groupWhereTheBotCannotBanIsRefused() {
        stubBot("{\"status\":\"administrator\",\"can_restrict_members\":false}");
        command("/set_group " + NEW_GROUP);
        assertThat(lastMessage())
                .contains("Admin huquqi kutilmoqda")
                .contains("Ban users")
                .contains("Huquqni qayta tekshirish");
        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT status FROM monitored_chats WHERE telegram_chat_id = ?",
                                String.class,
                                NEW_GROUP))
                .isEqualTo("WAITING_ADMIN");

        stubBot("{\"status\":\"member\"}");
        command("/set_group " + NEW_GROUP);
        assertThat(lastMessage()).contains("oddiy a'zo").contains("AVTOMATIK");
    }

    @Test
    void adsOfThePreviousGroupAreNotLeaksOfTheNewOne() {
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(7401L, 7401L, 74021L, "Ali", AD_ONE, nowSec - 60);
        switchGroup();

        ingest(7401L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 50));

        assertThat(count("leak_matches")).isZero();
    }

    @Test
    void banButtonOfThePreviousGroupDoesNotBanInTheNewOne() {
        UUID alertId = createDeliveredAlert(74031L, LEAKER, 7410L);
        switchGroup();
        groupMessage(NEW_GROUP, 5, LEAKER, "Salom");

        postCallback(++nextUpdate, "cb-old", ADMIN, ALERT_MESSAGE_ID, ban(alertId));

        assertThat(resolution(alertId)).isEqualTo("OPEN");
        assertThat(callsTo("/banChatMember")).isZero();
        assertThat(callsTo("/answerCallbackQuery")).isPositive();
    }

    @Test
    void membersOfThePreviousGroupAreNotTakenForMembersOfTheNewOne() {
        joinMember(7420L, LEAKER, "leaker", Instant.now().getEpochSecond() - 60);
        switchGroup();

        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT membership_status FROM members WHERE telegram_user_id = ?",
                                String.class,
                                LEAKER))
                .isEqualTo("UNKNOWN");
    }

    @Test
    void leakInTheNewGroupIsReportedThoughTheMemberWasBannedInThePreviousOne() {
        UUID alertId = createDeliveredAlert(74071L, LEAKER, 7440L);
        postCallback(++nextUpdate, "cb-ban", ADMIN, ALERT_MESSAGE_ID, ban(alertId));
        assertThat(resolution(alertId)).isEqualTo("BANNED");
        switchGroup();

        leakFromTheNewGroup(7441L);

        assertThat(lastMessage()).contains("xavf").contains(String.valueOf(LEAKER));
    }

    @Test
    void leakInTheNewGroupIsReportedThoughTheMemberWasWatchedInThePreviousOne() {
        UUID alertId = createDeliveredAlert(74081L, LEAKER, 7450L);
        jdbcTemplate.update("UPDATE admin_alerts SET risk_level = 'CRITICAL'");
        postCallback(
                ++nextUpdate,
                "cb-watch",
                ADMIN,
                ALERT_MESSAGE_ID,
                callbackTokens.sign(alertId, CallbackAction.WATCH));
        assertThat(resolution(alertId)).isEqualTo("WATCHING");
        switchGroup();

        leakFromTheNewGroup(7451L);

        assertThat(lastMessage()).contains("xavf").contains(String.valueOf(LEAKER));
    }

    @Test
    void banOfThePreviousGroupIsNotLiftedInTheNewOne() {
        UUID alertId = createDeliveredAlert(74091L, LEAKER, 7460L);
        postCallback(++nextUpdate, "cb-ban2", ADMIN, ALERT_MESSAGE_ID, ban(alertId));
        switchGroup();
        stubOk("/unbanChatMember", "{\"ok\":true,\"result\":true}");

        moderation.execute(
                new ModerationCommand(
                        LEAKER, null, DecisionAction.UNBAN, ADMIN, "a", "ADMIN", null, false));

        assertThat(callsTo("/unbanChatMember")).isZero();
    }

    @Test
    void unlinkedGroupIsNotWatchedEvenIfItIsConfigured() {
        command("/unlink_group");
        String question = lastMessage();
        press(firstButton(question));

        groupMessage(MONITORED_GROUP_ID, 6, 74041L, AD_ONE);

        assertThat(storedMessages(MONITORED_GROUP_ID)).isZero();
        command("/group");
        assertThat(lastMessage()).contains("qo'shilmagan");
    }

    @Test
    void takingTheSameGroupBackKeepsItsAlertsUsable() {
        UUID alertId = createDeliveredAlert(74051L, LEAKER, 7430L);
        command("/unlink_group");
        press(firstButton(lastMessage()));
        stubGroup(MONITORED_GROUP_ID, "Eski");
        command("/set_group " + MONITORED_GROUP_ID);
        press(firstButton(lastMessage()));

        postCallback(++nextUpdate, "cb-same", ADMIN, ALERT_MESSAGE_ID, ban(alertId));

        assertThat(resolution(alertId)).isEqualTo("BANNED");
    }

    @Test
    void strangerAddingBotCreatesPendingApprovalUntilOwnerRejectsAndLeaves() {
        long strangerGroup = -1005550001L;
        botAdded(strangerGroup, STRANGER);

        // Stranger-added group enters PENDING_APPROVAL (not immediately left), 0 messages tracked.
        assertThat(callsTo("/leaveChat")).isZero();
        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT status FROM monitored_chats WHERE telegram_chat_id = ?",
                                String.class,
                                strangerGroup))
                .isEqualTo("PENDING_APPROVAL");
        groupMessage(strangerGroup, 71, 74099L, AD_ONE);
        assertThat(storedMessages(strangerGroup)).isZero();

        // Owner sees approval card with Reject button; rejecting leaves the chat immediately.
        drainOutbox();
        String approvalMsg =
                sentMessages().stream()
                        .filter(m -> m.contains("tasdiqlash kutilmoqda"))
                        .findFirst()
                        .orElseThrow();
        assertThat(approvalMsg).contains(String.valueOf(strangerGroup));
        Matcher matcher = BUTTON.matcher(approvalMsg);
        String rejectToken = null;
        while (matcher.find()) {
            rejectToken = matcher.group(1); // last button is Reject & Leave
        }
        assertThat(rejectToken).isNotBlank();
        press(rejectToken);
        assertThat(callsTo("/leaveChat")).isEqualTo(1);
    }

    @Test
    void groupThatBecameASupergroupIsStillWatched() {
        migrate(MONITORED_GROUP_ID, NEW_GROUP);

        groupMessage(NEW_GROUP, 10, 74061L, AD_ONE);

        assertThat(storedMessages(NEW_GROUP)).isEqualTo(1);
        assertThat(lastMessage()).contains(String.valueOf(NEW_GROUP));
    }

    @Test
    void adsPostedBeforeTheMigrationStillCount() {
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(7470L, 7470L, 74101L, "Ali", AD_ONE, nowSec - 60);
        migrate(MONITORED_GROUP_ID, NEW_GROUP);

        ingest(7470L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 50));

        assertThat(count("leak_matches")).isEqualTo(1);
    }

    @Test
    void botStaysWhenItsBasicGroupIsBecomingASupergroup() {
        long basicGroup = -74_001L;
        jdbcTemplate.update(
                "INSERT INTO bot_runtime_state (state_key, state_value, updated_at, version)"
                        + " VALUES ('telegram.monitored_group', ?::jsonb, now(), 0)",
                "{\"chatId\":" + basicGroup + ",\"title\":\"G\"}");

        // Telegram may announce the new chat before the message that links the two.
        botAdded(NEW_GROUP, STRANGER);
        migrate(basicGroup, NEW_GROUP);

        assertThat(callsTo("/leaveChat")).isZero();
        groupMessage(NEW_GROUP, 11, 74111L, AD_ONE);
        assertThat(storedMessages(NEW_GROUP)).isEqualTo(1);
    }

    @Test
    void alertOfThePreviousGroupDeliveredAfterTheSwitchDoesNotBanInTheNewOne() {
        UUID alertId = createDeliveredAlert(74121L, LEAKER, 7480L);
        switchGroup();
        groupMessage(NEW_GROUP, 12, LEAKER, "Salom");
        // As if Telegram had accepted it only now.
        jdbcTemplate.update("UPDATE admin_alerts SET updated_at = now() + interval '1 second'");

        postCallback(++nextUpdate, "cb-late", ADMIN, ALERT_MESSAGE_ID, ban(alertId));

        assertThat(callsTo("/banChatMember")).isZero();
    }

    @Test
    void nothingIsDetectedAfterUnlinkingAMigratedGroup() {
        long nowSec = Instant.now().getEpochSecond();
        sendGroupMessage(7490L, 7490L, 74131L, "Ali", AD_ONE, nowSec - 60);
        migrate(MONITORED_GROUP_ID, NEW_GROUP);
        command("/unlink_group");
        press(firstButton(lastMessage()));

        ingest(7490L, LEAKER, AD_ONE, Instant.ofEpochSecond(nowSec - 50));

        assertThat(count("leak_matches")).isZero();
    }

    @Test
    void pausedSourceThatBecameTheWatchedGroupCannotBeResumed() {
        command("/pause_source " + EXTERNAL_GROUP_ID);
        stubGroup(EXTERNAL_GROUP_ID, "Raqobat");
        command("/set_group " + EXTERNAL_GROUP_ID);
        press(firstButton(lastMessage()));

        command("/resume_source " + EXTERNAL_GROUP_ID);

        assertThat(lastMessage()).contains("asosiy guruh");
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM external_sources", String.class))
                .isEqualTo("PAUSED");
    }

    @Test
    void watchedGroupCannotBeAnExternalSourceToo() {
        command("/add_source " + MONITORED_GROUP_ID + " Oziniki");
        assertThat(lastMessage()).contains("asosiy guruh");
        assertThat(
                        jdbcTemplate.queryForObject(
                                "SELECT count(*) FROM external_sources WHERE telegram_chat_id = ?",
                                Integer.class,
                                MONITORED_GROUP_ID))
                .isZero();

        stubGroup(EXTERNAL_GROUP_ID, "Raqobat");
        command("/set_group " + EXTERNAL_GROUP_ID);
        assertThat(lastMessage()).contains("tashqi manba").contains("Bekor qilish");
    }

    @Test
    void adminStartHubEditsInPlaceAndLinksForwardedGroup() {
        stubOk("/editMessageText", "{\"ok\":true,\"result\":{\"message_id\":7001}}");
        command("/start");
        String hub = lastMessage();
        assertThat(hub)
                .contains("Boshqaruv Markazi")
                .contains("Kuzatilayotgan guruh")
                .contains("Tashqi manbalar");

        // Click first button ("Kuzatilayotgan guruh") -> edits existing hub message in place
        press(firstButton(hub));
        assertThat(callsTo("/editMessageText")).isGreaterThanOrEqualTo(1);
    }

    private void switchGroup() {
        linkMonitoredGroupUseCase.linkGroup(NEW_GROUP, "Yangi guruh");
    }

    private void migrate(long from, long to) {
        postWebhook(
                """
                {"update_id": %d, "message": {"message_id": 9, "date": %d,
                  "chat": {"id": %d, "type": "group", "title": "Guruh"},
                  "migrate_to_chat_id": %d}}
                """
                        .formatted(++nextUpdate, Instant.now().getEpochSecond(), from, to));
    }

    private void leakFromTheNewGroup(long messageId) {
        // Alerts are keyed by the second they start in; here both groups share it.
        jdbcTemplate.update("UPDATE admin_alerts SET alert_window = alert_window - 100");
        stubOk("/sendMessage", "{\"ok\":true,\"result\":{\"message_id\":7002}}");
        groupMessage(NEW_GROUP, messageId, 74099L, AD_THREE);
        ingest(messageId, LEAKER, AD_THREE, Instant.now().plusSeconds(1));
    }

    private void command(String text) {
        postWebhook(
                """
                {"update_id": %d, "message": {"message_id": %d, "date": %d, "text": "%s",
                  "chat": {"id": %d, "type": "supergroup"},
                  "from": {"id": %d, "is_bot": false, "first_name": "Admin"}}}
                """
                        .formatted(
                                ++nextUpdate,
                                nextUpdate,
                                Instant.now().getEpochSecond(),
                                text,
                                ADMIN_CHAT_ID,
                                ADMIN));
    }

    private void press(String token) {
        postCallback(++nextUpdate, "cb-" + nextUpdate, ADMIN, ALERT_MESSAGE_ID, token);
    }

    private void groupMessage(long chatId, long messageId, long userId, String text) {
        postWebhook(
                """
                {"update_id": %d, "message": {"message_id": %d, "date": %d, "text": "%s",
                  "chat": {"id": %d, "type": "supergroup"},
                  "from": {"id": %d, "is_bot": false, "first_name": "A"}}}
                """
                        .formatted(
                                ++nextUpdate,
                                messageId,
                                Instant.now().getEpochSecond(),
                                text,
                                chatId,
                                userId));
    }

    private void botAdded(long chatId, long actor) {
        postWebhook(
                """
                {"update_id": %d, "my_chat_member": {"date": 1,
                  "chat": {"id": %d, "type": "supergroup", "title": "G"},
                  "from": {"id": %d, "is_bot": false, "first_name": "X"},
                  "old_chat_member": {"status": "left", "user": {"id": 1}},
                  "new_chat_member": {"status": "administrator", "user": {"id": 1}}}}
                """
                        .formatted(++nextUpdate, chatId, actor));
    }

    private void stubGroup(long chatId, String title) {
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getChat"))
                        .willReturn(
                                jsonResponse(
                                        "{\"ok\":true,\"result\":{\"type\":\"supergroup\",\"id\":"
                                                + chatId
                                                + ",\"title\":\""
                                                + title
                                                + "\"}}")));
    }

    private void stubBot(String member) {
        TELEGRAM_MOCK.stubFor(
                get(urlPathEqualTo(API + "/getChatMember"))
                        .atPriority(1)
                        .withQueryParam("user_id", equalTo(String.valueOf(BOT_ID)))
                        .willReturn(jsonResponse("{\"ok\":true,\"result\":" + member + "}")));
    }

    private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder jsonResponse(
            String body) {
        return aResponse().withHeader("Content-Type", "application/json").withBody(body);
    }

    private String lastMessage() {
        drainOutbox();
        List<String> sent = sentMessages();
        assertThat(sent).isNotEmpty();
        return sent.getLast();
    }

    private static String firstButton(String message) {
        Matcher matcher = BUTTON.matcher(message);
        assertThat(matcher.find()).as("a button in %s", message).isTrue();
        return matcher.group(1);
    }

    private long callsTo(String method) {
        return TELEGRAM_MOCK.findAll(anyRequestedFor(anyUrl())).stream()
                .filter(r -> r.getUrl().startsWith(API + method))
                .count();
    }

    private Integer storedMessages(long chatId) {
        return jdbcTemplate.queryForObject(
                "SELECT count(*) FROM group_messages WHERE chat_id = ?", Integer.class, chatId);
    }

    private Integer count(String table) {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }
}
