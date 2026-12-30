package com.creatorcommerce.platform.campaign.dto;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

import static com.creatorcommerce.platform.campaign.dto.CampaignDiscoveryRequest.EDGE_SPACES;

public record CreateCampaignApplicationRequest(String message) {
    public CreateCampaignApplicationRequest {
        if (message != null) message = normalize(message);
    }

    public static CreateCampaignApplicationRequest parse(byte[] body) {
        try {
            var decoded = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(body));
            // A literal NUL is invalid JSON and can trigger Jackson's UTF-16/32 detection.
            // Pass the original bytes through so the shared parser still handles a UTF-8 BOM.
            if (decoded.chars().anyMatch(c -> c == 0)) throw invalid();
            var node = CreateCampaignDraftRequest.object(body);
            if (node.isEmpty()) return new CreateCampaignApplicationRequest(null);
            var value = node.get("message");
            if (node.size() != 1 || value == null || !(value.isNull() || value.isString())) throw invalid();
            return new CreateCampaignApplicationRequest(value.isNull() ? null : value.stringValue());
        } catch (CharacterCodingException | IllegalArgumentException ex) {
            throw invalid();
        }
    }

    private static String normalize(String input) {
        if (input.codePoints().anyMatch(c -> c == 0 || c >= 0xd800 && c <= 0xdfff)) throw invalid();
        String text = input.replace("\r\n", "\n").replace('\r', '\n');
        int first = 0, last = text.length();
        while (first < last && EDGE_SPACES.indexOf(text.charAt(first)) >= 0) first++;
        while (last > first && EDGE_SPACES.indexOf(text.charAt(last - 1)) >= 0) last--;
        if (first == last) return null;
        String result = text.substring(first, last);
        if (result.codePointCount(0, result.length()) > 1000 || result.chars().anyMatch(
                c -> Character.isISOControl(c) && c != '\t' && c != '\n')) throw invalid();
        return result;
    }

    public static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid campaign application request");
    }
}
