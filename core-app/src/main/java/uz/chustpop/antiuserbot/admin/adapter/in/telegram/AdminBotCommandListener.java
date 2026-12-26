package uz.chustpop.antiuserbot.admin.adapter.in.telegram;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import uz.chustpop.antiuserbot.admin.application.usecase.AdminBotCommandService;
import uz.chustpop.antiuserbot.admin.application.usecase.MonitoredChatOnboardingService;
import uz.chustpop.antiuserbot.admin.application.usecase.MonitoredGroupControlService;
import uz.chustpop.antiuserbot.monitoring.domain.event.AdminChatCommandEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.BotMembershipUpdatedEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.GroupMigratedEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.TelegramCallbackReceivedEvent;

@Component
public class AdminBotCommandListener {

    private final AdminBotCommandService commandService;
    private final MonitoredGroupControlService groupControl;
    private final MonitoredChatOnboardingService onboardingService;

    public AdminBotCommandListener(
            AdminBotCommandService commandService,
            MonitoredGroupControlService groupControl,
            MonitoredChatOnboardingService onboardingService) {
        this.commandService = commandService;
        this.groupControl = groupControl;
        this.onboardingService = onboardingService;
    }

    @EventListener
    public void onAdminCommand(AdminChatCommandEvent event) {
        commandService.handleCommand(event);
    }

    @EventListener
    public void onBotMembershipUpdate(BotMembershipUpdatedEvent event) {
        commandService.handleBotMembershipUpdate(event);
    }

    /** Waits for Telegram, so it runs outside the transaction of the update. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onBotAdded(BotMembershipUpdatedEvent event) {
        onboardingService.handleExternalBotAdded(event);
    }

    @EventListener
    public void onGroupMigrated(GroupMigratedEvent event) {
        groupControl.followMigration(event);
    }

    @EventListener
    public void onAdminCallback(TelegramCallbackReceivedEvent event) {
        commandService.handleAdminCallback(event);
    }
}
