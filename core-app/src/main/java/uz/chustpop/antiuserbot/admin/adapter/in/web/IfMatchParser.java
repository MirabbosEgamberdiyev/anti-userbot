package uz.chustpop.antiuserbot.admin.adapter.in.web;

import java.util.Optional;

final class IfMatchParser {

    private IfMatchParser() {}

    static Optional<Long> parse(String header) {
        if (header == null || header.isBlank()) {
            return Optional.empty();
        }
        String cleaned = header.trim();
        if (cleaned.startsWith("W/")) {
            cleaned = cleaned.substring(2).trim();
        }
        if (cleaned.startsWith("\"") && cleaned.endsWith("\"") && cleaned.length() >= 2) {
            cleaned = cleaned.substring(1, cleaned.length() - 1);
        }
        if ("*".equals(cleaned)) {
            return Optional.empty();
        }
        try {
            return Optional.of(Long.parseLong(cleaned));
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Invalid If-Match ETag version: " + header);
        }
    }
}
