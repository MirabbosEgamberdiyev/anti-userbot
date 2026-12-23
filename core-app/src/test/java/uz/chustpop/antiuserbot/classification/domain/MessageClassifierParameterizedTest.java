package uz.chustpop.antiuserbot.classification.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class MessageClassifierParameterizedTest {

    private final MessageClassifier classifier = new MessageClassifier();

    @ParameterizedTest(name = "[{index}] {1} -> {0}")
    @MethodSource("adSamples")
    void classifiesIndividualSample(AdSample sample) {
        assertThat(classifier.classify(sample.text()).messageType())
                .as("Text: %s", sample.text())
                .isEqualTo(sample.expected());
    }

    @Test
    void overallAccuracyAcross320PlusSamplesExceeds95Percent() {
        List<AdSample> samples = adSamples().toList();
        assertThat(samples.size()).isGreaterThanOrEqualTo(300);
        long correct =
                samples.stream()
                        .filter(s -> classifier.classify(s.text()).messageType() == s.expected())
                        .count();
        double accuracy = (double) correct / samples.size();
        assertThat(accuracy).isGreaterThanOrEqualTo(0.95);
    }

    static Stream<AdSample> adSamples() {
        List<AdSample> list = new ArrayList<>();

        String[] passengerTemplates = {
            "Odam bor %s %s %s",
            "Одам бор %s %s %s",
            "%s 1 ta odam bor %s",
            "%s 2 kishi bor %s",
            "%s 3 ta yo'lovchi bor %s",
            "Kishi bor %s %s",
            "Киши бор %s %s",
            "%s ketaman mashina kerak %s",
            "%s кетиш керак 1 киши %s",
            "Bitta odam bor %s %s",
            "Ikkita odam %s %s",
            "Uchta odam bor %s %s",
            "%s taksi kerak 2 kishi %s",
            "%s такси керак %s",
            "Йўловчи бор %s %s",
            "Odam bor pochta emas %s %s"
        };
        String[] routes = {
            "Chustdan Toshkentga", "Popdan Toshkentga", "Toshkentdan Chustga",
            "Toshkentdan Popga", "Чустдан Тошкентга", "Попдан Тошкентга",
            "Тошкентдан Чустга", "Тошкентдан Попга"
        };
        String[] times = {
            "hozirga +998901112233", "ertalabga 91 222 33 44", "18:00 da 93-333-44-55",
            "kechqurunga 94 444 55 66", "tushda 99 555 66 77", "ertaga 88 777 88 99",
            "bugun 97 101 20 30", "soat 09:00 95 202 30 40"
        };

        // 16 * 8 = 128 passenger samples
        for (int i = 0; i < passengerTemplates.length; i++) {
            for (int j = 0; j < routes.length; j++) {
                String t = times[(i + j) % times.length];
                String text =
                        passengerTemplates[i].contains("%s %s %s")
                                ? passengerTemplates[i].formatted(routes[j], t, "tezda")
                                : passengerTemplates[i].formatted(routes[j], t);
                list.add(new AdSample(MessageType.PASSENGER_AVAILABLE, text));
            }
        }

        String[] driverTemplates = {
            "%s mashina bor 2 ta joy bor %s",
            "%s машина бор 3 та жой бор %s",
            "%s bosh mashina ketamiz %s",
            "%s cobalt ketadi 1 joy bor %s",
            "%s gentra olamiz %s",
            "%s damas yuramiz komfort %s",
            "%s lacetti salon bosh odam olamiz %s",
            "%s nexia 3 joy bor konditsioner %s",
            "%s onix hozir chiqamiz %s",
            "%s byd mashina bor ketamiz %s"
        };
        // 10 * 8 = 80 driver samples
        for (int i = 0; i < driverTemplates.length; i++) {
            for (int j = 0; j < routes.length; j++) {
                String text =
                        driverTemplates[i].formatted(routes[j], times[(i + j) % times.length]);
                list.add(new AdSample(MessageType.DRIVER_OFFER, text));
            }
        }

        String[] parcelTemplates = {
            "%s pochta bor kichkina sumka %s",
            "%s почта бор %s",
            "%s yuk bor karobka %s",
            "%s dori berib yuborish kerak %s",
            "%s hujjat berib yuborish %s",
            "%s posilka bor Qo'yliqqa %s",
            "%s kalit yuborish kerak %s",
            "%s telefon berib yuborish %s"
        };
        // 8 * 8 = 64 parcel samples
        for (int i = 0; i < parcelTemplates.length; i++) {
            for (int j = 0; j < routes.length; j++) {
                String text =
                        parcelTemplates[i].formatted(routes[j], times[(i + j) % times.length]);
                list.add(new AdSample(MessageType.PARCEL, text));
            }
        }

        String[] otherTemplates = {
            "Assalomu alaykum hammaga xayrli tong",
            "Ассалому алайкум яхшимисизлар",
            "Yo'l narxi qancha bo'lyapti bugun?",
            "Qo'yliqda pitak qayerda joylashgan?",
            "Raxmat aka yaxshi yetib oldik",
            "Guruh qoidalarini buzmanglar iltimos",
            "Qor yog'yaptimi dovonda?",
            "Kamchik dovoni ochiqmi hozir?",
            "Telefon qilsam ko'tarmayapsiz",
            "Salom",
            "OK",
            ""
        };
        // 12 * 5 = 60 other samples (total = 128 + 80 + 64 + 60 = 332 samples)
        for (int r = 0; r < 5; r++) {
            for (String tmpl : otherTemplates) {
                list.add(new AdSample(MessageType.OTHER, tmpl));
            }
        }

        return list.stream();
    }

    record AdSample(MessageType expected, String text) {}
}
