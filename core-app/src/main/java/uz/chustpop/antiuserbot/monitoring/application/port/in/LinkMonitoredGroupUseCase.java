package uz.chustpop.antiuserbot.monitoring.application.port.in;

import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider.LinkedGroup;

public interface LinkMonitoredGroupUseCase {

    /** Watches this group instead of the present one, whose members are forgotten. */
    LinkedGroup linkGroup(long chatId, String title);

    /** Watches nothing, even if a group is configured. */
    void unlinkGroup();

    /** The watched group got a new chat id; it is still the same group. */
    void migrateGroup(long oldChatId, long newChatId, String title);
}
