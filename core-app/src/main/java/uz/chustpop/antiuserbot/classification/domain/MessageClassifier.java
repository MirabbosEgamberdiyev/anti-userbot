package uz.chustpop.antiuserbot.classification.domain;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/** Deterministic rule-based classifier for CHUST TOSHKENT POP taxi group messages. */
public final class MessageClassifier {

    private static final List<Pattern> PASSENGER_PATTERNS =
            List.of(
                    Pattern.compile("\\bodam\\s+bor\\b"),
                    Pattern.compile("\\bkishi\\s+bor\\b"),
                    Pattern.compile("\\byo'?lovchi\\s+bor\\b"),
                    Pattern.compile("\\b[1-6]\\s*(?:ta)?\\s*(?:odam|kishi|yo'?lovchi|nafar)\\b"),
                    Pattern.compile(
                            "\\b(?:bitta|ikkita|uchta|to'?rtta|bir|ikki|uch|to'?rt)\\s+(?:odam|kishi|yo'?lovchi)\\b"),
                    Pattern.compile(
                            "\\b(?:ketaman|ketishim\\s+kerak|ketadigan\\s+odam|ketadigan\\s+bormi|ketadiganlar\\s+bormi)\\b"),
                    Pattern.compile("\\b(?:taksi|taxi|mashina|moshina)\\s+kerak\\b"),
                    Pattern.compile("\\bbosh\\s+mashina\\s+bormi\\b"),
                    Pattern.compile("\\bmashina\\s+bormi\\b"),
                    Pattern.compile("\\bjoy\\s+(?:bormi|kerak)\\b"),
                    Pattern.compile("\\bpochta\\s+emas\\b"),
                    // Russian (after transliteration): "есть человек", "нужна машина", "ищу такси"
                    Pattern.compile(
                            "\\b(?:est|yest)\\s+(?:[1-6]\\s+)?(?:chelovek[a-z]*|passajir[a-z]*)\\b"),
                    Pattern.compile("\\b[1-6]\\s*(?:chelovek[a-z]*|passajir[a-z]*)\\b"),
                    Pattern.compile(
                            "\\b(?:nujn[a-z]*|ishu|ishem)\\s+(?:mashin[a-z]*|taksi|taxi)\\b"),
                    Pattern.compile("\\b(?:mashin[a-z]*|taksi|taxi)\\s+nujn[a-z]*\\b"));

    private static final List<Pattern> DRIVER_PATTERNS =
            List.of(
                    Pattern.compile("\\bmashina\\s+bor\\b"),
                    Pattern.compile("\\bbosh\\s+mashina\\b"),
                    Pattern.compile("\\bbo'?sh\\s+mashina\\b"),
                    Pattern.compile("\\bjoy\\s+bor\\b"),
                    Pattern.compile(
                            "\\b(?:1|2|3|4|bitta|ikkita|uchta|to'?rtta)\\s*(?:ta)?\\s*(?:bosh\\s+)?joy\\b"),
                    Pattern.compile(
                            "\\b(?:ketamiz|yuramiz|chiqamiz|olib\\s+ketaman|odam\\s+olamiz|kishi\\s+olamiz|yo'?lovchi\\s+olamiz|olaman)\\b"),
                    Pattern.compile(
                            "\\b(?:cobalt|kobalt|gentra|jentra|lacetti|lasitti|nexia|neksiya|spark|matiz|damas|onix|monza|malibu|tracker|treker|byd|chery|kia|hyundai|gazel|fura|labo)\\b"),
                    Pattern.compile(
                            "\\b(?:komfort|konditsioner|salon\\s+bosh|bagaj\\s+bosh|tez\\s+yuramiz)\\b"),
                    // Russian: "есть место", "свободное место", "возьму пассажира", "выезжаем"
                    Pattern.compile("\\b(?:est|yest)\\s+(?:[1-4]\\s+)?mest[a-z]*\\b"),
                    Pattern.compile("\\b(?:svobodn[a-z]*|[1-4])\\s+mest[a-z]*\\b"),
                    Pattern.compile(
                            "\\b(?:vozmu|beru|zaberu)\\s+(?:passajir[a-z]*|lyudey|cheloveka)\\b"),
                    Pattern.compile("\\b(?:viezjaem|viezjayu|edem)\\b"));

    private static final List<Pattern> PARCEL_PATTERNS =
            List.of(
                    Pattern.compile("\\bpochta\\s+bor\\b"),
                    Pattern.compile("\\byuk\\s+bor\\b"),
                    Pattern.compile("\\bposilka\\b"),
                    Pattern.compile(
                            "\\b(?:dori|hujjat|sumka|karobka|pachka|kalit|telefon)\\s+(?:berib\\s+yubor[a-z']*|(?:yubor|ol)[a-z']*|bor)\\b"),
                    Pattern.compile("\\bpochta\\s+olib\\s+ketamiz\\b"),
                    // Russian: "передам посылку", "возьму посылку/груз"
                    Pattern.compile(
                            "\\b(?:peredam|voz[a-z]*|beru)\\s+(?:posilk[a-z]*|gruz[a-z]*|pochtu)\\b"),
                    Pattern.compile("\\b(?:posilk[a-z]*|gruz)\\s+(?:est|yest)\\b"));

