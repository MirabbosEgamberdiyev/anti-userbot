package uz.chustpop.antiuserbot.admin.adapter.in.telegram;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.admin.application.usecase.AdminBotCommandService;
import uz.chustpop.antiuserbot.monitoring.domain.event.AdminChatCommandEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.BotMembershipUpdatedEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.TelegramCallbackReceivedEvent;

@Component
public class AdminBotCommandListener {

    private final AdminBotCommandService commandService;

    public AdminBotCommandListener(AdminBotCommandService commandService) {
        this.commandService = commandService;
    }

    @EventListener
    public void onAdminCommand(AdminChatCommandEvent event) {
        commandService.handleCommand(event);
    }

    @EventListener
    public void onBotMembershipUpdate(BotMembershipUpdatedEvent event) {
        commandService.handleBotMembershipUpdate(event);
    }

    @EventListener
    public void onAdminCallback(TelegramCallbackReceivedEvent event) {
        commandService.handleAdminCallback(event);
    }
}
