package uz.chustpop.antiuserbot.shared.domain;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface WhitelistLookup {

    boolean isWhitelisted(UUID memberId);

    /**
     * When an admin last cleared the member ("Xato" or a whitelist entry). Evidence recorded up to
     * that moment has been judged and must not count against the member again.
     */
    Optional<Instant> findClearedAt(UUID memberId);
}
