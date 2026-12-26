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

/** Admins alone decide which group is watched, and nothing of another group mixes into it. */
class MonitoredGroupControlIT extends TelegramFlowTestSupport {

    private static final long ADMIN = 100001L;
    private static final long STRANGER = 999_999L;
    private static final long NEW_GROUP = -1005550002L;
    private static final long LEAKER = 74002L;
    private static final long BOT_ID = 4242L;
    private static final Pattern BUTTON = Pattern.compile("\"callback_data\":\"([^\"]+)\"");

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
        String question = lastMessage();
        assertThat(question)
                .contains("Yangi guruh")
                .contains(String.valueOf(MONITORED_GROUP_ID))
                .contains("to'xtaydi");
        groupMessage(NEW_GROUP, 1, 74010L, AD_ONE);
        assertThat(storedMessages(NEW_GROUP)).isZero();

        press(firstButton(question));

        groupMessage(NEW_GROUP, 2, 74010L, AD_ONE);
        groupMessage(MONITORED_GROUP_ID, 3, 74011L, AD_TWO);
        assertThat(storedMessages(NEW_GROUP)).isEqualTo(1);
        assertThat(storedMessages(MONITORED_GROUP_ID)).isZero();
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
        assertThat(lastMessage()).contains("Ban users").doesNotContain("callback_data");

        stubBot("{\"status\":\"member\"}");
        command("/set_group " + NEW_GROUP);
        assertThat(lastMessage()).contains("Admin qiling").doesNotContain("callback_data");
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
    void unlinkedGroupIsNotWatchedEvenIfItIsConfigured() {
        command("/unlink_group");
        String question = lastMessage();
        press(firstButton(question));

        groupMessage(MONITORED_GROUP_ID, 6, 74041L, AD_ONE);

        assertThat(storedMessages(MONITORED_GROUP_ID)).isZero();
        command("/group");
        assertThat(lastMessage()).contains("kuzatilmayapti");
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
    void botLeavesAGroupAStrangerAddedItTo() {
        botAdded(-1005550001L, STRANGER);
        assertThat(callsTo("/leaveChat")).isEqualTo(1);

        botAdded(NEW_GROUP, ADMIN);
        botAdded(ADMIN_CHAT_ID, STRANGER);
        botAdded(MONITORED_GROUP_ID, STRANGER);
        assertThat(callsTo("/leaveChat")).isEqualTo(1);
    }

    @Test
    void groupThatBecameASupergroupIsStillWatched() {
        postWebhook(
                """
                {"update_id": %d, "message": {"message_id": 9, "date": %d,
                  "chat": {"id": %d, "type": "group", "title": "Guruh"},
                  "migrate_to_chat_id": %d}}
                """
                        .formatted(
                                ++nextUpdate,
                                Instant.now().getEpochSecond(),
                                MONITORED_GROUP_ID,
                                NEW_GROUP));

        groupMessage(NEW_GROUP, 10, 74061L, AD_ONE);

        assertThat(storedMessages(NEW_GROUP)).isEqualTo(1);
        assertThat(lastMessage()).contains(String.valueOf(NEW_GROUP));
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
        assertThat(lastMessage()).contains("tashqi manba").doesNotContain("callback_data");
    }

    private void switchGroup() {
        command("/set_group " + NEW_GROUP);
        press(firstButton(lastMessage()));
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
