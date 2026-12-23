package uz.chustpop.antiuserbot.classification.domain;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Configurable vocabulary for routes and message types.
 *
 * <p>{@code cityAliases} maps a canonical city code (e.g. {@code TOSHKENT}) to word stems as they
 * appear after {@link TextNormalizer} (Latin, lowercase). A token matches when it starts with a
 * stem, so grammatical suffixes ({@code -dan}, {@code -ga}, {@code -ka}) are covered. Extra keyword
 * lists are plain phrases matched on word boundaries; they extend the built-in Uzbek and Russian
 * rules without code changes.
 */
public record ClassifierLexicon(
        Map<String, List<String>> cityAliases,
        List<String> extraPassengerKeywords,
        List<String> extraDriverKeywords,
        List<String> extraParcelKeywords) {

    public ClassifierLexicon {
        Map<String, List<String>> copy = new LinkedHashMap<>();
        if (cityAliases != null) {
            cityAliases.forEach(
                    (city, stems) -> {
                        if (city != null && stems != null && !stems.isEmpty()) {
                            copy.put(city.trim().toUpperCase(Locale.ROOT), normalizeAll(stems));
                        }
                    });
        }
        cityAliases = Map.copyOf(copy);
        extraPassengerKeywords = normalizeAll(extraPassengerKeywords);
        extraDriverKeywords = normalizeAll(extraDriverKeywords);
        extraParcelKeywords = normalizeAll(extraParcelKeywords);
    }

    /** Built-in vocabulary for the Chust / Pop ⇄ Toshkent group. */
    public static ClassifierLexicon defaults() {
        Map<String, List<String>> cities = new LinkedHashMap<>();
        cities.put("CHUST", List.of("chust", "olmos", "varzik", "karkidon", "g'ova", "gova"));
        cities.put("POP", List.of("pop", "sang", "pungon", "chorkesar", "uygursoy"));
        cities.put(
                "TOSHKENT",
                List.of(
                        "toshkent",
                        "tashkent",
                        "toshken",
                        "tashken",
                        "toshga",
                        "tashga",
                        "qoyliq",
                        "qo'yliq",
                        "chorsu",
                        "rohat"));
        return new ClassifierLexicon(cities, List.of(), List.of(), List.of());
    }

    /** Defaults merged with configured additions (configured city stems are appended). */
    public ClassifierLexicon mergedWith(ClassifierLexicon additions) {
        if (additions == null) {
            return this;
        }
        Map<String, List<String>> merged = new LinkedHashMap<>(cityAliases);
        additions.cityAliases.forEach(
                (city, stems) -> {
                    List<String> all = new ArrayList<>(merged.getOrDefault(city, List.of()));
                    stems.stream().filter(s -> !all.contains(s)).forEach(all::add);
                    merged.put(city, all);
                });
        return new ClassifierLexicon(
                merged,
                concat(extraPassengerKeywords, additions.extraPassengerKeywords),
                concat(extraDriverKeywords, additions.extraDriverKeywords),
                concat(extraParcelKeywords, additions.extraParcelKeywords));
    }

    /** City code for a normalized token, or {@code null}. Longest matching stem wins. */
    public String cityFor(String token) {
        String best = null;
        int bestLength = 0;
        for (Map.Entry<String, List<String>> entry : cityAliases.entrySet()) {
            for (String stem : entry.getValue()) {
                if (token.startsWith(stem) && stem.length() > bestLength) {
                    best = entry.getKey();
                    bestLength = stem.length();
                }
            }
        }
        return best;
    }

    static List<Pattern> toPatterns(List<String> phrases) {
        return phrases.stream()
                .map(p -> Pattern.compile("\\b" + Pattern.quote(p) + "\\b"))
                .toList();
    }

    private static List<String> normalizeAll(List<String> values) {
        if (values == null) {
            return List.of();
        }
        return values.stream()
                .filter(v -> v != null && !v.isBlank())
                .map(TextNormalizer::normalize)
                .filter(v -> !v.isBlank())
                .distinct()
                .toList();
    }

    private static List<String> concat(List<String> a, List<String> b) {
        List<String> all = new ArrayList<>(a);
        b.stream().filter(v -> !all.contains(v)).forEach(all::add);
        return all;
    }
}
