package uz.chustpop.antiuserbot.admin.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** Real-data SQL aggregations for role dashboards, analytics charts, and 24-hour daily digests. */
public interface AnalyticsQueryRepository {

    RiskDistribution loadRiskDistribution(UUID monitoredChatIdOrNull);

    List<DailyTrendBucket> loadDailyTrends(UUID monitoredChatIdOrNull, int days, Instant now);

    Map<String, Long> loadDecisionBreakdown(UUID monitoredChatIdOrNull, Instant from, Instant to);

    List<TopExternalSourceMatch> loadTopExternalSources(
            UUID monitoredChatIdOrNull, Instant from, Instant to, int limit);

    List<RecentModerationItem> loadRecentModeration(UUID monitoredChatIdOrNull, int limit);

    List<DigestSuspectRow> loadDigestSuspects(UUID monitoredChatIdOrNull, Instant since, int limit);

    long countLeakMatches(UUID monitoredChatIdOrNull, Instant from, Instant to);

    List<ExportableMemberRow> loadMembersForExport(UUID monitoredChatId, int maxRows);

    /** Streams members row-by-row for memory-safe CSV export without buffering all rows in heap. */
    long streamMembersForExport(
            UUID monitoredChatId, int maxRows, Consumer<ExportableMemberRow> rowConsumer);

    record RiskDistribution(long critical, long high, long medium, long low) {}

    record DailyTrendBucket(
            String day, long alerts, long bans, long mutes, long kicks, long falsePositives) {}

    record TopExternalSourceMatch(
            UUID sourceId, String title, String username, String status, long leakMatches) {}

    record RecentModerationItem(
            UUID decisionId,
            UUID monitoredChatId,
            long telegramUserId,
            String username,
            String displayName,
            String decisionType,
            String actor,
            String reason,
            Instant decidedAt) {}

    record DigestSuspectRow(
            long telegramUserId,
            String username,
            String displayName,
            String riskLevel,
            int riskScore,
            String explanation,
            Instant assessedAt) {}

    record ExportableMemberRow(
            long telegramUserId,
            String username,
            String displayName,
            String membershipStatus,
            String riskLevel,
            Integer riskScore,
            int messageCount,
            boolean whitelisted,
            Instant joinedAt,
            Instant lastSeenAt) {}
}
