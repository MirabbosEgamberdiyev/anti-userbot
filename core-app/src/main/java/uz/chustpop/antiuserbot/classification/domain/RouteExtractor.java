package uz.chustpop.antiuserbot.classification.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts canonical taxi route pairs (e.g. CHUST->TOSHKENT) from normalized Uzbek/Russian text.
 */
public final class RouteExtractor {

    private static final ClassifierLexicon DEFAULT_LEXICON = ClassifierLexicon.defaults();

    private static final Pattern WORD = Pattern.compile("[a-z']+");
    private static final Set<String> RU_FROM_PREPOSITIONS = Set.of("iz", "ot", "s");
    private static final Set<String> RU_TO_PREPOSITIONS = Set.of("v", "vo", "do", "na");

    private RouteExtractor() {}

    public static String extractRoute(String normalizedText) {
        return extractRoute(normalizedText, DEFAULT_LEXICON);
    }

    /**
     * Canonical route such as {@code CHUST->TOSHKENT}. Uzbek case suffixes ({@code -dan} = from,
     * {@code -ga/-ka/-qa} = to) and Russian prepositions ({@code iz/ot/s} = from, {@code v/do/na} =
     * to) decide the direction; otherwise the order of appearance is used.
     */
    public static String extractRoute(String normalizedText, ClassifierLexicon lexicon) {
        if (normalizedText == null || normalizedText.isBlank()) {
            return "UNKNOWN";
        }
        String fromCity = null;
        String toCity = null;
        List<String> orderedCities = new ArrayList<>();
        String previousWord = "";

        Matcher matcher = WORD.matcher(normalizedText);
        while (matcher.find()) {
            String token = matcher.group();
            String city = lexicon.cityFor(token);
            if (city == null) {
                previousWord = token;
                continue;
            }
            boolean from = isFromSuffix(token) || RU_FROM_PREPOSITIONS.contains(previousWord);
            boolean to = isToSuffix(token) || RU_TO_PREPOSITIONS.contains(previousWord);
            if (from && fromCity == null) {
                fromCity = city;
            } else if (to && toCity == null) {
                toCity = city;
            }
            if (orderedCities.isEmpty() || !orderedCities.getLast().equals(city)) {
                orderedCities.add(city);
            }
            previousWord = token;
        }

        if (fromCity != null && toCity != null && !fromCity.equals(toCity)) {
            return fromCity + "->" + toCity;
        }
        if (fromCity != null && toCity == null) {
            String other = firstOther(orderedCities, fromCity);
            if (other != null) {
                return fromCity + "->" + other;
            }
        }
        if (toCity != null && fromCity == null) {
            String other = firstOther(orderedCities, toCity);
            if (other != null) {
                return other + "->" + toCity;
            }
        }
        if (orderedCities.size() >= 2) {
            return orderedCities.get(0) + "->" + orderedCities.get(1);
        }
        if (fromCity != null) {
            return fromCity + "->ANY";
        }
        if (toCity != null) {
            return "ANY->" + toCity;
        }
        if (orderedCities.size() == 1) {
            return orderedCities.getFirst();
        }
        return "UNKNOWN";
    }

    private static String firstOther(List<String> cities, String excluded) {
        for (String city : cities) {
            if (!city.equals(excluded)) {
                return city;
            }
        }
        return null;
    }

    private static boolean isFromSuffix(String token) {
        return token.endsWith("dan") || token.endsWith("tan");
    }

    private static boolean isToSuffix(String token) {
        return token.endsWith("ga") || token.endsWith("ka") || token.endsWith("qa");
    }

    public static Optional<Integer> extractPassengerCount(String normalizedText) {
        if (normalizedText == null || normalizedText.isBlank()) {
            return Optional.empty();
        }
        Matcher numMatcher =
                Pattern.compile(
                                "\\b([1-6])\\s*(?:ta)?\\s*(?:odam|kishi|yo'lovchi|yolovchi|nafar|kishimiz)\\b")
                        .matcher(normalizedText);
        if (numMatcher.find()) {
            return Optional.of(Integer.parseInt(numMatcher.group(1)));
        }
        if (normalizedText.contains("bitta odam")
                || normalizedText.contains("bir kishi")
                || normalizedText.contains("1 odam")) {
            return Optional.of(1);
        }
        if (normalizedText.contains("ikkita odam")
                || normalizedText.contains("ikki kishi")
                || normalizedText.contains("2 odam")) {
            return Optional.of(2);
        }
        if (normalizedText.contains("uchta odam")
                || normalizedText.contains("uch kishi")
                || normalizedText.contains("3 odam")) {
            return Optional.of(3);
        }
        if (normalizedText.contains("to'rtta odam")
                || normalizedText.contains("tortta odam")
                || normalizedText.contains("to'rt kishi")) {
            return Optional.of(4);
        }
        return Optional.empty();
    }

    public static Optional<String> extractTimeWindow(String normalizedText) {
        if (normalizedText == null || normalizedText.isBlank()) {
            return Optional.empty();
        }
        Matcher clockMatcher =
                Pattern.compile("\\b([01]?\\d|2[0-3]):([0-5]\\d)\\b").matcher(normalizedText);
        if (clockMatcher.find()) {
            return Optional.of(clockMatcher.group());
        }
        if (normalizedText.contains("hozir")) {
            return Optional.of("HOZIR");
        }
        if (normalizedText.contains("ertalab") || normalizedText.contains("sahar")) {
            return Optional.of("ERTALAB");
        }
        if (normalizedText.contains("tushda") || normalizedText.contains("obed")) {
            return Optional.of("TUSHDA");
        }
        if (normalizedText.contains("kechqurun")
                || normalizedText.contains("kechga")
                || normalizedText.contains("oqshom")) {
            return Optional.of("KECHQURUN");
        }
        if (normalizedText.contains("ertaga")) {
            return Optional.of("ERTAGA");
        }
        if (normalizedText.contains("bugun")) {
            return Optional.of("BUGUN");
        }
        return Optional.empty();
    }
}
