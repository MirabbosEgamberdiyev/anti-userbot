package uz.chustpop.antiuserbot.monitoring.application.usecase;

import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import uz.chustpop.antiuserbot.monitoring.application.port.in.ProcessTelegramUpdateUseCase;
import uz.chustpop.antiuserbot.monitoring.application.port.out.TelegramProfileClient;
import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider;

/**
 * Adds the profile photo, which no Telegram update carries, before an update is processed. Asks
 * only about newcomers without a username, the only members whose photo the C2 signal looks at, and
 * runs outside the processing transaction so a slow Telegram answer holds no database connection.
 */
@Primary
@Service
public class ProfilePhotoLookupService implements ProcessTelegramUpdateUseCase {

    private final ProcessTelegramUpdateService processor;
    private final TelegramProfileClient profileClient;
    private final MonitoredGroupProvider monitoredGroupProvider;

    public ProfilePhotoLookupService(
            ProcessTelegramUpdateService processor,
            TelegramProfileClient profileClient,
            MonitoredGroupProvider monitoredGroupProvider) {
        this.processor = processor;
        this.profileClient = profileClient;
        this.monitoredGroupProvider = monitoredGroupProvider;
    }

    @Override
    public boolean process(TelegramUpdateCommand command) {
        if (!needsPhotoLookup(command)) {
            return processor.process(command);
        }
        Boolean hasPhoto =
                profileClient.hasProfilePhoto(command.actor().telegramUserId()).orElse(null);
        return processor.process(command.withProfilePhoto(hasPhoto));
    }

    private boolean needsPhotoLookup(TelegramUpdateCommand command) {
        TelegramActor actor = command.actor();
        return ProcessTelegramUpdateService.isJoin(command)
                && command.actorHasProfilePhoto() == null
                && actor != null
                && !actor.isBot()
                && (actor.username() == null || actor.username().isBlank())
                && monitoredGroupProvider.isMonitored(command.chatId());
    }
}
