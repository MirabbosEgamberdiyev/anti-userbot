package uz.chustpop.antiuserbot.detection.domain;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * A3 – automated copy. A group ad re-published verbatim (same normalized text, phones ignored) or
 * forwarded into an external source within {@code a3MaxDelaySeconds} (default 10 s). Reading,
 * selecting, copying and posting by hand takes clearly longer, so this is treated as proof of a
 * userbot and is decisive on its own (CRITICAL, see ADR-006).
 */
public final class A3AutomatedCopySignalEvaluator implements SignalEvaluator {

    @Override
    public Optional<SignalFinding> evaluate(SignalEvaluationContext context) {
        LeakSignalInput leak = context.leakInput();
        if (leak == null || !(leak.exactCopy() || leak.forwardedOriginal())) {
            return Optional.empty();
        }
        if (leak.delaySeconds() < 0 || leak.delaySeconds() > leak.a3MaxDelaySeconds()) {
            return Optional.empty();
        }
        String how = leak.forwardedOriginal() ? "forward qilingan" : "so'zma-so'z ko'chirilgan";
        String sourceLabel =
                leak.sourceUsername() != null && !leak.sourceUsername().isBlank()
                        ? "@" + leak.sourceUsername()
                        : leak.sourceTitle();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("leakMatchId", leak.leakMatchId().toString());
        details.put("externalSourceId", leak.externalSourceId().toString());
        details.put("delaySeconds", leak.delaySeconds());
        details.put("exactCopy", leak.exactCopy());
        details.put("forwardedOriginal", leak.forwardedOriginal());
        details.put("a3MaxDelaySeconds", leak.a3MaxDelaySeconds());
        return Optional.of(
                new SignalFinding(
                        SignalCode.A3,
                        leak.leakMatchId().toString(),
                        leak.externalPublishedAt(),
                        leak.externalMessageLink(),
                        "E'lon %d soniyada %s guruhiga %s (avtomatlashtirilgan nusxa)"
                                .formatted(leak.delaySeconds(), sourceLabel, how),
                        Map.copyOf(details)));
    }
}
