package uz.chustpop.antiuserbot.alerting.domain;

import java.util.ArrayList;
import java.util.List;

/** Telegram Bot API text limits: a message may hold at most 4096 characters. */
public final class TelegramTextLimits {

    public static final int MAX_MESSAGE_CHARS = 4096;
    static final int CHUNK_CHARS = 3900;
    private static final String TRUNCATION_MARK = "\n…(qisqartirildi)";

    private TelegramTextLimits() {}

    /** Splits text into parts of at most {@value #CHUNK_CHARS} chars, preferring line breaks. */
    public static List<String> chunks(String text) {
        List<String> parts = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            parts.add("");
            return parts;
        }
        String remaining = text;
        while (remaining.length() > CHUNK_CHARS) {
            int cut = remaining.lastIndexOf('\n', CHUNK_CHARS);
            if (cut < CHUNK_CHARS / 2) {
                cut = remaining.lastIndexOf(' ', CHUNK_CHARS);
            }
            if (cut < CHUNK_CHARS / 2) {
                cut = CHUNK_CHARS;
            }
            if (Character.isHighSurrogate(remaining.charAt(cut - 1))) {
                cut--;
            }
            String part = remaining.substring(0, cut).stripTrailing();
            // A whitespace-only stretch would become an empty message, which Telegram rejects.
            if (!part.isEmpty()) {
                parts.add(part);
            }
            remaining = remaining.substring(cut).stripLeading();
        }
        if (!remaining.isEmpty()) {
            parts.add(remaining);
        }
        return parts;
    }

    /** Truncates to the Telegram limit (used for edits, which cannot be split). */
    public static String truncate(String text) {
        if (text == null || text.length() <= MAX_MESSAGE_CHARS) {
            return text;
        }
        int cut = MAX_MESSAGE_CHARS - TRUNCATION_MARK.length();
        if (Character.isHighSurrogate(text.charAt(cut - 1))) {
            cut--;
        }
        return text.substring(0, cut) + TRUNCATION_MARK;
    }
}
