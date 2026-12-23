package uz.chustpop.antiuserbot.moderation.domain;

import uz.chustpop.antiuserbot.shared.domain.DomainException;

public class InvalidCallbackSignatureException extends DomainException {

    public InvalidCallbackSignatureException(String message) {
        super(message);
    }
}
