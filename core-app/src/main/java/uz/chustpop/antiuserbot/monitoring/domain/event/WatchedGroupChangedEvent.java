package uz.chustpop.antiuserbot.monitoring.domain.event;

import java.time.Instant;

/** Another group is watched from now on; alerts and bans of the previous one do not apply to it. */
public record WatchedGroupChangedEvent(Instant occurredAt) {}
