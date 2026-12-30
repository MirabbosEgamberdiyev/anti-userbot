package uz.chustpop.antiuserbot.admin.adapter.in.telegram;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import uz.chustpop.antiuserbot.admin.application.usecase.AntiScraperService;
import uz.chustpop.antiuserbot.externalsource.domain.event.LeakDetectedEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.GroupBotAddedEvent;
import uz.chustpop.antiuserbot.monitoring.domain.event.GroupMessageWatchlistEvent;

@Component
public class AntiScraperEventListener {

    private final AntiScraperService antiScraperService;

    public AntiScraperEventListener(AntiScraperService antiScraperService) {
        this.antiScraperService = antiScraperService;
    }

    @EventListener
    public void onLeakDetected(LeakDetectedEvent event) {
        antiScraperService.correlateFromLeakEvent(event);
    }

    @EventListener
    public void onGroupBotAdded(GroupBotAddedEvent event) {
        antiScraperService.handleGroupBotAdded(event);
    }

    @EventListener
    public void onGroupMessageWatchlist(GroupMessageWatchlistEvent event) {
        antiScraperService.handleGroupMessageWatchlist(event);
    }
}
