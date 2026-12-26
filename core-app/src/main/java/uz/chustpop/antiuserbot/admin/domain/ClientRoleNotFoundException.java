package uz.chustpop.antiuserbot.admin.domain;

import java.util.UUID;
import uz.chustpop.antiuserbot.shared.domain.DomainException;

public class ClientRoleNotFoundException extends DomainException {

    public ClientRoleNotFoundException(UUID id) {
        super("Client chat role not found: " + id);
    }
}
