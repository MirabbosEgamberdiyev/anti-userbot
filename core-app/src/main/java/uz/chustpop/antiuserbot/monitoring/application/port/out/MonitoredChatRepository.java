package uz.chustpop.antiuserbot.monitoring.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import uz.chustpop.antiuserbot.monitoring.domain.MonitoredChat;
import uz.chustpop.antiuserbot.monitoring.domain.MonitoredChatStatus;

public interface MonitoredChatRepository {

    Optional<MonitoredChat> findById(UUID id);

    Optional<MonitoredChat> findByTelegramChatId(long telegramChatId);

    List<MonitoredChat> findAll();

    List<MonitoredChat> findByStatus(MonitoredChatStatus status);

    List<MonitoredChat> findByIds(List<UUID> ids);

    List<MonitoredChat> findStalePendingBefore(Instant cutoff);

    MonitoredChat upsert(UpsertMonitoredChatCommand command);

    MonitoredChat updateStatus(
            UUID id,
            MonitoredChatStatus newStatus,
            Long approvedByTelegramId,
            Instant approvedAt,
            Instant rejectedUntil,
            Long alertChatId,
            Optional<Long> expectedVersion,
            Instant now);

    MonitoredChat updateMetadata(
            UUID id,
            String title,
            String username,
            Long alertChatId,
            Boolean botIsAdmin,
            Boolean botCanBan,
            Optional<Long> expectedVersion,
            Instant now);

    record UpsertMonitoredChatCommand(
            UUID id,
            long telegramChatId,
            String chatType,
            String title,
            String username,
            MonitoredChatStatus status,
            Long requestedByTelegramId,
            String requestedByUsername,
            String requestedByName,
            Long approvedByTelegramId,
            Instant approvedAt,
            Instant rejectedUntil,
            Long alertChatId,
            boolean botIsAdmin,
            boolean botCanBan,
            Instant now) {}
}
