package uz.chustpop.antiuserbot.alerting.application.usecase;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort;
import uz.chustpop.antiuserbot.alerting.application.port.out.OutboxTaskRepository;
import uz.chustpop.antiuserbot.alerting.application.port.out.OutboxTaskRepository.OutboxStats;
import uz.chustpop.antiuserbot.alerting.application.port.out.TelegramMessagingClient;
import uz.chustpop.antiuserbot.alerting.application.port.out.TelegramMessagingClient.EditMessageCommand;
import uz.chustpop.antiuserbot.alerting.application.port.out.TelegramMessagingClient.InlineButton;
import uz.chustpop.antiuserbot.alerting.application.port.out.TelegramMessagingClient.TelegramSendResult;
import uz.chustpop.antiuserbot.alerting.domain.AdminPanelLink;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;
import uz.chustpop.antiuserbot.shared.domain.UuidV7;

@Service
public class AdminNotificationService implements AdminNotificationPort {

    private final OutboxTaskRepository outboxRepository;
    private final TelegramMessagingClient messagingClient;
    private final AlertingService alertingService;
    private final AntiUserbotProperties properties;
    private final Clock clock;

    public AdminNotificationService(
            OutboxTaskRepository outboxRepository,
            TelegramMessagingClient messagingClient,
            AlertingService alertingService,
            AntiUserbotProperties properties,
            Clock clock) {
        this.outboxRepository = outboxRepository;
        this.messagingClient = messagingClient;
        this.alertingService = alertingService;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void sendToAdminChat(String text) {
        sendToChat(properties.telegram().adminChatId(), text, List.of());
    }

    @Override
    @Transactional
    public void sendToAdminChat(String text, List<List<NoticeButton>> buttons) {
        sendToChat(properties.telegram().adminChatId(), text, buttons);
    }

    @Override
    @Transactional
    public void sendWarningToAdminChat(String text) {
        outboxRepository.enqueue(
                UuidV7.generate(clock),
                "SEND_NOTICE",
                UuidV7.generate(clock),
                Map.of(
                        "chatId",
                        properties.telegram().adminChatId(),
                        "text",
                        text,
                        "mustDeliver",
                        true),
                clock.instant());
    }

    @Override
    @Transactional
    public void sendToChat(long chatId, String text) {
        sendToChat(chatId, text, List.of());
    }

    @Override
    @Transactional
    public void sendToChat(long chatId, String text, List<List<NoticeButton>> buttons) {
        Instant now = clock.instant();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("chatId", chatId);
        payload.put("text", text);
        if (buttons != null && !buttons.isEmpty()) {
            List<List<Map<String, String>>> rows = new ArrayList<>();
            for (List<NoticeButton> row : buttons) {
                List<Map<String, String>> mapped = new ArrayList<>();
                for (NoticeButton button : row) {
                    Map<String, String> b = new LinkedHashMap<>();
                    b.put("text", button.text());
                    if (button.callbackData() != null) {
                        b.put("callbackData", button.callbackData());
                    }
                    if (button.url() != null) {
                        b.put("url", button.url());
                    }
                    mapped.add(b);
                }
                rows.add(mapped);
            }
            payload.put("buttons", rows);
        }
        outboxRepository.enqueue(
                UuidV7.generate(clock), "SEND_NOTICE", UuidV7.generate(clock), payload, now);
    }

    @Override
    @Transactional
    public void editChatMessage(
            long chatId, long messageId, String text, List<List<NoticeButton>> buttons) {
        if (messageId <= 0L) {
            sendToChat(chatId, text, buttons);
            return;
        }
        List<List<InlineButton>> keyboard = toInlineKeyboard(buttons);
        TelegramSendResult result =
                messagingClient.editMessageText(
                        new EditMessageCommand(chatId, messageId, text, keyboard));
        if (result instanceof TelegramSendResult.Sent
                || result instanceof TelegramSendResult.NotModified) {
            return;
        }
        sendToChat(chatId, text, buttons);
    }

    private static List<List<InlineButton>> toInlineKeyboard(List<List<NoticeButton>> buttons) {
        if (buttons == null || buttons.isEmpty()) {
            return List.of();
        }
        List<List<InlineButton>> rows = new ArrayList<>();
        for (List<NoticeButton> row : buttons) {
            List<InlineButton> mapped = new ArrayList<>();
            for (NoticeButton button : row) {
                if (button.callbackData() != null) {
                    mapped.add(InlineButton.callback(button.text(), button.callbackData()));
                } else if (button.url() != null && AdminPanelLink.isPublicHttps(button.url())) {
                    mapped.add(InlineButton.link(button.text(), button.url()));
                }
            }
            if (!mapped.isEmpty()) {
                rows.add(List.copyOf(mapped));
            }
        }
        return List.copyOf(rows);
    }

    @Override
    public void answerCallback(String callbackQueryId, String text, boolean showAlert) {
        messagingClient.answerCallbackQuery(callbackQueryId, text, showAlert);
    }

    @Override
    public boolean deleteMessage(long chatId, long messageId) {
        return messagingClient.deleteMessage(chatId, messageId);
    }

    @Override
    @Transactional(readOnly = true)
    public OutboxSnapshot outboxSnapshot() {
        OutboxStats stats = outboxRepository.stats(clock.instant());
        return new OutboxSnapshot(
                stats.pending(),
                stats.processing(),
                stats.failed(),
                stats.oldestPendingAgeSeconds());
    }

    @Override
    public Optional<String> digestText() {
        return alertingService.buildDigestText(clock.instant());
    }
}
