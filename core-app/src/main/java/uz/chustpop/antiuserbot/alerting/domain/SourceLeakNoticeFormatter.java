package uz.chustpop.antiuserbot.alerting.domain;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** Text of the admin notice about a leak whose author is not a member of the group. */
public final class SourceLeakNoticeFormatter {

    private static final DateTimeFormatter DT_FORMAT =
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(ZoneId.of("Asia/Tashkent"));

    private SourceLeakNoticeFormatter() {}

    public static String format(SourceLeakRenderModel model) {
        StringBuilder sb = new StringBuilder();
        sb.append(
                model.fastCopying()
                        ? "DIQQAT: tashqi manba e'lonlarni tezkor nusxalayapti"
                        : "DIQQAT: guruh e'loni tashqi manbaga ko'chirildi");
        sb.append("\n\nManba: ").append(sourceLabel(model));
        sb.append("\nJoylagan: ").append(authorLabel(model));
        sb.append("\nAsl e'lon: ")
                .append(model.originalAuthorName())
                .append(", ")
                .append(DT_FORMAT.format(model.originalSentAt()));
        sb.append("\nKo'chirilgan: ").append(model.delaySeconds()).append(" soniyadan keyin");
        if (model.fastCopying()) {
            sb.append("\n24 soatda tezkor nusxa: ").append(model.fastCopyCount()).append(" marta");
        }
        if (hasText(model.messageLink())) {
            sb.append("\nHavola: ").append(model.messageLink());
        }
        sb.append("\n\nMuallif guruh a’zosi emas, bloklash tugmasi yo‘q. Shu manba haqida")
                .append(" takroriy xabar ")
                .append(model.quietHours())
                .append(" soat davomida yuborilmaydi.");
        return sb.toString();
    }

    private static String sourceLabel(SourceLeakRenderModel model) {
        return hasText(model.sourceUsername())
                ? model.sourceTitle() + " (@" + model.sourceUsername() + ")"
                : model.sourceTitle();
    }

    private static String authorLabel(SourceLeakRenderModel model) {
        if (model.authorTelegramId() == null) {
            return "noma'lum (kanal yoki anonim nomidan)";
        }
        return hasText(model.authorUsername())
                ? "@" + model.authorUsername() + " (ID " + model.authorTelegramId() + ")"
                : "ID " + model.authorTelegramId();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    public record SourceLeakRenderModel(
            String sourceTitle,
            String sourceUsername,
            Long authorTelegramId,
            String authorUsername,
            String originalAuthorName,
            Instant originalSentAt,
            long delaySeconds,
            boolean fastCopying,
            long fastCopyCount,
            String messageLink,
            int quietHours) {}
}
