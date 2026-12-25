package uz.chustpop.antiuserbot.alerting.application.usecase;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.alerting.application.port.in.AdminNotificationPort;
import uz.chustpop.antiuserbot.alerting.application.port.out.SourceLeakNoticeRepository;
import uz.chustpop.antiuserbot.alerting.application.port.out.SourceLeakNoticeRepository.NoticeKind;
import uz.chustpop.antiuserbot.alerting.domain.SourceLeakNoticeFormatter;
import uz.chustpop.antiuserbot.alerting.domain.SourceLeakNoticeFormatter.SourceLeakRenderModel;
import uz.chustpop.antiuserbot.externalsource.domain.event.LeakDetectedEvent;
import uz.chustpop.antiuserbot.shared.config.AntiUserbotProperties;

/**
 * Tells admins about leaks nobody in the group can be blamed for: posts made in a channel's own
 * name and posts by accounts outside the group. One notice per source inside the alert window, plus
 * one more when the source starts copying fast (A2).
 */
@Service
public class SourceLeakNoticeService {

    private final SourceLeakNoticeRepository noticeRepository;
    private final AdminNotificationPort adminNotifications;
    private final AntiUserbotProperties properties;
    private final Clock clock;

    public SourceLeakNoticeService(
            SourceLeakNoticeRepository noticeRepository,
            AdminNotificationPort adminNotifications,
            AntiUserbotProperties properties,
            Clock clock) {
        this.noticeRepository = noticeRepository;
        this.adminNotifications = adminNotifications;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional
    public void notifyAdmins(LeakDetectedEvent event) {
        Instant now = clock.instant();
        int quietHours = properties.detection().alertDedupHours();
        Instant quietSince = now.minus(Duration.ofHours(quietHours));

        boolean firstLeak =
                noticeRepository.tryClaim(
                        event.externalSourceId(), NoticeKind.LEAK, quietSince, now);
        boolean startedFastCopying =
                event.a2TriggeredForSource()
                        && noticeRepository.tryClaim(
                                event.externalSourceId(), NoticeKind.FAST_COPY, quietSince, now);
        if (!firstLeak && !startedFastCopying) {
            return;
        }
        adminNotifications.sendWarningToAdminChat(
                SourceLeakNoticeFormatter.format(
                        new SourceLeakRenderModel(
                                event.sourceTitle(),
                                event.sourceUsername(),
                                event.externalAuthorId(),
                                event.externalAuthorUsername(),
                                event.originalAuthorName(),
                                event.originalSentAt(),
                                event.delaySeconds(),
                                startedFastCopying,
                                event.a2CountIn24h(),
                                event.externalMessageLink(),
                                quietHours)));
    }
}
