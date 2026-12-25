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
        String headline =
                levelRaised
                        ? "Xavf darajasi oshdi: " + previousLevel + " -> " + newLevel
                        : "Yopilgan alert qayta ochildi: " + newLevel;
        String user =
                "Telegram ID: "
                        + telegramUserId
                        + (username != null && !username.isBlank() ? " (@" + username + ")" : "");
        return "["
                + newLevel
                + "] "
                + headline
                + "\n"
                + user
                + "\nBall: "
                + riskScore
                + "/100\n\nTafsilot va tugmalar javob berilgan alertda.";
    }
}
