package uz.chustpop.antiuserbot.shared.domain;

import java.util.UUID;

public interface WhitelistLookup {

    boolean isWhitelisted(UUID memberId);
}
