package uz.chustpop.antiuserbot.externalsource.application.port.in;

import java.util.UUID;

public interface MatchLateGroupAdUseCase {

    /**
     * Compares a stored group ad with the external messages that were processed before it. Does
     * nothing when the ad was already compared.
     */
    void matchLateGroupAd(UUID fingerprintId);
}
