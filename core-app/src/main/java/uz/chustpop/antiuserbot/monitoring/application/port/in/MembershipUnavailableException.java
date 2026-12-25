package uz.chustpop.antiuserbot.monitoring.application.port.in;

/** Telegram could not say whether a user is in the group; asking again later may succeed. */
public class MembershipUnavailableException extends RuntimeException {

    public MembershipUnavailableException(String message) {
        super(message);
    }
}
