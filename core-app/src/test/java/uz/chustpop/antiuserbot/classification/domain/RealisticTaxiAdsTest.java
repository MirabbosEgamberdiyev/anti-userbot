package uz.chustpop.antiuserbot.classification.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Hand-written, real-world style ads from Chust/Pop - Tashkent taxi groups (Uzbek Latin and
 * Cyrillic, Russian, emojis, obfuscated phone numbers). Only PASSENGER_AVAILABLE ads are
 * fingerprinted and protected against leaks, so passenger false negatives and false positives on
 * ordinary chat matter most.
 */
class RealisticTaxiAdsTest {

    private final MessageClassifier classifier = new MessageClassifier();

    static Stream<Arguments> ads() {
        return Stream.of(
                // --- passengers (Uzbek Latin)
                Arguments.of(
                        "Assalomu alaykum. Chustdan Toshkentga 2 kishi bor, ertalab 6 da. Tel: 90 123 45 67",
                        MessageType.PASSENGER_AVAILABLE,
                        "+998901234567"),
                Arguments.of(
                        "ODAM BOR!!! Popdan Toshkentga 1 kishi, ayol kishi oldi o'rindiq 📞 +998 (93) 555-12-34",
                        MessageType.PASSENGER_AVAILABLE,
                        "+998935551234"),
                Arguments.of(
                        "Toshkentdan Chustga 3ta odam bor bugun kechqurun. 9️⃣7️⃣ 7️⃣7️⃣7️⃣ 8️⃣8️⃣ 9️⃣9️⃣",
                        MessageType.PASSENGER_AVAILABLE,
                        "+998977778899"),
                Arguments.of(
                        "Odam bor Chust-Toshkent. Nomer: 9 0 1 2 3 4 5 6 7",
                        MessageType.PASSENGER_AVAILABLE,
                        "+998901234567"),
                Arguments.of(
                        "odam bor popdan tashkentga 90.123.45.67",
                        MessageType.PASSENGER_AVAILABLE,
                        "+998901234567"),
                Arguments.of(
                        "Chustdan Toshkentga ketadigan odam bor, mashina kerak. 9O-123-45-67",
                        MessageType.PASSENGER_AVAILABLE,
                        "+998901234567"),
                Arguments.of(
                        "Popdan Toshkentga 1 kishi bor 9O 1OO 2O 3O",
                        MessageType.PASSENGER_AVAILABLE,
                        "+998901002030"),
                Arguments.of(
                        "9 Oktyabr kuni Chustdan Toshkentga 2 kishi bor",
                        MessageType.PASSENGER_AVAILABLE,
                        null),
                Arguments.of(
                        "4ta odam Chustdan Toshkentga", MessageType.PASSENGER_AVAILABLE, null),
                Arguments.of("4kishi Popdan Toshkentga", MessageType.PASSENGER_AVAILABLE, null),
                Arguments.of("4та одам Чустдан Тошкентга", MessageType.PASSENGER_AVAILABLE, null),
                Arguments.of("Cobalt Toshkentga 4ta joy", MessageType.DRIVER_OFFER, null),
                // --- passengers (Uzbek Cyrillic)
                Arguments.of(
                        "Тошкентдан Чустга 3 киши бор бугун кечки 5 да ☎️ 97-777-88-99",
                        MessageType.PASSENGER_AVAILABLE,
                        "+998977778899"),
                Arguments.of(
                        "Одам бор Попдан Тошкентга 1 киши тел 99 876 54 32",
                        MessageType.PASSENGER_AVAILABLE,
                        "+998998765432"),
                // --- passengers (Russian)
                Arguments.of(
                        "Есть 2 человека из Чуста в Ташкент, звоните +998 91 234 56 78",
                        MessageType.PASSENGER_AVAILABLE,
                        "+998912345678"),
                Arguments.of(
                        "Чуст - Ташкент нужна машина, 1 человек, 99 876 54 32",
                        MessageType.PASSENGER_AVAILABLE,
                        "+998998765432"),
                // --- drivers
                Arguments.of(
                        "Chustdan Toshkentga Cobalt bor, 3 ta joy bor, komfort, konditsioner. 90 111 22 33",
                        MessageType.DRIVER_OFFER,
                        "+998901112233"),
                Arguments.of(
                        "Bo'sh mashina Toshkentdan Popga, 2 joy. Gentra. 94 333 22 11",
                        MessageType.DRIVER_OFFER,
                        "+998943332211"),
                Arguments.of(
                        "Mashina bor Toshkentga, odam kerak, 2 joy bor. 93 444 55 66",
                        MessageType.DRIVER_OFFER,
                        "+998934445566"),
                Arguments.of(
                        "Еду из Ташкента в Чуст, есть 3 места, Кобальт. 93 444 55 66",
                        MessageType.DRIVER_OFFER,
                        "+998934445566"),
                // --- drivers looking for passengers
                Arguments.of(
                        "Cobalt, Chustdan Toshkentga 1 ta odam kerak",
                        MessageType.DRIVER_OFFER,
                        null),
                Arguments.of(
                        "Gentra Popdan Toshkentga 2 kishi kerak",
                        MessageType.DRIVER_OFFER,
                        null),
                Arguments.of("Chustdan Toshkentga 2 kishi kerak", MessageType.DRIVER_OFFER, null),
                Arguments.of("3 ta odam kerak hozir yuraman", MessageType.DRIVER_OFFER, null),
                Arguments.of("Popdan Toshkentga yo'lovchi kerak", MessageType.DRIVER_OFFER, null),
                Arguments.of("2 киши керак кобалт Чустдан", MessageType.DRIVER_OFFER, null),
                Arguments.of("Нужен 1 человек из Чуста в Ташкент", MessageType.DRIVER_OFFER, null),
                // --- passengers asking for a car or a seat
                Arguments.of(
                        "Bo'sh mashina bormi Toshkentga",
                        MessageType.PASSENGER_AVAILABLE,
                        null),
                Arguments.of(
                        "Chustdan Toshkentga joy bormi",
                        MessageType.PASSENGER_AVAILABLE,
                        null),
                Arguments.of("2 ta joy kerak Toshkentga", MessageType.PASSENGER_AVAILABLE, null),
                Arguments.of("Жой борми Попдан Тошкентга", MessageType.PASSENGER_AVAILABLE, null),
                Arguments.of(
                        "2 kishi bor, mashina kerak Popdan Toshkentga",
                        MessageType.PASSENGER_AVAILABLE,
                        null),
                // --- parcels
                Arguments.of(
                        "Pochta bor Toshkentdan Chustga, kichik karobka. 90 765 43 21",
                        MessageType.PARCEL,
                        "+998907654321"),
                Arguments.of(
                        "Посылка есть из Ташкента в Поп 95 123 45 67",
                        MessageType.PARCEL,
                        "+998951234567"),
                // --- ordinary chat: must never be treated as an ad
                Arguments.of(
                        "Assalomu alaykum guruh a'zolari, bugun havo sovuq bo'ladi",
                        MessageType.OTHER,
                        null),
                Arguments.of("Kecha Toshkentga bordim, yo'l yaxshi ekan", MessageType.OTHER, null),
                Arguments.of("Admin, reklama berish narxi qancha?", MessageType.OTHER, null),
                Arguments.of(
                        "Toshkentda kvartira ijaraga beriladi 90 123 45 67",
                        MessageType.OTHER,
                        "+998901234567"),
                Arguments.of(
                        "Rahmat haydovchi akaga, yaxshi yetib keldik", MessageType.OTHER, null),
                Arguments.of(
                        "Chustda bugun bozor yopiq, 2024 yil 15 dekabr", MessageType.OTHER, null),
                Arguments.of("Karta raqami 8600 1234 5678 9012", MessageType.OTHER, null));
    }

    @ParameterizedTest(name = "[{index}] {1}: {0}")
    @MethodSource("ads")
    void classifiesRealWorldAdAndExtractsPhone(String text, MessageType type, String phone) {
        ExtractedAdDetails details = classifier.classify(text);
        assertThat(details.messageType()).as("type of: %s", text).isEqualTo(type);
        if (phone == null) {
            assertThat(details.normalizedPhone()).as("phone of: %s", text).isEmpty();
        } else {
            assertThat(details.normalizedPhone()).as("phone of: %s", text).contains(phone);
        }
    }
}
