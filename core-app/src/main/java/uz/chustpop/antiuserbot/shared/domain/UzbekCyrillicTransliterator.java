package uz.chustpop.antiuserbot.shared.domain;

import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic Uzbek Latin to Uzbek Cyrillic transliterator that preserves Telegram handles, URLs,
 * slash commands, brand names, and technical acronyms intact.
 */
public final class UzbekCyrillicTransliterator {

    private static final Pattern PROTECTED_TOKEN =
            Pattern.compile(
                    "(https?://\\S+|@[A-Za-z0-9_]{3,64}|/[a-z][a-z0-9_]{1,31}|#[A-Za-z0-9_-]{2,20}|\\b2FA\\b|\\b[A-Z0-9]{4,6}-[A-Z0-9]{4,6}\\b)");

    private static final Set<String> PRESERVED_WORDS =
            Set.of(
                    "PosbonOnlineBot",
                    "PosbonOnline",
                    "Telegram",
                    "TDLib",
                    "OTP",
                    "2FA",
                    "ID",
                    "VIP",
                    "CSV",
                    "Web",
                    "FAQ",
                    "HTTPS",
                    "HTTP",
                    "SIM",
                    "JWT",
                    "OWNER",
                    "ADMIN",
                    "CLIENT_ADMIN",
                    "CLIENT_VIEWER",
                    "PUBLIC",
                    "BAN",
                    "UNBAN",
                    "MUTE",
                    "UNMUTE",
                    "KICK",
                    "WATCH",
                    "UZ",
                    "RU",
                    "SimHash",
                    "A1",
                    "A2",
                    "A3",
                    "B1",
                    "B2",
                    "C1",
                    "C2",
                    "FP");

    private UzbekCyrillicTransliterator() {}

    public static String toCyrillic(String latin) {
        if (latin == null || latin.isEmpty()) {
            return latin;
        }
        StringBuilder out = new StringBuilder(latin.length() + 16);
        Matcher m = PROTECTED_TOKEN.matcher(latin);
        int cursor = 0;
        while (m.find()) {
            if (m.start() > cursor) {
                out.append(convertSegment(latin.substring(cursor, m.start())));
            }
            out.append(m.group());
            cursor = m.end();
        }
        if (cursor < latin.length()) {
            out.append(convertSegment(latin.substring(cursor)));
        }
        return out.toString();
    }

    private static String convertSegment(String segment) {
        StringBuilder out = new StringBuilder(segment.length() + 8);
        int len = segment.length();
        int i = 0;
        while (i < len) {
            char c = segment.charAt(i);
            if (isAsciiLetter(c)) {
                int start = i;
                while (i < len
                        && (isAsciiLetter(segment.charAt(i))
                                || segment.charAt(i) == '_'
                                || isApostrophe(segment.charAt(i)))) {
                    i++;
                }
                String word = segment.substring(start, i);
                if (PRESERVED_WORDS.contains(word)) {
                    out.append(word);
                } else {
                    out.append(convertWord(word));
                }
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static String convertWord(String word) {
        StringBuilder sb = new StringBuilder(word.length());
        int len = word.length();
        int i = 0;
        while (i < len) {
            char c = word.charAt(i);
            char next = (i + 1 < len) ? word.charAt(i + 1) : '\0';
            boolean upper = Character.isUpperCase(c);
            char lc = Character.toLowerCase(c);
            char lnext = Character.toLowerCase(next);

            // O' / G' (with ASCII ', curly ‘, curly ’, backtick `, or modifier ʻ)
            if ((lc == 'o' || lc == 'g') && isApostrophe(next)) {
                sb.append(lc == 'o' ? (upper ? 'Ў' : 'ў') : (upper ? 'Ғ' : 'ғ'));
                i += 2;
                continue;
            }
            // Digraphs: Sh, Ch, Yo, Yu, Ya, Ye, Ts
            if (lc == 's' && lnext == 'h') {
                sb.append(upper ? 'Ш' : 'ш');
                i += 2;
                continue;
            }
            if (lc == 'c' && lnext == 'h') {
                sb.append(upper ? 'Ч' : 'ч');
                i += 2;
                continue;
            }
            if (lc == 'y' && lnext == 'o') {
                sb.append(upper ? 'Ё' : 'ё');
                i += 2;
                continue;
            }
            if (lc == 'y' && lnext == 'u') {
                sb.append(upper ? 'Ю' : 'ю');
                i += 2;
                continue;
            }
            if (lc == 'y' && lnext == 'a') {
                sb.append(upper ? 'Я' : 'я');
                i += 2;
                continue;
            }
            if (lc == 'y' && lnext == 'e') {
                sb.append(upper ? 'Е' : 'е');
                i += 2;
                continue;
            }
            if (lc == 't' && lnext == 's') {
                sb.append(upper ? 'Ц' : 'ц');
                i += 2;
                continue;
            }
            // Word-initial E -> Э
            if (lc == 'e' && i == 0) {
                sb.append(upper ? 'Э' : 'э');
                i++;
                continue;
            }
            // Apostrophe inside word -> hard sign ъ
            if (isApostrophe(c)) {
                if (i > 0
                        && i + 1 < len
                        && isAsciiLetter(word.charAt(i - 1))
                        && isAsciiLetter(next)) {
                    sb.append('ъ');
                }
                i++;
                continue;
            }
            sb.append(mapSingleChar(lc, upper));
            i++;
        }
        return sb.toString();
    }

    private static char mapSingleChar(char lc, boolean upper) {
        char mapped =
                switch (lc) {
                    case 'a' -> 'а';
                    case 'b' -> 'б';
                    case 'd' -> 'д';
                    case 'e' -> 'е';
                    case 'f' -> 'ф';
                    case 'g' -> 'г';
                    case 'h' -> 'ҳ';
                    case 'i' -> 'и';
                    case 'j' -> 'ж';
                    case 'k' -> 'к';
                    case 'l' -> 'л';
                    case 'm' -> 'м';
                    case 'n' -> 'н';
                    case 'o' -> 'о';
                    case 'p' -> 'п';
                    case 'q' -> 'қ';
                    case 'r' -> 'р';
                    case 's' -> 'с';
                    case 't' -> 'т';
                    case 'u' -> 'у';
                    case 'v' -> 'в';
                    case 'x' -> 'х';
                    case 'y' -> 'й';
                    case 'z' -> 'з';
                    case 'c' -> 'с';
                    case 'w' -> 'в';
                    default -> lc;
                };
        return upper ? Character.toUpperCase(mapped) : mapped;
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static boolean isApostrophe(char c) {
        return c == '\'' || c == '‘' || c == '’' || c == '`' || c == 'ʻ' || c == 'ʼ';
    }
}
