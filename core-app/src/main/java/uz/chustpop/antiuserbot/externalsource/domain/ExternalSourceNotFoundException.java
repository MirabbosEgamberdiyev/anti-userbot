package uz.chustpop.antiuserbot.externalsource.domain;

import java.util.UUID;
import uz.chustpop.antiuserbot.shared.domain.DomainException;

public class ExternalSourceNotFoundException extends DomainException {

    public ExternalSourceNotFoundException(UUID id) {
        super("External source not found: " + id);
    }
}
