package uz.chustpop.antiuserbot.moderation.application.port.in;

import java.util.Map;

/**
 * Appends an administrative action that is not a moderation decision (settings change, source
 * management, web login, bot command) to the append-only {@code admin_audit_log}.
 */
public interface RecordAdminActionUseCase {

    void record(AdminAction action);

    /**
     * @param details non-sensitive facts only: never login codes, tokens, passwords, OTP codes or
     *     phone numbers
     */
    record AdminAction(
            Long actorTelegramId,
            String actorName,
            String actorRole,
            String action,
            Long targetTelegramUserId,
            Map<String, Object> details) {}
}
