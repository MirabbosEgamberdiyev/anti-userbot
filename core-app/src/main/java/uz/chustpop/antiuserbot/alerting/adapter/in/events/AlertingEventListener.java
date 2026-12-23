package uz.chustpop.antiuserbot.alerting.adapter.in.events;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.alerting.application.usecase.AlertingService;
import uz.chustpop.antiuserbot.detection.domain.event.RiskEvaluatedEvent;
import uz.chustpop.antiuserbot.externalsource.domain.event.WorkerHealthChangedEvent;

@Component
public class AlertingEventListener {

    private final AlertingService alertingService;

    public AlertingEventListener(AlertingService alertingService) {
        this.alertingService = alertingService;
    }

    @EventListener
    public void onRiskEvaluated(RiskEvaluatedEvent event) {
        alertingService.handleRiskEvaluated(event);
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
            alertingService.sendAdminNotice(msg.toString());
        } else {
            alertingService.sendAdminNotice(
                    "Tashqi kuzatuv tiklandi (monitor-worker=" + event.workerId() + ").");
        }
    }
}
