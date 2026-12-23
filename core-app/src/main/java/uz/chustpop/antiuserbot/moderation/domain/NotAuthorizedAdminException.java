package uz.chustpop.antiuserbot.moderation.domain;

import uz.chustpop.antiuserbot.shared.domain.DomainException;

public class NotAuthorizedAdminException extends DomainException {

    public NotAuthorizedAdminException(String message) {
        super(message);
    }
}
