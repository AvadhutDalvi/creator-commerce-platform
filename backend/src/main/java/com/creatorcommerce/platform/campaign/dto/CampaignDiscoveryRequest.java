package com.creatorcommerce.platform.campaign.dto;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

public record CampaignDiscoveryRequest(int page, int size, UUID categoryId, String search) {
    private static final Set<String> PARAMETERS = Set.of("page", "size", "categoryId", "search");

    // Mirror CreateCampaignDraftRequest.space(char) over all UTF-16 code units.
    // PostgreSQL btrim takes this exact character set, independent of locale.
    public static final String EDGE_SPACES = IntStream.rangeClosed(0, Character.MAX_VALUE)
            .filter(c -> Character.isWhitespace(c) || Character.isSpaceChar(c) || c == 0x85)
            .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();

    public CampaignDiscoveryRequest {
        if (page < 0 || size < 1 || size > 50 || (long) page * size > 10_000) throw invalid();
        if (search != null) search = normalize(search);
    }

    public static CampaignDiscoveryRequest parse(Map<String, String[]> params) {
        params.forEach((name, values) -> {
            if (!PARAMETERS.contains(name) || values.length != 1 || values[0] == null) throw invalid();
        });
        return new CampaignDiscoveryRequest(number(params.get("page"), 0), number(params.get("size"), 20),
                params.containsKey("categoryId") ? CreateCampaignDraftRequest.uuid(params.get("categoryId")[0]) : null,
                params.containsKey("search") ? params.get("search")[0] : null);
    }

    private static int number(String[] values, int fallback) {
        if (values == null) return fallback;
        String value = values[0];
        if (value.isEmpty() || !value.chars().allMatch(c -> c >= '0' && c <= '9')) throw invalid();
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ex) {
            throw invalid();
        }
    }

    private static String normalize(String value) {
        int first = 0;
        int last = value.length();
        while (first < last && EDGE_SPACES.indexOf(value.charAt(first)) >= 0) first++;
        while (last > first && EDGE_SPACES.indexOf(value.charAt(last - 1)) >= 0) last--;
        if (first == last) return null;
        String term = value.substring(first, last);
        if (term.codePointCount(0, term.length()) > 200 || term.codePoints().anyMatch(
                c -> Character.isISOControl(c) || c >= 0xd800 && c <= 0xdfff)) throw invalid();
        return term;
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid campaign discovery parameters");
    }
}
