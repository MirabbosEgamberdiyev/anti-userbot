package uz.chustpop.antiuserbot.detection.domain;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

public final class A1LeakSignalEvaluator implements SignalEvaluator {

    private static final ZoneId TASHKENT_ZONE = ZoneId.of("Asia/Tashkent");
    private static final DateTimeFormatter SHORT_DT =
            DateTimeFormatter.ofPattern("dd.MM HH:mm").withZone(TASHKENT_ZONE);

    @Override
    public Optional<SignalFinding> evaluate(SignalEvaluationContext context) {
        LeakSignalInput leak = context.leakInput();
        if (leak == null) {
            return Optional.empty();
        }
        String sourceLabel =
                leak.sourceUsername() != null && !leak.sourceUsername().isBlank()
                        ? "@" + leak.sourceUsername()
                        : leak.sourceTitle();
        String when = SHORT_DT.format(leak.originalSentAt());
        int simPercent =
                (int) Math.round(Math.max(0.0, Math.min(1.0, leak.similarityScore())) * 100);
        StringBuilder proof = new StringBuilder();
        proof.append("o'xshashlik: ").append(simPercent).append('%');
        if (leak.phoneMatched()) {
            proof.append(", telefon mos");
        }
        if (leak.routeMatched()) {
            proof.append(", yo'nalish mos");
        }
        String summary =
                "%s da %s joylagan e'lonni %d soniyadan keyin %s guruhida joylagan (%s)"
                        .formatted(
                                when,
                                leak.originalAuthorName(),
                                leak.delaySeconds(),
                                sourceLabel,
                                proof);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("leakMatchId", leak.leakMatchId().toString());
        details.put("externalSourceId", leak.externalSourceId().toString());
        details.put("sourceLabel", sourceLabel);
        details.put("delaySeconds", leak.delaySeconds());
        details.put("similarityScore", leak.similarityScore());
        details.put("phoneMatched", leak.phoneMatched());
        details.put("routeMatched", leak.routeMatched());

        return Optional.of(
                new SignalFinding(
                        SignalCode.A1,
                        leak.leakMatchId().toString(),
                        leak.externalPublishedAt(),
                        leak.externalMessageLink(),
                        summary,
                        Map.copyOf(details)));
    }
}
