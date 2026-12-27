package uz.chustpop.antiuserbot.shared.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "anti-userbot")
public record AntiUserbotProperties(
        @Valid @NotNull TelegramProperties telegram,
        @Valid @NotNull SecurityProperties security,
        @Valid @NotNull DetectionProperties detection,
        @Valid OperationsProperties ops,
        @Valid ClassificationProperties classification) {

    public AntiUserbotProperties {
        ops = ops == null ? OperationsProperties.defaults() : ops;
        classification = classification == null ? ClassificationProperties.empty() : classification;
    }

    /**
     * @param monitoredGroupId statically configured group; 0 means "link it from the bot" (an admin
     *     promotes the bot in the group and confirms with the inline button).
     * @param webhookPublicUrl public HTTPS URL of {@code /telegram/webhook}; when set and polling
     *     is disabled the bot registers the webhook itself on startup.
     */
    public record TelegramProperties(
            @NotBlank String apiBaseUrl,
            @NotBlank String botToken,
            @NotBlank String webhookSecretToken,
            Long monitoredGroupId,
            @NotNull Long adminChatId,
            List<Long> adminUserIds,
            List<Long> ownerUserIds,
            @Positive long minSendIntervalMs,
            String adminPanelBaseUrl,
            boolean pollingEnabled,
            String webhookPublicUrl,
            Boolean registerBotCommands,
            String premiumContactUsername) {
        public TelegramProperties {
            adminUserIds = adminUserIds == null ? List.of() : List.copyOf(adminUserIds);
            ownerUserIds = ownerUserIds == null ? List.of() : List.copyOf(ownerUserIds);
            monitoredGroupId = monitoredGroupId == null ? 0L : monitoredGroupId;
            adminPanelBaseUrl = adminPanelBaseUrl == null ? "" : adminPanelBaseUrl.trim();
            webhookPublicUrl = webhookPublicUrl == null ? "" : webhookPublicUrl.trim();
            registerBotCommands = registerBotCommands == null || registerBotCommands;
            premiumContactUsername =
                    premiumContactUsername == null
                            ? ""
                            : premiumContactUsername.trim().replaceFirst("^@+", "");
        }
    }

    public record SecurityProperties(
            @NotBlank String internalApiSecret,
            @NotBlank String phoneEncryptionKeyBase64,
            @NotBlank String phoneHmacKeyBase64,
            @NotBlank String callbackHmacKeyBase64,
            String jwtHmacSecretBase64) {}

    /**
     * @param a3MaxDelaySeconds a verbatim copy (or a forward) of a group ad published in an
     *     external source within this many seconds is signal A3 (automation); 0 = default 10s.
     */
    public record DetectionProperties(
            @DecimalMin("0.50") @DecimalMax("1.00") double simhashMinSimilarity,
            @Positive int matchWindowHours,
            @Positive long a2MaxDelaySeconds,
            @Positive int a2MinCountIn24h,
            @Positive int b1JoinWindowMinutes,
            @Positive int b1MinWaveSize,
            @Positive int c2RecentJoinHours,
            @Positive int alertDedupHours,
            @Positive int watchMuteDays,
            @Positive int unbanWindowHours,
            @Positive int workerHeartbeatTimeoutMinutes,
            @Positive int retentionMessagesDays,
            @Positive int retentionEvidenceDays,
            long a3MaxDelaySeconds,
            int evidenceRelevanceDays) {
        public DetectionProperties {
            a3MaxDelaySeconds = a3MaxDelaySeconds <= 0 ? 10L : a3MaxDelaySeconds;
            evidenceRelevanceDays = evidenceRelevanceDays <= 0 ? 30 : evidenceRelevanceDays;
        }
    }

    /**
     * Operational settings. Zero/blank values fall back to the documented defaults so that a
     * missing section never disables a safety mechanism.
     *
     * @param monitorWorkerBaseUrl internal URL of the monitor-worker, used to relay TDLib login
     *     codes entered through the bot (e.g. {@code http://monitor-worker:8081}).
     * @param outboxLeaseMinutes PROCESSING outbox tasks older than this are reclaimed (crash).
     * @param alertActionTtlHours BAN/WATCH/FALSE_POSITIVE buttons older than this are refused.
     */
    public record OperationsProperties(
            String monitorWorkerBaseUrl,
            int outboxLeaseMinutes,
            int retentionOutboxDays,
            int retentionProcessedUpdatesDays,
            int loginCodeTtlMinutes,
            int jwtTtlMinutes,
            int alertActionTtlHours) {
        public OperationsProperties {
            monitorWorkerBaseUrl = monitorWorkerBaseUrl == null ? "" : monitorWorkerBaseUrl.trim();
            outboxLeaseMinutes = outboxLeaseMinutes <= 0 ? 5 : outboxLeaseMinutes;
            retentionOutboxDays = retentionOutboxDays <= 0 ? 30 : retentionOutboxDays;
            retentionProcessedUpdatesDays =
                    retentionProcessedUpdatesDays <= 0 ? 7 : retentionProcessedUpdatesDays;
            loginCodeTtlMinutes = loginCodeTtlMinutes <= 0 ? 5 : loginCodeTtlMinutes;
            jwtTtlMinutes = jwtTtlMinutes <= 0 ? 60 : jwtTtlMinutes;
            alertActionTtlHours = alertActionTtlHours <= 0 ? 72 : alertActionTtlHours;
        }

        public static OperationsProperties defaults() {
            return new OperationsProperties("", 0, 0, 0, 0, 0, 0);
        }
    }

    /**
     * Extra classifier vocabulary merged into the built-in Uzbek/Russian lexicon. Values are
     * normalized with the same text normalizer, so Cyrillic and Latin spellings both work.
     */
    public record ClassificationProperties(
            Map<String, List<String>> cityAliases,
            List<String> extraPassengerKeywords,
            List<String> extraDriverKeywords,
            List<String> extraParcelKeywords) {
        public ClassificationProperties {
            cityAliases = cityAliases == null ? Map.of() : Map.copyOf(cityAliases);
            extraPassengerKeywords =
                    extraPassengerKeywords == null
                            ? List.of()
                            : List.copyOf(extraPassengerKeywords);
            extraDriverKeywords =
                    extraDriverKeywords == null ? List.of() : List.copyOf(extraDriverKeywords);
            extraParcelKeywords =
                    extraParcelKeywords == null ? List.of() : List.copyOf(extraParcelKeywords);
        }

        public static ClassificationProperties empty() {
            return new ClassificationProperties(null, null, null, null);
        }
    }
}
