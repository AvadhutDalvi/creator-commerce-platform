package com.creatorcommerce.platform.campaign.dto;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.UUID;

public record CreateCampaignDraftRequest(
        String title, String description, UUID categoryId, long budgetMinor, String currency,
        int maxCreators, LocalDate startDate, LocalDate endDate
) {
    // Reject duplicate keys and coercion locally, without changing other controllers.
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    public CreateCampaignDraftRequest {
        title = trimmed(title, 200);
        description = trimmed(description, 5000);
        if (categoryId == null || !"INR".equals(currency) || budgetMinor < 1 || budgetMinor > 1_000_000_000L
                || maxCreators < 1 || maxCreators > 100 || startDate == null || endDate == null
                || startDate.getYear() < 1 || endDate.getYear() > 9999 || endDate.isBefore(startDate)) {
            throw invalid();
        }
    }

    public static CreateCampaignDraftRequest parse(byte[] body) {
        return fields(object(body, 8));
    }

    static JsonNode object(byte[] body, int size) {
        JsonNode node = object(body);
        if (node.size() != size) throw invalid();
        return node;
    }

    static JsonNode object(byte[] body) {
        try {
            JsonNode node = JSON.readTree(body);
            if (node == null || !node.isObject()) throw invalid();
            return node;
        } catch (JacksonException ex) {
            throw invalid();
        }
    }

    static CreateCampaignDraftRequest fields(JsonNode node) {
        long capacity = integer(node.path("maxCreators"));
        if (capacity > Integer.MAX_VALUE) throw invalid();
        return new CreateCampaignDraftRequest(text(node, "title"), text(node, "description"),
                uuid(text(node, "categoryId")), integer(node.path("budgetMinor")), text(node, "currency"),
                (int) capacity, date(text(node, "startDate")), date(text(node, "endDate")));
    }

    static long integer(JsonNode value) {
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 0) throw invalid();
        return value.longValue();
    }

    private static String text(JsonNode node, String key) {
        JsonNode value = node.path(key);
        if (!value.isString()) throw invalid();
        return value.stringValue();
    }

    private static String trimmed(String value, int max) {
        if (value == null || value.indexOf('\0') >= 0) throw invalid();
        int first = 0;
        int last = value.length();
        while (first < last && space(value.charAt(first))) first++;
        while (last > first && space(value.charAt(last - 1))) last--;
        String result = value.substring(first, last);
        if (result.isEmpty() || result.codePointCount(0, result.length()) > max
                || result.codePoints().anyMatch(c -> c >= 0xd800 && c <= 0xdfff)) throw invalid();
        return result;
    }

    private static boolean space(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == 0x85;
    }

    public static UUID uuid(String input) {
        try {
            UUID id = UUID.fromString(input);
            if (id.toString().equalsIgnoreCase(input)) return id;
        } catch (IllegalArgumentException ignored) {
            // Avoid returning raw input in a parser error.
        }
        throw invalid();
    }

    private static LocalDate date(String input) {
        if (!input.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw invalid();
        try {
            return LocalDate.parse(input);
        } catch (DateTimeParseException ex) {
            throw invalid();
        }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid campaign request");
    }
}
