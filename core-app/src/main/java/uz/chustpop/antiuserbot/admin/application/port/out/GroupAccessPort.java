package uz.chustpop.antiuserbot.admin.application.port.out;

import java.util.Optional;

/** What the bot can see and do in a Telegram group. */
public interface GroupAccessPort {

    /**
     * @param chat chat id or {@code @username}
     * @return empty when the group does not exist or the bot is not in it
     * @throws GroupAccessUnavailableException when Telegram did not answer
     */
    Optional<GroupAccess> find(String chat);

    void leave(long chatId);

    /** Bot's public Telegram username (without {@code @}), when available. */
    default Optional<String> botUsername() {
        return Optional.empty();
    }

    record GroupAccess(
            long chatId, String title, String type, boolean admin, boolean canBanMembers) {

        public boolean isGroup() {
            return "group".equals(type) || "supergroup".equals(type);
        }
    }

    class GroupAccessUnavailableException extends RuntimeException {
        public GroupAccessUnavailableException(String message) {
            super(message);
        }
    }
}
