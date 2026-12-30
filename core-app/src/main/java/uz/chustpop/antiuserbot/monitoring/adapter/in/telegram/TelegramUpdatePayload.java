package uz.chustpop.antiuserbot.monitoring.adapter.in.telegram;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record TelegramUpdatePayload(
        @JsonProperty("update_id") Long updateId,
        TelegramMessage message,
        @JsonProperty("edited_message") TelegramMessage editedMessage,
        @JsonProperty("channel_post") TelegramMessage channelPost,
        @JsonProperty("edited_channel_post") TelegramMessage editedChannelPost,
        @JsonProperty("chat_member") ChatMemberUpdated chatMember,
        @JsonProperty("my_chat_member") ChatMemberUpdated myChatMember,
        @JsonProperty("chat_join_request") ChatJoinRequest chatJoinRequest,
        @JsonProperty("message_reaction") MessageReactionUpdated messageReaction,
        @JsonProperty("callback_query") CallbackQuery callbackQuery) {

    public TelegramUpdatePayload(
            Long updateId,
            TelegramMessage message,
            TelegramMessage editedMessage,
            ChatMemberUpdated chatMember,
            ChatMemberUpdated myChatMember,
            ChatJoinRequest chatJoinRequest,
            MessageReactionUpdated messageReaction,
            CallbackQuery callbackQuery) {
        this(
                updateId,
                message,
                editedMessage,
                null,
                null,
                chatMember,
                myChatMember,
                chatJoinRequest,
                messageReaction,
                callbackQuery);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TelegramMessage(
            @JsonProperty("message_id") Long messageId,
            TelegramUser from,
            @JsonProperty("sender_chat") TelegramChat senderChat,
            TelegramChat chat,
            Long date,
            @JsonProperty("edit_date") Long editDate,
            String text,
            String caption,
            @JsonProperty("migrate_to_chat_id") Long migrateToChatId,
            @JsonProperty("forward_from_chat") TelegramChat forwardFromChat,
            @JsonProperty("forward_origin") ForwardOrigin forwardOrigin,
            @JsonProperty("new_chat_members") java.util.List<TelegramUser> newChatMembers) {

        public TelegramMessage(
                Long messageId,
                TelegramUser from,
                TelegramChat senderChat,
                TelegramChat chat,
                Long date,
                Long editDate,
                String text,
                String caption,
                Long migrateToChatId) {
            this(
                    messageId,
                    from,
                    senderChat,
                    chat,
                    date,
                    editDate,
                    text,
                    caption,
                    migrateToChatId,
                    null,
                    null,
                    null);
        }

        public TelegramMessage(
                Long messageId,
                TelegramUser from,
                TelegramChat senderChat,
                TelegramChat chat,
                Long date,
                Long editDate,
                String text,
                String caption,
                Long migrateToChatId,
                TelegramChat forwardFromChat,
                ForwardOrigin forwardOrigin) {
            this(
                    messageId,
                    from,
                    senderChat,
                    chat,
                    date,
                    editDate,
                    text,
                    caption,
                    migrateToChatId,
                    forwardFromChat,
                    forwardOrigin,
                    null);
        }

        public String effectiveText() {
            return text != null ? text : caption;
        }

        /** Chat this message was forwarded from (channel or supergroup), if present. */
        public TelegramChat forwardedChat() {
            if (forwardOrigin != null) {
                if (forwardOrigin.chat() != null) {
                    return forwardOrigin.chat();
                }
                if (forwardOrigin.senderChat() != null) {
                    return forwardOrigin.senderChat();
                }
            }
            return forwardFromChat;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ForwardOrigin(
            String type, TelegramChat chat, @JsonProperty("sender_chat") TelegramChat senderChat) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TelegramUser(
            Long id,
            @JsonProperty("is_bot") Boolean isBot,
            @JsonProperty("first_name") String firstName,
            @JsonProperty("last_name") String lastName,
            String username) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TelegramChat(Long id, String type, String title, String username) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ChatMemberUpdated(
            TelegramChat chat,
            TelegramUser from,
            Long date,
            @JsonProperty("old_chat_member") ChatMemberInfo oldChatMember,
            @JsonProperty("new_chat_member") ChatMemberInfo newChatMember) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ChatMemberInfo(TelegramUser user, String status) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ChatJoinRequest(TelegramChat chat, TelegramUser from, Long date, String bio) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MessageReactionUpdated(
            TelegramChat chat,
            @JsonProperty("message_id") Long messageId,
            TelegramUser user,
            Long date) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CallbackQuery(
            String id, TelegramUser from, TelegramMessage message, String data) {}
}
