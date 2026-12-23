package uz.chustpop.antiuserbot.shared.domain;

import java.util.List;

public interface DetectionSettingsProvider {

    DetectionThresholds currentThresholds();

    List<Long> configuredAdminTelegramIds();

    record DetectionThresholds(
            double simhashMinSimilarity,
            int matchWindowHours,
            long a2MaxDelaySeconds,
            int a2MinCountIn24h,
            int b1JoinWindowMinutes,
            int b1MinWaveSize,
            int c2RecentJoinHours,
            long a3MaxDelaySeconds) {

        public DetectionThresholds(
                double simhashMinSimilarity,
                int matchWindowHours,
                long a2MaxDelaySeconds,
                int a2MinCountIn24h,
                int b1JoinWindowMinutes,
                int b1MinWaveSize,
                int c2RecentJoinHours) {
            this(
                    simhashMinSimilarity,
                    matchWindowHours,
                    a2MaxDelaySeconds,
                    a2MinCountIn24h,
                    b1JoinWindowMinutes,
                    b1MinWaveSize,
                    c2RecentJoinHours,
                    10L);
        }
    }
}
