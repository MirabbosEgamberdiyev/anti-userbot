package uz.chustpop.antiuserbot.alerting.adapter.in.events;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.alerting.application.usecase.AlertingService;
import uz.chustpop.antiuserbot.alerting.application.usecase.SourceLeakNoticeService;
import uz.chustpop.antiuserbot.detection.domain.event.RiskEvaluatedEvent;
import uz.chustpop.antiuserbot.externalsource.domain.event.LeakDetectedEvent;
import uz.chustpop.antiuserbot.externalsource.domain.event.SourcesUnavailableEvent;
import uz.chustpop.antiuserbot.externalsource.domain.event.WorkerHealthChangedEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.WatchedGroupChangedEvent;

@Component
public class AlertingEventListener {

    private final AlertingService alertingService;
    private final SourceLeakNoticeService sourceLeakNoticeService;

    public AlertingEventListener(
            AlertingService alertingService, SourceLeakNoticeService sourceLeakNoticeService) {
        this.alertingService = alertingService;
        this.sourceLeakNoticeService = sourceLeakNoticeService;
    }

    @EventListener
    public void onRiskEvaluated(RiskEvaluatedEvent event) {
        alertingService.handleRiskEvaluated(event);
    }

    /**
     * Leaks by group members become member alerts through detection; the rest are reported here.
     */
    @EventListener
    public void onLeakDetected(LeakDetectedEvent event) {
        if (event.externalAuthorMemberId() == null || !event.externalAuthorInGroup()) {
            sourceLeakNoticeService.notifyAdmins(event);
        }
    }

    @EventListener
    public void onWatchedGroupChanged(WatchedGroupChangedEvent event) {
        alertingService.handleWatchedGroupChanged(event.occurredAt());
    }

    @EventListener
    public void onSourcesUnavailable(SourcesUnavailableEvent event) {
        alertingService.sendAdminWarning(
                "DIQQAT: worker quyidagi tashqi manbalarni ocha olmayapti, ular kuzatilmayapti:\n- "
                        + String.join("\n- ", event.sources())
                        + "\n\nYopiq manbaga worker akkauntini qo'lda a'zo qiling. Username"
                        + " o'zgargan bo'lsa manbani /add_source bilan qayta qo'shing.");
    }

    @EventListener
    public void onWorkerHealthChanged(WorkerHealthChangedEvent event) {
        if (!event.healthy()) {
            StringBuilder msg =
                    new StringBuilder("DIQQAT: Tashqi kuzatuv to'xtadi (monitor-worker=")
                            .append(event.workerId())
                            .append(", holat=")
                            .append(event.status());
            if (event.authState() != null && !event.authState().isBlank()) {
                msg.append(", auth=").append(event.authState());
            }
            if (event.detail() != null && !event.detail().isBlank()) {
                msg.append(", sabab=").append(event.detail());
            }
            msg.append("). Guruh ichidagi monitoring davom etmoqda.");
            if ("AUTH_REQUIRED".equalsIgnoreCase(event.status())) {
                msg.append(
                        "\n\nTDLib tasdiqlash kodini kiritish: /tdlib_code <kod> yoki /tdlib_password <parol>");
            }
            alertingService.sendAdminWarning(msg.toString());
        } else {
            alertingService.sendAdminWarning(
                    "Tashqi kuzatuv tiklandi (monitor-worker=" + event.workerId() + ").");
        }
    }
}
