package uz.chustpop.antiuserbot.admin.adapter.out.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import uz.chustpop.antiuserbot.admin.application.port.out.PremiumSubscriptionRepository;
import uz.chustpop.antiuserbot.admin.domain.PremiumRequest;
import uz.chustpop.antiuserbot.admin.domain.PremiumRequestStatus;
import uz.chustpop.antiuserbot.admin.domain.Subscription;
import uz.chustpop.antiuserbot.admin.domain.SubscriptionStatus;
import uz.chustpop.antiuserbot.shared.domain.OptimisticConcurrencyException;

@Repository
public class PremiumSubscriptionPersistenceAdapter implements PremiumSubscriptionRepository {

    private static final RowMapper<PremiumRequest> REQUEST_MAPPER =
            (rs, rowNum) -> {
                Timestamp reviewedTs = rs.getTimestamp("reviewed_at");
                return new PremiumRequest(
                        rs.getObject("id", UUID.class),
                        rs.getLong("requester_telegram_id"),
                        rs.getString("requester_username"),
                        rs.getString("requester_display_name"),
                        rs.getObject("monitored_chat_id", UUID.class),
                        rs.getString("request_type"),
                        rs.getString("plan_code"),
                        PremiumRequestStatus.valueOf(rs.getString("status")),
                        rs.getString("notes"),
                        rs.getObject("reviewed_by_telegram_id", Long.class),
                        rs.getString("review_note"),
                        reviewedTs != null ? reviewedTs.toInstant() : null,
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant(),
                        rs.getInt("version"));
            };

