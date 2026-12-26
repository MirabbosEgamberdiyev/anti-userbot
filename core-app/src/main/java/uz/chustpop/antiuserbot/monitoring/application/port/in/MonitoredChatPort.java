package uz.chustpop.antiuserbot.monitoring.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import uz.chustpop.antiuserbot.monitoring.domain.MonitoredChat;
import uz.chustpop.antiuserbot.monitoring.domain.MonitoredChatStatus;

/** Inbound port for managing multi-tenant monitored chats (groups & channels). */
public interface MonitoredChatPort {

    Optional<MonitoredChat> findById(UUID id);

    Optional<MonitoredChat> findByTelegramChatId(long telegramChatId);

    List<MonitoredChat> listAll();

    List<MonitoredChat> listByStatus(MonitoredChatStatus status);

    List<MonitoredChat> listByIds(List<UUID> ids);

    MonitoredChat ensureActiveChat(long telegramChatId, String chatType, String title);

    MonitoredChat ensureActiveChat(
            long telegramChatId,
            String chatType,
            String title,
            String username,
            Long approvedByTelegramId,
            boolean botIsAdmin,
            boolean botCanBan);

    MonitoredChat registerWaitingAdmin(RegisterWaitingAdminCommand command);

    MonitoredChat registerPendingApproval(RegisterPendingChatCommand command);

    MonitoredChat approve(
            UUID chatId,
            long approvedByTelegramId,
            Long alertChatId,
            Optional<Long> expectedVersion);

    MonitoredChat reject(
            UUID chatId,
            long rejectedByTelegramId,
            Instant rejectedUntil,
            Optional<Long> expectedVersion);

    MonitoredChat changeStatus(
            UUID chatId, MonitoredChatStatus newStatus, Optional<Long> expectedVersion);

    MonitoredChat updateSettings(
            UUID chatId,
            String title,
            Long alertChatId,
            Boolean botIsAdmin,
            Boolean botCanBan,
            Optional<Long> expectedVersion);

    MonitoredChat updateMetadata(
            UUID chatId,
            String title,
            String username,
            Long alertChatId,
            Boolean botIsAdmin,
            Boolean botCanBan,
            Optional<Long> expectedVersion);

    List<MonitoredChat> findStalePendingBefore(Instant cutoff);

    record RegisterWaitingAdminCommand(
            long telegramChatId,
            String chatType,
            String title,
            String username,
            Long requestedByTelegramId,
            String requestedByUsername,
            String requestedByName,
            boolean botIsAdmin,
            boolean botCanBan) {}

    record RegisterPendingChatCommand(
            long telegramChatId,
            String chatType,
            String title,
            String username,
            Long requestedByTelegramId,
            String requestedByUsername,
            String requestedByName,
            boolean botIsAdmin,
            boolean botCanBan) {}
}
