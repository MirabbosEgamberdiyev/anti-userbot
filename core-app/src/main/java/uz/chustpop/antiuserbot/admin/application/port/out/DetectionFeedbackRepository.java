package uz.chustpop.antiuserbot.admin.application.port.out;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import uz.chustpop.antiuserbot.admin.domain.DetectionFeedback;
import uz.chustpop.antiuserbot.admin.domain.DetectionFeedbackVerdict;

public interface DetectionFeedbackRepository {

    DetectionFeedback insert(DetectionFeedback feedback);

    List<DetectionFeedback> listForMember(UUID monitoredChatId, UUID memberId, int limit);

    Map<DetectionFeedbackVerdict, Long> countByVerdict(UUID monitoredChatId);
}