    /** "2 kishi kerak", "yo'lovchi kerak": people are wanted, so the author is a driver. */
    private static final Pattern DRIVER_SEEKS_PASSENGERS =
            Pattern.compile(
                    "\\b(?:odam|kishi|yo'?lovchi|nafar)\\s+kerak\\b"
                            + "|\\b(?:nujen|nujn[a-z]*|ishu)\\s+(?:[1-6]\\s+)?"
                            + "(?:chelovek[a-z]*|passajir[a-z]*)\\b");

    /** "2 kishi, mashina kerak": a car is wanted, so the author is a passenger. */
    private static final Pattern CAR_WANTED =
            Pattern.compile("\\b(?:taksi|taxi|mashina|moshina)\\s+kerak\\b");

    /** Whole words only: "joy bormi" and "mashina bormi" are questions, not offers. */
    private static final Pattern EXPLICIT_DRIVER_OFFER =
            Pattern.compile("\\b(?:joy|mashina)\\s+bor\\b|olamiz|ketamiz|yuramiz");

    private static final Pattern PASSENGER_DRIVER_OVERRIDE =
            Pattern.compile("\\b(?:kerak|bo'?lsa\\s+yaxshi|bo'?lsa|bormi)\\b");

    private final ClassifierLexicon lexicon;
    private final List<Pattern> extraPassenger;
    private final List<Pattern> extraDriver;
    private final List<Pattern> extraParcel;

    public MessageClassifier() {
        this(ClassifierLexicon.defaults());
    }

    public MessageClassifier(ClassifierLexicon lexicon) {
        this.lexicon = lexicon;
        this.extraPassenger = ClassifierLexicon.toPatterns(lexicon.extraPassengerKeywords());
        this.extraDriver = ClassifierLexicon.toPatterns(lexicon.extraDriverKeywords());
        this.extraParcel = ClassifierLexicon.toPatterns(lexicon.extraParcelKeywords());
    }

    public ExtractedAdDetails classify(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return new ExtractedAdDetails(
                    MessageType.OTHER,
                    "UNKNOWN",
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    0L,
                    "");
        }
        String normalized = TextNormalizer.normalize(rawText);
        Optional<String> phone = PhoneExtractor.extractE164(rawText);
        String route = RouteExtractor.extractRoute(normalized, lexicon);
        Optional<Integer> passengerCount = RouteExtractor.extractPassengerCount(normalized);
        Optional<String> timeWindow = RouteExtractor.extractTimeWindow(normalized);

        String hashText = PhoneExtractor.stripPhonesForHashing(normalized);
        long simhash = SimHash64.compute(hashText);
        MessageType type = resolveType(normalized);

        return new ExtractedAdDetails(
                type, route, phone, passengerCount, timeWindow, simhash, hashText);
    }

    private MessageType resolveType(String normalized) {
        if (DRIVER_SEEKS_PASSENGERS.matcher(normalized).find()
                && !CAR_WANTED.matcher(normalized).find()) {
            return MessageType.DRIVER_OFFER;
        }
        boolean matchesPassenger =
                matchesAny(PASSENGER_PATTERNS, normalized)
                        || matchesAny(extraPassenger, normalized);
        boolean matchesDriver =
                matchesAny(DRIVER_PATTERNS, normalized) || matchesAny(extraDriver, normalized);
        boolean matchesParcel =
                matchesAny(PARCEL_PATTERNS, normalized) || matchesAny(extraParcel, normalized);

        if (matchesParcel && !matchesPassenger && !matchesDriver) {
            return MessageType.PARCEL;
        }
        if (matchesPassenger && !matchesDriver) {
            return MessageType.PASSENGER_AVAILABLE;
        }
        if (matchesPassenger && matchesDriver) {
            // e.g. "1 ta odam bor, cobalt bo'lsa yaxshi" vs "mashina bor 2 ta joy bor odam olamiz"
            boolean explicitDriverOffer = EXPLICIT_DRIVER_OFFER.matcher(normalized).find();
            if (!explicitDriverOffer && PASSENGER_DRIVER_OVERRIDE.matcher(normalized).find()) {
                return MessageType.PASSENGER_AVAILABLE;
            }
            return MessageType.DRIVER_OFFER;
        }
        if (matchesDriver) {
            return MessageType.DRIVER_OFFER;
        }
        if (matchesParcel) {
            return MessageType.PARCEL;
        }
        return MessageType.OTHER;
    }

    private static boolean matchesAny(List<Pattern> patterns, String text) {
        for (Pattern pattern : patterns) {
            if (pattern.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }
}
