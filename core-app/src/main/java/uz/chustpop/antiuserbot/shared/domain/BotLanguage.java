package uz.chustpop.antiuserbot.shared.domain;

import java.util.Locale;

/** Supported UI languages across Telegram Bot and Web Admin Panel. */
public enum BotLanguage {
    UZL("uzl", "O‘zbek (Lotin)"),
    UZC("uzc", "Ўзбек (Кирилл)"),
    RU("ru", "Русский");

    private final String code;
    private final String nativeLabel;

    BotLanguage(String code, String nativeLabel) {
        this.code = code;
        this.nativeLabel = nativeLabel;
    }

    public String code() {
        return code;
    }

    public String nativeLabel() {
        return nativeLabel;
    }

    public static BotLanguage fromCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return UZL;
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        if (norm.startsWith("uzc") || norm.startsWith("uz-cyrl") || norm.startsWith("uz_cyrl")) {
            return UZC;
        }
        if (norm.startsWith("ru")) {
            return RU;
        }
        return UZL;
    }
}
