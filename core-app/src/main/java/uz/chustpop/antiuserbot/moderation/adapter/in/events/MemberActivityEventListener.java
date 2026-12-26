package uz.chustpop.antiuserbot.moderation.adapter.in.events;

import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.moderation.application.port.in.ReconcileManualUnbanUseCase;
import uz.chustpop.antiuserbot.monitoring.domain.event.MemberActivityRecordedEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.WatchedGroupChangedEvent;

/** Runs before detection, so an alert raised by the same update sees the ban as lifted. */
@Component
public class MemberActivityEventListener {

    private final ReconcileManualUnbanUseCase reconcileManualUnban;

    public MemberActivityEventListener(ReconcileManualUnbanUseCase reconcileManualUnban) {
        this.reconcileManualUnban = reconcileManualUnban;
    }

    @EventListener
    @Order(Ordered.HIGHEST_PRECEDENCE)
    public void onMemberActivity(MemberActivityRecordedEvent event) {
        if (!"KICKED".equals(event.membershipStatus())) {
            reconcileManualUnban.handleMemberSeenOutsideBan(event.memberId(), event.occurredAt());
        }
    }

    @EventListener
    public void onWatchedGroupChanged(WatchedGroupChangedEvent event) {
        reconcileManualUnban.handleWatchedGroupChanged(event.occurredAt());
    }
}
