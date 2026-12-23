package uz.chustpop.antiuserbot.classification.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ClassificationDomainTest {

    private final MessageClassifier classifier = new MessageClassifier();

    @Test
    void extractsLatinPassengerAdWithPhoneRouteAndCount() {
        ExtractedAdDetails details =
                classifier.classify(
                        "Odam bor 2 kishi Chustdan Toshkentga hozirga +998 90 123-45-67");
        assertThat(details.messageType()).isEqualTo(MessageType.PASSENGER_AVAILABLE);
        assertThat(details.route()).isEqualTo("CHUST->TOSHKENT");
        assertThat(details.normalizedPhone()).contains("+998901234567");
        assertThat(details.passengerCount()).contains(2);
        assertThat(details.timeWindow()).contains("HOZIR");
        assertThat(details.simhash()).isNotZero();
    }

    @Test
    void extractsCyrillicPassengerAdWithLocalPhoneFormat() {
        ExtractedAdDetails details =
                classifier.classify("Одам бор 1 киши Попдан Тошкентга соат 14:30 да 91 555 22 11");
        assertThat(details.messageType()).isEqualTo(MessageType.PASSENGER_AVAILABLE);
        assertThat(details.route()).isEqualTo("POP->TOSHKENT");
        assertThat(details.normalizedPhone()).contains("+998915552211");
        assertThat(details.passengerCount()).contains(1);
        assertThat(details.timeWindow()).contains("14:30");
    }

    @Test
    void simhashRemainsHighWhenPhoneOrPunctuationDiffersSlightly() {
        ExtractedAdDetails original =
                classifier.classify(
                        "Odam bor 2 ta kishi Chustdan Toshkentga hozir ketishga +998901234567");
        ExtractedAdDetails copied =
                classifier.classify(
                        "Odam bor 2 ta kishi Chustdan Toshkentga hozir ketishga! 90 123 45 67");
        double similarity = SimHash64.similarity(original.simhash(), copied.simhash());
        assertThat(similarity).isGreaterThanOrEqualTo(0.85);
    }

    @Test
    void classifiesDriverOfferAndParcelAccurately() {
        assertThat(
                        classifier
                                .classify("Chustdan Toshkentga mashina bor cobalt 2 ta joy bor")
                                .messageType())
                .isEqualTo(MessageType.DRIVER_OFFER);
        assertThat(
                        classifier
                                .classify("Popdan Toshkentga pochta bor kichik sumka 931112233")
                                .messageType())
                .isEqualTo(MessageType.PARCEL);
        assertThat(classifier.classify("Assalomu alaykum hammaga xayrli kun").messageType())
                .isEqualTo(MessageType.OTHER);
    }
}
