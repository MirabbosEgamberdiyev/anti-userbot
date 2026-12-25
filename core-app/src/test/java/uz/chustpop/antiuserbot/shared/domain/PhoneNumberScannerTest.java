package uz.chustpop.antiuserbot.shared.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import uz.chustpop.antiuserbot.shared.domain.PhoneNumberScanner.PhoneMatch;

/** Times, dates and counts stand next to phones in nearly every ad. */
class PhoneNumberScannerTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "+998 90 123 45 67",
                "20:00 +998 90 123 45 67",
                "18:00 +998 90 123 45 67",
                "18:50 90 123 45 67",
                "20.00 90 123-45-67",
                "26.12 20:00 (90) 123 45 67",
                "soat 20:00\n90 1234567",
                "20:00 901234567",
                "20:00 998901234567",
                "90 123 45 67 20:00",
                "+998 90 123 45 67, 18:30",
                "1 90 123 45 67",
                "9 0 1 2 3 4 5 6 7",
                "90 12 34 567",
                "20:00 901 23 45 67"
            })
    void findsThePhoneAndNothingElse(String text) {
        assertThat(PhoneNumberScanner.scan(text))
                .extracting(PhoneMatch::e164)
                .containsExactly("+998901234567");
    }

    @Test
    void findsBothPhonesAroundATime() {
        assertThat(PhoneNumberScanner.scan("90 123 45 67 18:30 +998 91 765 43 21"))
                .extracting(PhoneMatch::e164)
                .isEqualTo(List.of("+998901234567", "+998917654321"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "18:00 +998 90 123 45 67",
                "20:00 90 123 45 67",
                "18:50 12 123 45 67",
                "26.12 18:00 90-123-45-67"
            })
    void maskingLeavesNoReadablePhone(String text) {
        assertThat(PiiRedactor.maskPhones(text)).contains("*****67").doesNotContain("123");
    }
}
