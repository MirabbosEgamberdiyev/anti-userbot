package uz.chustpop.antiuserbot.alerting.adapter.in.scheduler;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.alerting.application.usecase.AlertOutboxService;
import uz.chustpop.antiuserbot.alerting.application.usecase.AlertingService;

@Component
public class AlertOutboxScheduler {

    private static final Logger log = LoggerFactory.getLogger(AlertOutboxScheduler.class);

    private final AlertOutboxService outboxService;
    private final AlertingService alertingService;

    public AlertOutboxScheduler(AlertOutboxService outboxService, AlertingService alertingService) {
        this.outboxService = outboxService;
        this.alertingService = alertingService;
    }

    @Scheduled(fixedDelayString = "${anti-userbot.alerting.outbox-poll-ms:1000}")
    public void pollOutbox() {
        try {
            outboxService.processPendingBatch();
        } catch (Exception ex) {
            log.error("Alert outbox poll failed", ex);
        }
    }

    @Scheduled(cron = "${anti-userbot.alerting.digest-cron:0 0 20 * * *}", zone = "Asia/Tashkent")
    public void sendDailyDigest() {
        try {
            alertingService.sendDailyDigest();
        } catch (Exception ex) {
            log.error("Daily digest failed", ex);
        }
    }
}
