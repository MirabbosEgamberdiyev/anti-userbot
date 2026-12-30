package uz.chustpop.antiuserbot.shared.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class GlobalExceptionHandlerSafeMessageTest {

    @Test
    void hidesInternalClassNamesEnumErrorsAndBlankMessages() {
        assertThat(GlobalExceptionHandler.safeMessage(new IllegalArgumentException((String) null)))
                .isEqualTo("Noto‘g‘ri so‘rov");
        assertThat(GlobalExceptionHandler.safeMessage(new IllegalArgumentException("  ")))
                .isEqualTo("Noto‘g‘ri so‘rov");
        assertThat(
                        GlobalExceptionHandler.safeMessage(
                                new IllegalArgumentException(
                                        "No enum constant uz.chustpop.antiuserbot.X.Y")))
                .isEqualTo("Noto‘g‘ri so‘rov");
        assertThat(
                        GlobalExceptionHandler.safeMessage(
                                new IllegalStateException(
                                        "Failed at uz.chustpop.antiuserbot.alerting.Foo.bar")))
                .isEqualTo("Noto‘g‘ri so‘rov");
    }

    @Test
    void keepsUserFacingMessageButRedactsSecretsAndCapsLength() {
        assertThat(
                        GlobalExceptionHandler.safeMessage(
                                new IllegalArgumentException("Idempotency-Key juda uzun")))
                .isEqualTo("Idempotency-Key juda uzun");
        String leaky = "Telefon +998901234567 noto'g'ri";
        assertThat(GlobalExceptionHandler.safeMessage(new IllegalArgumentException(leaky)))
                .doesNotContain("901234567");
        assertThat(
                        GlobalExceptionHandler.safeMessage(
                                        new IllegalArgumentException("x".repeat(1000)))
                                .length())
                .isLessThanOrEqualTo(203);
    }
}
