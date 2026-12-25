package uz.chustpop.antiuserbot.externalsource.domain.event;

import java.util.List;

/** The worker is connected but cannot open these sources, so nothing in them is watched. */
public record SourcesUnavailableEvent(List<String> sources) {}
