package uz.chustpop.antiuserbot.monitoring.application.port.out;

import java.time.Instant;
import java.util.Optional;

public interface BotRuntimeStateRepository {

    Optional<Long> findPollingNextOffset();

    void savePollingNextOffset(long nextOffset, Instant now);

    /** The bot the stored update progress belongs to. */
    Optional<Long> findBotId();

    void saveBotId(long botId, Instant now);

    /** Atomically forgets the polling offset and seen updates and records the new bot. */
    void switchBot(long botId, Instant now);

    Optional<LinkedGroupState> findLinkedGroup();

    void saveLinkedGroup(LinkedGroupState group, Instant now);

    /**
     * @param since when the bot switched to this group from another one; null if it never did
     * @param active false after admins stopped watching it
     * @param formerChatId its chat id before it became a supergroup; 0 if it did not
     */
    record LinkedGroupState(
            long chatId, String title, Instant since, boolean active, long formerChatId) {}
}