    private static final RowMapper<Subscription> SUBSCRIPTION_MAPPER =
            (rs, rowNum) -> {
                Timestamp startsTs = rs.getTimestamp("starts_at");
                Timestamp endsTs = rs.getTimestamp("ends_at");
                return new Subscription(
                        rs.getObject("id", UUID.class),
                        rs.getObject("monitored_chat_id", UUID.class),
                        rs.getLong("owner_telegram_id"),
                        rs.getString("owner_username"),
                        rs.getObject("source_request_id", UUID.class),
                        rs.getString("plan_code"),
                        SubscriptionStatus.valueOf(rs.getString("status")),
                        startsTs != null ? startsTs.toInstant() : null,
                        endsTs != null ? endsTs.toInstant() : null,
                        rs.getObject("activated_by_telegram_id", Long.class),
                        rs.getString("notes"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant(),
                        rs.getInt("version"));
            };

    private final JdbcTemplate jdbcTemplate;

    public PremiumSubscriptionPersistenceAdapter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<PremiumRequest> findRequestById(UUID id) {
        return jdbcTemplate
                .query("SELECT * FROM premium_requests WHERE id = ?", REQUEST_MAPPER, id)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<PremiumRequest> findOpenRequest(long requesterTelegramId, String requestType) {
        return jdbcTemplate
                .query(
                        """
                        SELECT * FROM premium_requests
                        WHERE requester_telegram_id = ?
                          AND request_type = ?
                          AND status IN ('PENDING', 'UNDER_REVIEW')
                        ORDER BY created_at DESC
                        LIMIT 1
                        """,
                        REQUEST_MAPPER,
                        requesterTelegramId,
                        requestType)
                .stream()
                .findFirst();
    }

    @Override
    public List<PremiumRequest> listRequests(PremiumRequestStatus statusFilter, int limit) {
        int safeLimit = Math.clamp(limit, 1, 200);
        if (statusFilter != null) {
            return jdbcTemplate.query(
                    """
                    SELECT * FROM premium_requests
                    WHERE status = ?
                    ORDER BY created_at DESC
                    LIMIT ?
                    """,
                    REQUEST_MAPPER,
                    statusFilter.name(),
                    safeLimit);
        }
        return jdbcTemplate.query(
                "SELECT * FROM premium_requests ORDER BY created_at DESC LIMIT ?",
                REQUEST_MAPPER,
                safeLimit);
    }

    @Override
    public List<PremiumRequest> listRequestsByRequester(long requesterTelegramId, int limit) {
        int safeLimit = Math.clamp(limit, 1, 100);
        return jdbcTemplate.query(
                """
                SELECT * FROM premium_requests
                WHERE requester_telegram_id = ?
                ORDER BY created_at DESC
                LIMIT ?
                """,
                REQUEST_MAPPER,
                requesterTelegramId,
                safeLimit);
    }

    @Override
    public PremiumRequest insertRequest(PremiumRequest req) {
        jdbcTemplate.update(
                """
                INSERT INTO premium_requests (
                    id, requester_telegram_id, requester_username, requester_display_name,
                    monitored_chat_id, request_type, plan_code, status, notes,
                    reviewed_by_telegram_id, review_note, reviewed_at,
                    created_at, updated_at, version
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                req.id(),
                req.requesterTelegramId(),
                req.requesterUsername(),
                req.requesterDisplayName(),
                req.monitoredChatId(),
                req.requestType(),
                req.planCode(),
                req.status().name(),
                req.notes(),
                req.reviewedByTelegramId(),
                req.reviewNote(),
                req.reviewedAt() != null ? Timestamp.from(req.reviewedAt()) : null,
                Timestamp.from(req.createdAt()),
                Timestamp.from(req.updatedAt()),
                req.version());
        return req;
    }

    @Override
    public PremiumRequest updateRequestStatus(
            UUID id,
            int expectedVersion,
            PremiumRequestStatus newStatus,
            Long reviewedByTelegramId,
            String reviewNote,
            Instant reviewedAt,
            Instant updatedAt) {
        int updated =
                jdbcTemplate.update(
                        """
                        UPDATE premium_requests
                        SET status = ?,
                            reviewed_by_telegram_id = ?,
                            review_note = ?,
                            reviewed_at = ?,
                            updated_at = ?,
                            version = version + 1
                        WHERE id = ? AND version = ?
                        """,
                        newStatus.name(),
                        reviewedByTelegramId,
                        reviewNote,
                        reviewedAt != null ? Timestamp.from(reviewedAt) : null,
                        Timestamp.from(updatedAt),
                        id,
                        expectedVersion);
        if (updated == 0) {
            throw new OptimisticConcurrencyException(
                    "Premium request was modified concurrently: " + id);
        }
        return findRequestById(id).orElseThrow();
    }

    @Override
    public Optional<Subscription> findSubscriptionById(UUID id) {
        return jdbcTemplate
                .query("SELECT * FROM subscriptions WHERE id = ?", SUBSCRIPTION_MAPPER, id)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<Subscription> findSubscriptionBySourceRequestId(UUID sourceRequestId) {
        if (sourceRequestId == null) {
            return Optional.empty();
        }
        return jdbcTemplate
                .query(
                        "SELECT * FROM subscriptions WHERE source_request_id = ?",
                        SUBSCRIPTION_MAPPER,
                        sourceRequestId)
                .stream()
                .findFirst();
    }

    @Override
    public List<Subscription> listSubscriptions(SubscriptionStatus statusFilter, int limit) {
        int safeLimit = Math.clamp(limit, 1, 200);
        if (statusFilter != null) {
            return jdbcTemplate.query(
                    """
                    SELECT * FROM subscriptions
                    WHERE status = ?
                    ORDER BY created_at DESC
                    LIMIT ?
                    """,
                    SUBSCRIPTION_MAPPER,
                    statusFilter.name(),
                    safeLimit);
        }
        return jdbcTemplate.query(
                "SELECT * FROM subscriptions ORDER BY created_at DESC LIMIT ?",
                SUBSCRIPTION_MAPPER,
                safeLimit);
    }

    @Override
    public List<Subscription> listSubscriptionsByOwner(long ownerTelegramId, int limit) {
        int safeLimit = Math.clamp(limit, 1, 100);
        return jdbcTemplate.query(
                """
                SELECT * FROM subscriptions
                WHERE owner_telegram_id = ?
                ORDER BY created_at DESC
                LIMIT ?
                """,
                SUBSCRIPTION_MAPPER,
                ownerTelegramId,
                safeLimit);
    }

    @Override
    public Optional<Subscription> findActiveSubscriptionForOwnerOrChat(
            long ownerTelegramId, UUID monitoredChatId, Instant now) {
        return jdbcTemplate
                .query(
                        """
                        SELECT * FROM subscriptions
                        WHERE status = 'ACTIVE'
                          AND (ends_at IS NULL OR ends_at > ?)
                          AND (owner_telegram_id = ? OR (? IS NOT NULL AND monitored_chat_id = ?))
                        ORDER BY ends_at DESC NULLS FIRST
                        LIMIT 1
                        """,
                        SUBSCRIPTION_MAPPER,
                        Timestamp.from(now),
                        ownerTelegramId,
                        monitoredChatId,
                        monitoredChatId)
                .stream()
                .findFirst();
    }

    @Override
    public Subscription insertSubscription(Subscription sub) {
        jdbcTemplate.update(
                """
                INSERT INTO subscriptions (
                    id, monitored_chat_id, owner_telegram_id, owner_username, source_request_id,
                    plan_code, status, starts_at, ends_at, activated_by_telegram_id,
                    notes, created_at, updated_at, version
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                sub.id(),
                sub.monitoredChatId(),
                sub.ownerTelegramId(),
                sub.ownerUsername(),
                sub.sourceRequestId(),
                sub.planCode(),
                sub.status().name(),
                sub.startsAt() != null ? Timestamp.from(sub.startsAt()) : null,
                sub.endsAt() != null ? Timestamp.from(sub.endsAt()) : null,
                sub.activatedByTelegramId(),
                sub.notes(),
                Timestamp.from(sub.createdAt()),
                Timestamp.from(sub.updatedAt()),
                sub.version());
        return sub;
    }

    @Override
    public Subscription updateSubscription(
            UUID id,
            int expectedVersion,
            SubscriptionStatus newStatus,
            String planCode,
            Instant startsAt,
            Instant endsAt,
            Long activatedByTelegramId,
            String notes,
            Instant updatedAt) {
        int updated =
                jdbcTemplate.update(
                        """
                        UPDATE subscriptions
                        SET status = ?,
                            plan_code = ?,
                            starts_at = ?,
                            ends_at = ?,
                            activated_by_telegram_id = ?,
                            notes = ?,
                            updated_at = ?,
                            version = version + 1
                        WHERE id = ? AND version = ?
                        """,
                        newStatus.name(),
                        planCode,
                        startsAt != null ? Timestamp.from(startsAt) : null,
                        endsAt != null ? Timestamp.from(endsAt) : null,
                        activatedByTelegramId,
                        notes,
                        Timestamp.from(updatedAt),
                        id,
                        expectedVersion);
        if (updated == 0) {
            throw new OptimisticConcurrencyException(
                    "Subscription was modified concurrently: " + id);
        }
        return findSubscriptionById(id).orElseThrow();
    }

    @Override
    public int expireOverdueSubscriptions(Instant now) {
        return jdbcTemplate.update(
                """
                UPDATE subscriptions
                SET status = 'EXPIRED',
                    updated_at = ?,
                    version = version + 1
                WHERE status = 'ACTIVE'
                  AND ends_at IS NOT NULL
                  AND ends_at <= ?
                """,
                Timestamp.from(now),
                Timestamp.from(now));
    }
}
