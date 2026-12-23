package uz.chustpop.antiuserbot.monitoring.application.port.in;

import uz.chustpop.antiuserbot.shared.domain.MonitoredGroupProvider.LinkedGroup;

public interface LinkMonitoredGroupUseCase {

    LinkedGroup linkGroup(long chatId, String title);

    void unlinkGroup();
}
