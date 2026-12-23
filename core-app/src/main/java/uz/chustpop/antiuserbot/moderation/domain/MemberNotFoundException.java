package uz.chustpop.antiuserbot.moderation.domain;

import uz.chustpop.antiuserbot.shared.domain.DomainException;

public class MemberNotFoundException extends DomainException {

    public MemberNotFoundException(String message) {
        super(message);
    }
}
