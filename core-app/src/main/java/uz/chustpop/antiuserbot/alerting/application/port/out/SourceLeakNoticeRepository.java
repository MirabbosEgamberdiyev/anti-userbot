package uz.chustpop.antiuserbot.alerting.application.port.out;

import java.time.Instant;
import java.util.UUID;

/** Remembers when admins were last told about a leaking source, so notices do not repeat. */
public interface SourceLeakNoticeRepository {

    /**
     * Claims the right to send one notice. Atomic, so concurrent leaks of one source cannot both
     * win.
     *
     * @return {@code false} when the same notice was already sent after {@code quietSince}
     */
    boolean tryClaim(UUID externalSourceId, NoticeKind kind, Instant quietSince, Instant now);

    enum NoticeKind {
        /** Any copied ad. */
        LEAK,
        /** The source reached the A2 threshold (several fast copies within 24 hours). */
        FAST_COPY
    }
}
