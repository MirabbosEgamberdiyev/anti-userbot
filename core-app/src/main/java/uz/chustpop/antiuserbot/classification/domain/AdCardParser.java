package uz.chustpop.antiuserbot.classification.domain;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses wrapped taxi order cards produced by relay/scraper bots (such as {@code @tezkor_taxibot}
 * "Tezda yuramiz" and {@code @GroupHelpTaxsiBot} "TEZ TOP") to recover the original message body,
 * phone number, sender Telegram ID, source group label, and backlink {@code t.me/<chat>/<msg_id>}.
 *
 * <p>When the input is an ordinary message (no card markers), {@link ParsedAdCard#cardDetected()}
 * is {@code false} and {@link ParsedAdCard#extractedBodyText()} preserves the original text.
 */
public final class AdCardParser {

    private static final Pattern BACKLINK_PUBLIC =
            Pattern.compile(
                    "(?:https?://)?t\\s*\\.\\s*me/([a-zA-Z0-9_]{4,})/(\\d{1,12})",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern BACKLINK_PRIVATE =
            Pattern.compile(
                    "(?:https?://)?t\\s*\\.\\s*me/c/(\\d{5,})/(\\d{1,12})",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern SENDER_ID_LINE =
            Pattern.compile(
                    "(?:🆔|\\b(?:id|telegram\\s*id)\\s*[:=])\\s*(\\d{5,15})",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern SENDER_USERNAME_LINE =
            Pattern.compile("(?:🔗\\s*)?@([a-zA-Z][a-zA-Z0-9_]{3,31})");
    private static final Pattern SOURCE_LINE =
            Pattern.compile(
                    "(?:📍|\\b(?:manba|guruh|source)\\s*:?)\\s*[:\\-]?\\s*(.+)",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern PHONE_LINE =
            Pattern.compile(
                    "(?:📞|\\b(?:tel|telefon|raqam|phone)\\s*:?)\\s*[:\\-]?\\s*([^\\n]+)",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern HEADER_MARKER =
            Pattern.compile(
                    "yangi\\s+(?:taxi|taksi)\\s+so['ʻ’`]?rovi"
                            + "|yangi\\s+buyurtma"
                            + "|yangi\\s+zakaz"
                            + "|asl\\s+xabarga\\s+o['ʻ’`]?tish"
                            + "|zakazni\\s+yopish"
                            + "|tez\\s+top\\s+vip"
                            + "|bepul\\s+zakaz\\s+ochish"
                            + "|🧭\\s*yo['ʻ’`]?nalish"
                            + "|📍\\s*manba",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern BODY_START =
            Pattern.compile(
                    "^(?:💬|✉️|📝)?\\s*(?:(?:xabar|matn|e['ʻ’`]?lon|izoh|message)\\s*:)?\\s*(.*)$",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern FOOTER_STOP =
            Pattern.compile(
                    "^(?:🕒|⏰|🕐|🔗|https?://t\\.me/|t\\.me/|asl\\s+xabarga|zakazni\\s+yopish|\\[.+\\]|\\d{4}-\\d{2}-\\d{2}\\s+\\d{2}:\\d{2}|\\d{2}\\.\\d{2}\\.\\d{4}\\s+\\d{2}:\\d{2})",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern CANARY_CODE_PATTERN =
            Pattern.compile(
                    "(?:kod|ref|id|#)\\s*[:\\-]?\\s*([A-Z]{2,4}-?\\d{4,6})|\\b(PB-?\\d{4,6})\\b",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern TRAILING_PHONE_MASK = Pattern.compile("^[—–\\-*•.]+$");

    private AdCardParser() {}

    public static ParsedAdCard parse(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return new ParsedAdCard(false, null, null, null, null, null, null, "", null);
        }
        String cleaned = stripZeroWidth(Normalizer.normalize(rawText, Normalizer.Form.NFKC));

        String backlinkChat = null;
        Long backlinkMsgId = null;
        Matcher privMatcher = BACKLINK_PRIVATE.matcher(cleaned);
        if (privMatcher.find()) {
            backlinkChat = "c/" + privMatcher.group(1);
            backlinkMsgId = parseLongSafe(privMatcher.group(2));
        } else {
            Matcher pubMatcher = BACKLINK_PUBLIC.matcher(cleaned);
            if (pubMatcher.find()) {
                backlinkChat = pubMatcher.group(1);
                backlinkMsgId = parseLongSafe(pubMatcher.group(2));
            }
        }

        boolean hasHeader = HEADER_MARKER.matcher(cleaned).find();
        boolean hasCardStructure =
                hasHeader
                        || (cleaned.contains("💬")
                                && (cleaned.contains("📍")
                                        || cleaned.contains("🧭")
                                        || cleaned.contains("🆔")
                                        || backlinkMsgId != null));
        if (!hasCardStructure && backlinkMsgId == null) {
            return new ParsedAdCard(
                    false,
                    null,
                    null,
                    null,
                    null,
                    null,
                    PhoneExtractor.extractE164(cleaned).orElse(null),
                    rawText.trim(),
                    extractCanaryCode(cleaned));
        }

        Long senderId = null;
        Matcher idMatcher = SENDER_ID_LINE.matcher(cleaned);
        if (idMatcher.find()) {
            senderId = parseLongSafe(idMatcher.group(1));
        }

        String senderUsername = null;
        String sourceTitle = null;
        String phone = null;
        String bodyText = extractBody(cleaned);

        String[] lines = cleaned.split("\\R");
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (senderUsername == null
                    && (line.startsWith("🔗") || line.startsWith("@") || line.startsWith("👤"))) {
                Matcher uMatcher = SENDER_USERNAME_LINE.matcher(line);
                if (uMatcher.find()) {
                    String candidate = uMatcher.group(1);
                    if (!candidate.toLowerCase(Locale.ROOT).endsWith("bot")) {
                        senderUsername = candidate;
                    }
                }
            }
            if (sourceTitle == null
                    && (line.startsWith("📍")
                            || line.toLowerCase(Locale.ROOT).startsWith("manba:")
                            || line.toLowerCase(Locale.ROOT).startsWith("guruh:"))) {
                Matcher sMatcher = SOURCE_LINE.matcher(line);
                if (sMatcher.find()) {
                    String val =
                            sMatcher.group(1)
                                    .replaceFirst("^(?i)(?:manba|guruh|source)\\s*:?\\s*", "")
                                    .trim();
                    if (!val.isBlank()) {
                        sourceTitle = val.length() > 140 ? val.substring(0, 140) : val;
                    }
                }
            }
            if (phone == null
                    && (line.startsWith("📞")
                            || line.toLowerCase(Locale.ROOT).startsWith("tel:")
                            || line.toLowerCase(Locale.ROOT).startsWith("telefon:"))) {
                Matcher pMatcher = PHONE_LINE.matcher(line);
                if (pMatcher.find()) {
                    String rawPhone = pMatcher.group(1).trim();
                    if (!TRAILING_PHONE_MASK.matcher(rawPhone).matches()) {
                        phone = PhoneExtractor.extractE164(rawPhone).orElse(null);
                    }
                }
            }
        }

        if (phone == null && !bodyText.isBlank()) {
            phone = PhoneExtractor.extractE164(bodyText).orElse(null);
        }
        String effectiveBody = bodyText.isBlank() ? rawText.trim() : bodyText.trim();
        String canaryCode = extractCanaryCode(effectiveBody);
        if (canaryCode == null) {
            canaryCode = extractCanaryCode(cleaned);
        }
        return new ParsedAdCard(
                hasCardStructure,
                backlinkChat,
                backlinkMsgId,
                senderId,
                senderUsername,
                sourceTitle,
                phone,
                effectiveBody,
                canaryCode);
    }

    private static String extractBody(String cleaned) {
        String[] lines = cleaned.split("\\R");
        List<String> collected = new ArrayList<>();
        boolean inBody = false;
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (!inBody) {
                boolean explicitMarker =
                        line.startsWith("💬")
                                || line.toLowerCase(Locale.ROOT).startsWith("xabar:")
                                || line.toLowerCase(Locale.ROOT).startsWith("matn:")
                                || line.toLowerCase(Locale.ROOT).startsWith("e'lon:")
                                || line.toLowerCase(Locale.ROOT).startsWith("elon:");
                if (explicitMarker) {
                    inBody = true;
                    Matcher m = BODY_START.matcher(line);
                    if (m.matches()) {
                        String rest = m.group(1).trim();
                        if (!rest.isEmpty()) {
                            collected.add(rest);
                        }
                    }
                }
            } else {
                if (line.isEmpty()) {
                    if (!collected.isEmpty()) {
                        break;
                    }
                    continue;
                }
                if (FOOTER_STOP.matcher(line).find()) {
                    break;
                }
                collected.add(line);
            }
        }
        return String.join(" ", collected).trim();
    }

    private static String extractCanaryCode(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        Matcher m = CANARY_CODE_PATTERN.matcher(text);
        if (m.find()) {
            String code = m.group(2) != null ? m.group(2) : m.group(1);
            return code != null ? code.toUpperCase(Locale.ROOT).replace("-", "") : null;
        }
        return null;
    }

    private static Long parseLongSafe(String digits) {
        try {
            return Long.parseLong(digits);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static String stripZeroWidth(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        raw.codePoints()
                .filter(
                        cp ->
                                !(cp >= 0x200B && cp <= 0x200F)
                                        && cp != 0x2060
                                        && cp != 0xFEFF
                                        && cp != 0x00AD)
                .forEach(sb::appendCodePoint);
        return sb.toString();
    }

    public record ParsedAdCard(
            boolean cardDetected,
            String sourceBacklinkChat,
            Long sourceBacklinkMessageId,
            Long extractedSenderTelegramId,
            String extractedSenderUsername,
            String extractedSourceTitle,
            String extractedPhone,
            String extractedBodyText,
            String extractedCanaryCode) {}
}
