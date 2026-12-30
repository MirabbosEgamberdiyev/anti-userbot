package uz.chustpop.antiuserbot.alerting.domain;

/**
 * Short notice sent next to an edited alert: Telegram does not notify anyone about an edit, so a
 * more dangerous alert would otherwise go unseen.
 */
public final class AlertEscalationFormatter {

    private AlertEscalationFormatter() {}

    public static String format(
            boolean levelRaised,
            String previousLevel,
            String newLevel,
            int riskScore,
            long telegramUserId,
            String username) {
        String prevLabel = riskLabel(previousLevel);
        String newLabel = riskLabel(newLevel);
        String headline =
                levelRaised
                        ? "Xavf darajasi oshdi: " + prevLabel + " → " + newLabel
                        : "Yopilgan ogohlantirish qayta ochildi: " + newLabel;
        String user =
                "Telegram ID: "
                        + telegramUserId
                        + (username != null && !username.isBlank() ? " (@" + username + ")" : "");
        return riskIcon(newLevel)
                + " "
                + newLabel
                + " — "
                + headline
                + "\n"
                + user
                + "\nBall: "
                + riskScore
                + "/100\n\nTafsilot va tugmalar javob berilgan ogohlantirishda.";
    }

    private static String riskLabel(String level) {
        if (level == null) {
            return "Noma’lum xavf";
        }
        return switch (level.toUpperCase(java.util.Locale.ROOT)) {
            case "CRITICAL" -> "Juda yuqori xavf";
            case "HIGH" -> "Yuqori xavf";
            case "MEDIUM" -> "O‘rtacha xavf";
            case "LOW" -> "Past xavf";
            default -> level;
        };
    }

    private static String riskIcon(String level) {
        if (level == null) {
            return "⚪";
        }
        return switch (level.toUpperCase(java.util.Locale.ROOT)) {
            case "CRITICAL" -> "🔴";
            case "HIGH" -> "🟠";
            case "MEDIUM" -> "🟡";
            default -> "⚪";
        };
    }
}
