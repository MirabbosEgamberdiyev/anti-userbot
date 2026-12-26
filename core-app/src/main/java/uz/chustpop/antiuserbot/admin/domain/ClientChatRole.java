package uz.chustpop.antiuserbot.admin.domain;

import java.time.Instant;
import java.util.UUID;

/** Tenant-scoped role assignment binding a Telegram user to a monitored chat. */
public record ClientChatRole(
        UUID id,
        UUID monitoredChatId,
        Long telegramUserId,
        String telegramUsername,
        String displayName,
        ClientRoleType role,
        ClientRoleStatus status,
        long grantedByTelegramId,
        Instant expiresAt,
        Instant createdAt,
        Instant updatedAt,
        long version) {

    public boolean isPendingClaim() {
        return telegramUserId == null;
    }

    public boolean isEffectiveAt(Instant now) {
        return status == ClientRoleStatus.ACTIVE
                && telegramUserId != null
                && (expiresAt == null || expiresAt.isAfter(now));
    }
}
