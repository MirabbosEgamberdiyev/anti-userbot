package uz.chustpop.antiuserbot.externalsource.application.usecase;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import uz.chustpop.antiuserbot.classification.application.port.in.AdFingerprintQueryPort;
import uz.chustpop.antiuserbot.externalsource.application.port.in.MatchLateGroupAdUseCase;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MembershipUnavailableException;
import uz.chustpop.antiuserbot.shared.domain.LogSanitizer;

/** Finds the copies that reached the bot earlier than the group ads they were copied from. */
@Service
public class LateGroupAdService {

    private static final Logger log = LoggerFactory.getLogger(LateGroupAdService.class);

    /** Longer than an ingest transaction, so that a message stored concurrently is visible. */
    private static final Duration SETTLE_TIME = Duration.ofSeconds(30);

    private static final int BATCH_SIZE = 200;

    private final AdFingerprintQueryPort fingerprintQueryPort;
    private final MatchLateGroupAdUseCase matchLateGroupAd;
    private final Clock clock;

    public LateGroupAdService(
            AdFingerprintQueryPort fingerprintQueryPort,
            MatchLateGroupAdUseCase matchLateGroupAd,
            Clock clock) {
        this.fingerprintQueryPort = fingerprintQueryPort;
        this.matchLateGroupAd = matchLateGroupAd;
        this.clock = clock;
    }

    public void matchPendingAds() {
        for (UUID fingerprintId :
                fingerprintQueryPort.findAwaitingExternalCheck(
                        clock.instant().minus(SETTLE_TIME), BATCH_SIZE)) {
            try {
                matchLateGroupAd.matchLateGroupAd(fingerprintId);
            } catch (MembershipUnavailableException ex) {
                log.warn("Late group ads wait: Telegram did not confirm a membership");
                return;
            } catch (RuntimeException ex) {
                log.error(
                        "Late group ad check failed fingerprintId={}: {}",
                        fingerprintId,
                        LogSanitizer.describe(ex));
            }
        }
    }
}
