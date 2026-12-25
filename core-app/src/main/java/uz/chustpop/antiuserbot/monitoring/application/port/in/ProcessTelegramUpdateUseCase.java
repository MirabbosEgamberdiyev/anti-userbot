package uz.chustpop.antiuserbot.monitoring.application.port.in;

import java.time.Instant;

public interface ProcessTelegramUpdateUseCase {

    /**
     * Processes one Telegram update exactly once (deduplicated by {@code update_id}).
     *
     * @return {@code true} when the update was new and has been processed, {@code false} for a
     *     redelivered duplicate. Callers must run update side effects (admin commands, membership
     *     prompts) only for {@code true}.
     */
    boolean process(TelegramUpdateCommand command);

    /**
     * @param oldChatMemberStatus previous status for {@code chat_member} updates; a join is an
     *     inactive-to-active transition, so promotions and restrictions are not counted as joins.
     */
    record TelegramUpdateCommand(
            long updateId,
            UpdateKind kind,
            long chatId,
            Long messageId,
            Long senderChatId,
            TelegramActor actor,
            String text,
            Instant eventTime,
            String newChatMemberStatus,
            Boolean actorHasProfilePhoto,
            String actorBio,
            String oldChatMemberStatus) {

        public TelegramUpdateCommand(
                long updateId,
                UpdateKind kind,
                long chatId,
                Long messageId,
                Long senderChatId,
                TelegramActor actor,
                String text,
                Instant eventTime,
                String newChatMemberStatus,
                Boolean actorHasProfilePhoto,
                String actorBio) {
            this(
                    updateId,
                    kind,
                    chatId,
                    messageId,
                    senderChatId,
                    actor,
                    text,
                    eventTime,
                    newChatMemberStatus,
                    actorHasProfilePhoto,
                    actorBio,
                    null);
        }

        public TelegramUpdateCommand withProfilePhoto(Boolean hasProfilePhoto) {
            return new TelegramUpdateCommand(
                    updateId,
                    kind,
                    chatId,
                    messageId,
                    senderChatId,
                    actor,
                    text,
                    eventTime,
                    newChatMemberStatus,
                    hasProfilePhoto,
                    actorBio,
                    oldChatMemberStatus);
        }
    }

    record TelegramActor(
            long telegramUserId,
            String username,
            String firstName,
            String lastName,
            boolean isBot) {}

    enum UpdateKind {
        MESSAGE,
        EDITED_MESSAGE,
        CHAT_MEMBER,
        CHAT_JOIN_REQUEST,
        MESSAGE_REACTION,
        IGNORED
    }
}
