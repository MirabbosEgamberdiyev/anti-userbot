package uz.chustpop.antiuserbot.monitoring.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import uz.chustpop.antiuserbot.monitoring.domain.MemberNote;

public interface MemberNoteRepository {

    MemberNote insert(
            UUID id,
            UUID monitoredChatId,
            UUID memberId,
            Long authorTelegramId,
            String authorDisplayName,
            String noteText,
            Instant now);

    List<MemberNote> findByChatAndMember(UUID monitoredChatId, UUID memberId, int limit);
}
