package uz.chustpop.antiuserbot.admin.application.usecase;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uz.chustpop.antiuserbot.admin.application.port.out.AnalyticsQueryRepository;
import uz.chustpop.antiuserbot.admin.application.port.out.AnalyticsQueryRepository.DailyTrendBucket;
import uz.chustpop.antiuserbot.admin.application.port.out.AnalyticsQueryRepository.DigestSuspectRow;
import uz.chustpop.antiuserbot.admin.application.port.out.AnalyticsQueryRepository.ExportableMemberRow;
import uz.chustpop.antiuserbot.admin.application.port.out.AnalyticsQueryRepository.RecentModerationItem;
import uz.chustpop.antiuserbot.admin.application.port.out.AnalyticsQueryRepository.RiskDistribution;
import uz.chustpop.antiuserbot.admin.application.port.out.AnalyticsQueryRepository.TopExternalSourceMatch;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort;
import uz.chustpop.antiuserbot.detection.application.port.in.DetectionQueryPort.DetectionStats;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort;
import uz.chustpop.antiuserbot.monitoring.application.port.in.MemberDirectoryQueryPort.ChatMemberStats;

@Service
public class AnalyticsAndReportsService {

    private final AnalyticsQueryRepository analyticsRepository;
    private final DetectionQueryPort detectionQueryPort;
    private final MemberDirectoryQueryPort memberDirectoryPort;
    private final Clock clock;

    public AnalyticsAndReportsService(
            AnalyticsQueryRepository analyticsRepository,
            DetectionQueryPort detectionQueryPort,
            MemberDirectoryQueryPort memberDirectoryPort,
            Clock clock) {
        this.analyticsRepository = analyticsRepository;
        this.detectionQueryPort = detectionQueryPort;
        this.memberDirectoryPort = memberDirectoryPort;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public AnalyticsReport getAnalytics(UUID monitoredChatIdOrNull, int requestedDays) {
        int days = (requestedDays == 14 || requestedDays == 30) ? requestedDays : 7;
        Instant now = clock.instant();
        Instant from = now.minus(Duration.ofDays(days));
        DetectionStats stats =
                monitoredChatIdOrNull != null
                        ? detectionQueryPort.getStatsForChat(monitoredChatIdOrNull, from, now)
                        : detectionQueryPort.getStats(from, now);
        RiskDistribution riskDist = analyticsRepository.loadRiskDistribution(monitoredChatIdOrNull);
        List<DailyTrendBucket> trends =
                analyticsRepository.loadDailyTrends(monitoredChatIdOrNull, days, now);
        Map<String, Long> decisions =
                analyticsRepository.loadDecisionBreakdown(monitoredChatIdOrNull, from, now);
        List<TopExternalSourceMatch> topSources =
                analyticsRepository.loadTopExternalSources(monitoredChatIdOrNull, from, now, 8);
        List<RecentModerationItem> recentActivity =
                analyticsRepository.loadRecentModeration(monitoredChatIdOrNull, 12);
        long leakMatches = analyticsRepository.countLeakMatches(monitoredChatIdOrNull, from, now);
        return new AnalyticsReport(
                days,
                from,
                now,
                stats,
                riskDist,
                trends,
                decisions,
                topSources,
                recentActivity,
                leakMatches);
    }

    @Transactional(readOnly = true)
    public DailyDigestReport getDailyDigest(UUID monitoredChatIdOrNull) {
        Instant now = clock.instant();
        Instant since = now.minus(Duration.ofHours(24));
        DetectionStats stats24h =
                monitoredChatIdOrNull != null
                        ? detectionQueryPort.getStatsForChat(monitoredChatIdOrNull, since, now)
                        : detectionQueryPort.getStats(since, now);
        RiskDistribution riskDist = analyticsRepository.loadRiskDistribution(monitoredChatIdOrNull);
        Map<String, Long> decisions24h =
                analyticsRepository.loadDecisionBreakdown(monitoredChatIdOrNull, since, now);
        List<DigestSuspectRow> suspects =
                analyticsRepository.loadDigestSuspects(monitoredChatIdOrNull, since, 30);
        long leakMatches24h =
                analyticsRepository.countLeakMatches(monitoredChatIdOrNull, since, now);
        ChatMemberStats memberStats =
                monitoredChatIdOrNull != null
                        ? memberDirectoryPort.getMemberStats(monitoredChatIdOrNull)
                        : null;
        return new DailyDigestReport(
                since,
                now,
                stats24h,
                riskDist,
                decisions24h,
                leakMatches24h,
                memberStats,
                suspects);
    }

    @Transactional(readOnly = true)
    public List<ExportableMemberRow> loadMembersForCsvExport(UUID monitoredChatId) {
        return analyticsRepository.loadMembersForExport(monitoredChatId, 25_000);
    }

    @Transactional(readOnly = true)
    public long streamMembersForCsvExport(
            UUID monitoredChatId, Consumer<ExportableMemberRow> consumer) {
        return analyticsRepository.streamMembersForExport(monitoredChatId, 25_000, consumer);
    }

    /**
     * Escapes a CSV cell for UTF-8 Excel compatibility while neutralizing spreadsheet formula
     * injection ({@code =}, {@code +}, {@code -}, {@code @}, leading tab/CR/LF, including after
     * leading whitespace or control characters).
     */
    public static String escapeCsvCell(String raw) {
        if (raw == null) {
            return "";
        }
        String sanitized = raw.replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ');
        int firstNonControl = 0;
        while (firstNonControl < sanitized.length()
                && (sanitized.charAt(firstNonControl) <= 0x20)) {
            firstNonControl++;
        }
        boolean startsWithControl = !sanitized.isEmpty() && sanitized.charAt(0) < 0x20;
        boolean formulaTrigger = false;
        if (firstNonControl < sanitized.length()) {
            char ch = sanitized.charAt(firstNonControl);
            formulaTrigger = ch == '=' || ch == '+' || ch == '-' || ch == '@';
        }
        if (formulaTrigger || startsWithControl) {
            sanitized = "'" + sanitized;
        }
        boolean needsQuotes =
                sanitized.contains(",") || sanitized.contains("\"") || sanitized.contains(";");
        if (needsQuotes) {
            return "\"" + sanitized.replace("\"", "\"\"") + "\"";
        }
        return sanitized;
    }

    public record AnalyticsReport(
            int days,
            Instant from,
            Instant to,
            DetectionStats stats,
            RiskDistribution riskDistribution,
            List<DailyTrendBucket> dailyTrends,
            Map<String, Long> decisionBreakdown,
            List<TopExternalSourceMatch> topExternalSources,
            List<RecentModerationItem> recentModeration,
            long leakMatchesTotal) {}

    public record DailyDigestReport(
            Instant from,
            Instant to,
            DetectionStats stats24h,
            RiskDistribution riskDistribution,
            Map<String, Long> decisions24h,
            long leakMatches24h,
            ChatMemberStats memberStats,
            List<DigestSuspectRow> recentSuspects) {}
}
