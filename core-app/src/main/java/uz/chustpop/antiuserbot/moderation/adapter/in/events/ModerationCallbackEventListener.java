package uz.chustpop.antiuserbot.moderation.adapter.in.events;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.moderation.application.port.in.HandleModerationCallbackUseCase;
import uz.chustpop.antiuserbot.moderation.application.port.in.HandleModerationCallbackUseCase.ModerationCallbackCommand;
import uz.chustpop.antiuserbot.monitoring.domain.event.TelegramCallbackReceivedEvent;

@Component
public class ModerationCallbackEventListener {

    private final HandleModerationCallbackUseCase callbackUseCase;

    public ModerationCallbackEventListener(HandleModerationCallbackUseCase callbackUseCase) {
        this.callbackUseCase = callbackUseCase;
    }

    @EventListener
    public void onCallbackReceived(TelegramCallbackReceivedEvent event) {
        callbackUseCase.handleCallback(
                new ModerationCallbackCommand(
                        event.updateId(),
                        event.callbackQueryId(),
                        event.fromTelegramUserId(),
                        event.fromUsername(),
                        event.chatId(),
                        event.messageId(),
                        event.callbackData(),
                        event.receivedAt()));
    }
}
