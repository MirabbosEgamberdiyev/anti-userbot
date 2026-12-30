package uz.chustpop.antiuserbot.alerting.domain;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import uz.chustpop.antiuserbot.detection.domain.event.RiskEvaluatedEvent.EvidenceLine;

/** Formats admin alert messages with minimum necessary details and verifiable links. */
public final class AdminAlertFormatter {

    private static final ZoneId TASHKENT_ZONE = ZoneId.of("Asia/Tashkent");
    private static final DateTimeFormatter DT_FORMAT =
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(TASHKENT_ZONE);

    private AdminAlertFormatter() {}

    public static String formatAlert(AlertRenderModel model) {
        StringBuilder sb = new StringBuilder();
        String icon =
                "CRITICAL".equals(model.riskLevel()) ? "🔴 Juda yuqori xavf" : "🟠 Yuqori xavf";
        sb.append(icon).append(" (ball: ").append(model.riskScore()).append("/100)\n");

        sb.append("Telegram ID: ").append(model.telegramUserId()).append('\n');
        sb.append("Foydalanuvchi nomi: ")
                .append(model.currentUsername() != null ? "@" + model.currentUsername() : "(yo‘q)");
        if (model.previousUsernames() != null && !model.previousUsernames().isEmpty()) {
            List<String> old =
                    model.previousUsernames().stream()
                            .filter(u -> !u.equals(model.currentUsername()))
                            .limit(3)
                            .map(u -> "@" + u)
                            .toList();
            if (!old.isEmpty()) {
                sb.append(" | Oldingilari: ").append(String.join(", ", old));
            }
        }
        sb.append('\n');

        String name =
                ((model.firstName() != null ? model.firstName() : "")
                                + " "
                                + (model.lastName() != null ? model.lastName() : ""))
                        .trim();
        sb.append("Ism: ").append(name.isEmpty() ? "(noma’lum)" : name).append('\n');
        sb.append("Qo‘shilgan sana: ")
                .append(model.joinedAt() != null ? DT_FORMAT.format(model.joinedAt()) : "noma’lum")
                .append(" | Holat: ")
                .append(statusLabel(model.membershipStatus()))
                .append('\n');
        sb.append("Oldingi ogohlantirishlar: ").append(model.previousAlertsCount()).append("\n\n");

        sb.append("Shubhali harakatlar:\n");
        for (EvidenceLine line : model.evidences()) {
            sb.append("- ")
                    .append(DT_FORMAT.format(line.occurredAt()))
                    .append(": ")
                    .append(line.summary());
            if (line.externalLink() != null && !line.externalLink().isBlank()) {
                sb.append(" (").append(line.externalLink()).append(")");
            }
            sb.append('\n');
        }
        return sb.toString().trim();
    }

    private static String statusLabel(String status) {
        if (status == null) {
            return "Noma’lum";
        }
        return switch (status.toUpperCase(java.util.Locale.ROOT)) {
            case "MEMBER" -> "Faol";
            case "LEFT" -> "Chiqib ketgan";
            case "RESTRICTED" -> "Cheklangan";
            case "KICKED" -> "Bloklangan";
            case "ADMINISTRATOR", "ADMIN", "CREATOR" -> "Admin";
            default -> "Noma’lum";
        };
    }

    public record AlertRenderModel(
            String riskLevel,
            int riskScore,
            long telegramUserId,
            String currentUsername,
            List<String> previousUsernames,
            String firstName,
            String lastName,
            Instant joinedAt,
            String membershipStatus,
            long previousAlertsCount,
            List<EvidenceLine> evidences) {}
}
