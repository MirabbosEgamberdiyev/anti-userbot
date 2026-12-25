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

    void saveLinkedGroup(long chatId, String title, Instant now);

    void clearLinkedGroup();

    record LinkedGroupState(long chatId, String title, Instant updatedAt) {}
}
