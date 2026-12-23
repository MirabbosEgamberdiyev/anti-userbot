package uz.chustpop.antiuserbot.alerting.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class TelegramTextLimitsTest {

    private static String withoutWhitespace(String s) {
        return s.replaceAll("\\s+", "");
    }

    @Test
    void shortTextIsOneUnchangedPart() {
        assertThat(TelegramTextLimits.chunks("Salom")).containsExactly("Salom");
        assertThat(TelegramTextLimits.chunks("")).containsExactly("");
        assertThat(TelegramTextLimits.chunks(null)).containsExactly("");
    }

    @Test
    void longWordyTextSplitsUnderTheLimitWithoutLosingContent() {
        String text = "manba-nomi kanal ".repeat(800); // 13,600 chars
        List<String> parts = TelegramTextLimits.chunks(text);

        assertThat(parts).hasSizeGreaterThan(3);
        assertThat(parts)
                .allSatisfy(
                        p -> {
                            assertThat(p.length())
                                    .isLessThanOrEqualTo(TelegramTextLimits.CHUNK_CHARS);
                            assertThat(p).isNotBlank();
                        });
        assertThat(withoutWhitespace(String.join("", parts))).isEqualTo(withoutWhitespace(text));
        // Cut at word boundaries: no part starts or ends inside a word.
        assertThat(parts)
                .allSatisfy(p -> assertThat(p.strip()).startsWith("manba-nomi").endsWith("kanal"));
    }

    @Test
    void prefersLineBreaks() {
        String line = "x".repeat(99) + "\n";
        String text = line.repeat(100); // 10,000 chars in 100-char lines
        List<String> parts = TelegramTextLimits.chunks(text);

        assertThat(parts)
                .allSatisfy(p -> assertThat(p.split("\n")).allMatch(l -> l.length() == 99));
        // Re-joined at the line breaks that were cut, the text is exactly the original.
        assertThat(String.join("\n", parts).strip()).isEqualTo(text.strip());
    }

    @Test
    void textWithoutAnyBreakIsHardCutAndKeptWhole() {
        String text = "A".repeat(10_000);
        List<String> parts = TelegramTextLimits.chunks(text);

        assertThat(parts).hasSize(3);
        assertThat(parts.get(0)).hasSize(TelegramTextLimits.CHUNK_CHARS);
        assertThat(String.join("", parts)).isEqualTo(text);
    }

    @Test
    void neverSplitsAnEmojiSurrogatePair() {
        String text = "a".repeat(TelegramTextLimits.CHUNK_CHARS - 1) + "😀" + "b".repeat(100);
        List<String> parts = TelegramTextLimits.chunks(text);

        assertThat(parts).hasSize(2);
        assertThat(Character.isHighSurrogate(parts.get(0).charAt(parts.get(0).length() - 1)))
                .isFalse();
        assertThat(parts.get(1)).startsWith("😀");
        assertThat(String.join("", parts)).isEqualTo(text);
    }

    @Test
    void whitespaceOnlyStretchesNeverBecomeEmptyMessages() {
        // Leading blanks used to produce an empty first part, which Telegram rejects with 400.
        String text = " ".repeat(5_000) + "matn " + " ".repeat(5_000) + "oxiri";
        List<String> parts = TelegramTextLimits.chunks(text);

        assertThat(parts).containsExactly("matn", "oxiri");
    }

    @Test
    void truncateKeepsEditsWithinTheLimit() {
        assertThat(TelegramTextLimits.truncate("qisqa")).isEqualTo("qisqa");
        String exact = "z".repeat(TelegramTextLimits.MAX_MESSAGE_CHARS);
        assertThat(TelegramTextLimits.truncate(exact)).isSameAs(exact);

        String cut = TelegramTextLimits.truncate("y".repeat(5_000));
        assertThat(cut.length()).isLessThanOrEqualTo(TelegramTextLimits.MAX_MESSAGE_CHARS);
        assertThat(cut).endsWith("(qisqartirildi)");

        String emojiAtCut = "e".repeat(4_078) + "😀😀😀😀😀😀😀😀😀😀";
        String t = TelegramTextLimits.truncate(emojiAtCut);
        assertThat(t.length()).isLessThanOrEqualTo(TelegramTextLimits.MAX_MESSAGE_CHARS);
        assertThat(t.codePoints().noneMatch(cp -> cp >= 0xD800 && cp <= 0xDFFF)).isTrue();
    }
}
