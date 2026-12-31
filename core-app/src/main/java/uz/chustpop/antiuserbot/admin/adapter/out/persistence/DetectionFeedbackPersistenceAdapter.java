package uz.chustpop.antiuserbot.admin.adapter.out.persistence;

import java.sql.Timestamp;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import uz.chustpop.antiuserbot.admin.application.port.out.DetectionFeedbackRepository;
import uz.chustpop.antiuserbot.admin.domain.DetectionFeedback;
import uz.chustpop.antiuserbot.admin.domain.DetectionFeedbackVerdict;

@Repository
public class DetectionFeedbackPersistenceAdapter implements DetectionFeedbackRepository {

    private static final RowMapper<DetectionFeedback> MAPPER =
            (rs, rowNum) ->
                    new DetectionFeedback(
                            rs.getObject("id", UUID.class),
                            rs.getObject("monitored_chat_id", UUID.class),
                            rs.getObject("member_id", UUID.class),
                            rs.getLong("telegram_user_id"),
                            rs.getString("risk_level_at_review"),
                            rs.getInt("risk_score_at_review"),
                            DetectionFeedbackVerdict.valueOf(rs.getString("verdict")),
                            rs.getObject("reviewer_telegram_id", Long.class),
                            rs.getString("reviewer_name"),
                            rs.getString("reviewer_role"),
                            rs.getString("note"),
                            rs.getTimestamp("created_at").toInstant());

    private final JdbcTemplate jdbcTemplate;

    public DetectionFeedbackPersistenceAdapter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public DetectionFeedback insert(DetectionFeedback fb) {
        jdbcTemplate.update(
                """
                INSERT INTO detection_feedback (
                    id, monitored_chat_id, member_id, telegram_user_id,
                    risk_level_at_review, risk_score_at_review, verdict,
                    reviewer_telegram_id, reviewer_name, reviewer_role, note, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                fb.id(),
                fb.monitoredChatId(),
                fb.memberId(),
                fb.telegramUserId(),
                fb.riskLevelAtReview(),
                fb.riskScoreAtReview(),
                fb.verdict().name(),
                fb.reviewerTelegramId(),
                fb.reviewerName(),
                fb.reviewerRole(),
                fb.note(),
                Timestamp.from(fb.createdAt()));
        return fb;
    }

    @Override
    public List<DetectionFeedback> listForMember(UUID monitoredChatId, UUID memberId, int limit) {
        int safeLimit = Math.clamp(limit, 1, 100);
        return jdbcTemplate.query(
                """
                SELECT * FROM detection_feedback
                WHERE monitored_chat_id = ? AND member_id = ?
                ORDER BY created_at DESC
                LIMIT ?
                """,
                MAPPER,
                monitoredChatId,
                memberId,
                safeLimit);
    }

    @Override
    public Map<DetectionFeedbackVerdict, Long> countByVerdict(UUID monitoredChatId) {
        Map<DetectionFeedbackVerdict, Long> counts = new EnumMap<>(DetectionFeedbackVerdict.class);
        for (DetectionFeedbackVerdict v : DetectionFeedbackVerdict.values()) {
            counts.put(v, 0L);
        }
        String sql =
                monitoredChatId != null
                        ? "SELECT verdict, count(*) AS cnt FROM detection_feedback WHERE monitored_chat_id = ? GROUP BY verdict"
                        : "SELECT verdict, count(*) AS cnt FROM detection_feedback GROUP BY verdict";
        if (monitoredChatId != null) {
            jdbcTemplate.query(
                    sql,
                    rs -> {
                        counts.put(
                                DetectionFeedbackVerdict.valueOf(rs.getString("verdict")),
                                rs.getLong("cnt"));
                    },
                    monitoredChatId);
        } else {
            jdbcTemplate.query(
                    sql,
                    rs -> {
                        counts.put(
                                DetectionFeedbackVerdict.valueOf(rs.getString("verdict")),
                                rs.getLong("cnt"));
                    });
        }
        return counts;
    }
}
