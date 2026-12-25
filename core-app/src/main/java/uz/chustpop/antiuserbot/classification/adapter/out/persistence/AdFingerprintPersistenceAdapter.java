package uz.chustpop.antiuserbot.classification.adapter.out.persistence;

import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import uz.chustpop.antiuserbot.classification.application.port.in.AdFingerprintQueryPort.AdFingerprintCandidate;
import uz.chustpop.antiuserbot.classification.application.port.out.AdFingerprintRepository;

@Repository
public class AdFingerprintPersistenceAdapter implements AdFingerprintRepository {

    private static final java.time.Duration FINGERPRINT_CLOCK_SKEW = java.time.Duration.ofHours(1);

    private static final RowMapper<AdFingerprintCandidate> CANDIDATE_MAPPER =
            (rs, rowNum) ->
                    new AdFingerprintCandidate(
                            rs.getObject("id", UUID.class),
                            rs.getObject("group_message_id", UUID.class),
                            rs.getObject("member_id", UUID.class),
                            rs.getObject("telegram_user_id", Long.class),
                            rs.getString("route"),
                            rs.getBytes("phone_hmac"),
                            rs.getLong("simhash"),
                            rs.getBytes("normalized_text_hash"),
                            rs.getTimestamp("sent_at").toInstant(),
                            rs.getTimestamp("created_at").toInstant());

    private final JdbcTemplate jdbcTemplate;

    public AdFingerprintPersistenceAdapter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void saveIfAbsent(NewAdFingerprint fp) {
        jdbcTemplate.update(
                """
                INSERT INTO ad_fingerprints (
                    id, group_message_id, member_id, telegram_user_id, route, ad_day,
                    passenger_count, time_window, phone_encrypted, phone_hmac,
                    simhash, normalized_text_hash, created_at, external_check_pending
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, true)
                ON CONFLICT (group_message_id) DO UPDATE SET
                    route = EXCLUDED.route,
                    passenger_count = EXCLUDED.passenger_count,
                    time_window = EXCLUDED.time_window,
                    phone_encrypted = EXCLUDED.phone_encrypted,
                    phone_hmac = EXCLUDED.phone_hmac,
                    simhash = EXCLUDED.simhash,
                    normalized_text_hash = EXCLUDED.normalized_text_hash
                """,
                ps -> {
                    ps.setObject(1, fp.id());
                    ps.setObject(2, fp.groupMessageId());
                    ps.setObject(3, fp.memberId());
                    if (fp.telegramUserId() != null) {
                        ps.setLong(4, fp.telegramUserId());
                    } else {
                        ps.setNull(4, Types.BIGINT);
                    }
                    ps.setString(5, fp.route());
                    ps.setObject(6, fp.adDay());
                    if (fp.passengerCount() != null) {
                        ps.setInt(7, fp.passengerCount());
                    } else {
                        ps.setNull(7, Types.INTEGER);
                    }
                    if (fp.timeWindow() != null) {
                        ps.setString(8, fp.timeWindow());
                    } else {
                        ps.setNull(8, Types.VARCHAR);
                    }
                    ps.setBytes(9, fp.phoneEncrypted());
                    ps.setBytes(10, fp.phoneHmac());
                    ps.setLong(11, fp.simhash());
                    ps.setBytes(12, fp.normalizedTextHash());
                    ps.setObject(13, java.sql.Timestamp.from(fp.createdAt()));
                });
    }

    @Override
    public List<UUID> findAwaitingExternalCheck(Instant savedBefore, int limit) {
        return jdbcTemplate.queryForList(
                """
                SELECT id FROM ad_fingerprints
                WHERE external_check_pending AND created_at <= ?
                ORDER BY created_at
                LIMIT ?
                """,
                UUID.class,
                java.sql.Timestamp.from(savedBefore),
                limit);
    }

    @Override
    public Optional<AdFingerprintCandidate> claimExternalCheck(UUID fingerprintId) {
        return jdbcTemplate
                .query(
                        """
                        UPDATE ad_fingerprints f
                        SET external_check_pending = false
                        FROM group_messages gm
                        WHERE f.id = ? AND f.external_check_pending
                          AND gm.id = f.group_message_id
                        RETURNING f.id, f.group_message_id, f.member_id, f.telegram_user_id,
                                  f.route, f.phone_hmac, f.simhash, f.normalized_text_hash,
                                  gm.sent_at, f.created_at
                        """,
                        CANDIDATE_MAPPER,
                        fingerprintId)
                .stream()
                .findFirst();
    }

    @Override
    public List<AdFingerprintCandidate> findCandidates(
            Optional<byte[]> phoneHmac,
            String route,
            long simhash,
            byte[] normalizedTextHash,
            int maxHammingDistance,
            Instant windowStart,
            Instant windowEnd) {
        byte[] phone = phoneHmac.orElse(null);
        return jdbcTemplate.query(
                """
                SELECT f.id, f.group_message_id, f.member_id, f.telegram_user_id,
                       f.route, f.phone_hmac, f.simhash, f.normalized_text_hash,
                       gm.sent_at, f.created_at
                FROM ad_fingerprints f
                JOIN group_messages gm ON gm.id = f.group_message_id
                WHERE gm.sent_at >= ? AND gm.sent_at <= ?
                  AND f.created_at >= ?
                  AND ((CAST(? AS bytea) IS NOT NULL AND f.phone_hmac = CAST(? AS bytea))
                       OR f.normalized_text_hash = ?
                       OR bit_count(CAST((f.simhash # ?) AS bit(64))) <= ?)
                ORDER BY (CAST(? AS bytea) IS NOT NULL AND f.phone_hmac = CAST(? AS bytea)) DESC,
                         (f.normalized_text_hash = ?) DESC,
                         gm.sent_at DESC
                LIMIT 300
                """,
                CANDIDATE_MAPPER,
                java.sql.Timestamp.from(windowStart),
                java.sql.Timestamp.from(windowEnd),
                // A fingerprint is stored when its message is processed, never before it was
                // sent: this bound lets ix_ad_fingerprints_created_at cut the scan to the window
                // (the SimHash OR cannot use an index). One hour of slack covers clock skew.
                java.sql.Timestamp.from(windowStart.minus(FINGERPRINT_CLOCK_SKEW)),
                phone,
                phone,
                normalizedTextHash,
                simhash,
                maxHammingDistance,
                // Phone and verbatim matches first: in a busy day hundreds of generic ads are
                // SimHash-near, and the cap of 300 must never push the strongest candidates out.
                phone,
                phone,
                normalizedTextHash);
    }
}
