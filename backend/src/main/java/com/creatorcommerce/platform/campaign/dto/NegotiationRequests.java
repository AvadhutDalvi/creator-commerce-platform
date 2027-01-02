package com.creatorcommerce.platform.campaign.dto;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.util.*;

import static com.creatorcommerce.platform.campaign.dto.CampaignDiscoveryRequest.EDGE_SPACES;

public final class NegotiationRequests {
    private NegotiationRequests() {}
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public record Item(String title, String description) {}
    public record Snapshot(int schemaVersion, List<Item> deliverables, String note) {
        public Snapshot { deliverables = List.copyOf(deliverables); }
        public String json() { return JSON.writeValueAsString(this); }
    }
    public record Proposal(UUID expectedCurrentOfferId, long amountMinor, int revisionLimit, Snapshot snapshot) {}
    public record Window(int page, int size, Integer beforeVersion) {
        public long offset() { return (long) page * size; }
    }

    public static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid negotiation request");
    }

    public static UUID id(String value) {
        try { return CreateCampaignDraftRequest.uuid(value); }
        catch (IllegalArgumentException ex) { throw invalid(); }
    }

    public static Window window(Map<String, String[]> params, boolean history) {
        var copy = new HashMap<>(params);
        var cursor = copy.remove("beforeVersion");
        Integer before = null;
        if (cursor != null) {
            if (!history || copy.containsKey("page") || cursor.length != 1 || !cursor[0].matches("[0-9]+")) throw invalid();
            try { before = Integer.valueOf(cursor[0]); }
            catch (NumberFormatException ex) { throw invalid(); }
            if (before < 1) throw invalid();
        }
        try {
            var page = CampaignApplicationPageRequest.parse(copy);
            return new Window(page.page(), page.size(), before);
        } catch (IllegalArgumentException ex) { throw invalid(); }
    }

    private static JsonNode object(byte[] bytes) {
        try {
            var decoded = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes));
            if (decoded.chars().anyMatch(c -> c == 0)) throw invalid();
            return CreateCampaignDraftRequest.object(bytes);
        } catch (CharacterCodingException | IllegalArgumentException ex) { throw invalid(); }
    }

    private static UUID expected(JsonNode root) {
        var node = root.path("expectedCurrentOfferId");
        if (!node.isString()) throw invalid();
        return id(node.stringValue());
    }

    public static UUID action(byte[] bytes) {
        var root = object(bytes);
        if (root.size() != 1) throw invalid();
        return expected(root);
    }

    public static Proposal proposal(byte[] bytes, boolean counter) {
        var root = object(bytes);
        int fields = 3 + (counter ? 1 : 0) + (root.has("note") ? 1 : 0);
        if (root.size() != fields) throw invalid();
        try {
            long amount = CreateCampaignDraftRequest.integer(root.path("amountMinor"));
            long revisions = CreateCampaignDraftRequest.integer(root.path("revisionLimit"));
            if (amount < 1 || revisions > 2) throw invalid();
            return new Proposal(counter ? expected(root) : null, amount, (int) revisions, snapshot(root));
        } catch (IllegalArgumentException ex) { throw invalid(); }
    }

    private static Snapshot snapshot(JsonNode root) {
        var array = root.path("deliverables");
        if (!array.isArray() || array.isEmpty() || array.size() > 10) throw invalid();
        var items = new ArrayList<Item>();
        for (var item : array) {
            if (!item.isObject() || item.size() != 2) throw invalid();
            items.add(new Item(text(item.path("title"), 200, true), text(item.path("description"), 2000, true)));
        }
        var note = root.get("note");
        return new Snapshot(1, items, note == null || note.isNull() ? null : text(note, 1000, false));
    }

    // Historical terms are disclosed only when the complete stored shape is recognized.
    public static Snapshot stored(String json) {
        if (json == null || json.length() > 150_000) return null;
        try {
            var node = CreateCampaignDraftRequest.object(json.getBytes(StandardCharsets.UTF_8));
            if (node.size() != 3 || !node.has("note") ||
                    CreateCampaignDraftRequest.integer(node.path("schemaVersion")) != 1) return null;
            var decoded = snapshot(node);
            return JSON.readTree(decoded.json()).equals(node) ? decoded : null;
        } catch (IllegalArgumentException ex) { return null; }
    }

    private static String text(JsonNode node, int max, boolean required) {
        if (!node.isString()) throw invalid();
        var s = node.stringValue().replace("\r\n", "\n").replace('\r','\n');
        if (s.codePoints().anyMatch(c -> c == 0 || c >= 0xd800 && c <= 0xdfff)) throw invalid();
        int start = 0, end = s.length();
        while (start < end && EDGE_SPACES.indexOf(s.charAt(start)) >= 0) start++;
        while (end > start && EDGE_SPACES.indexOf(s.charAt(end - 1)) >= 0) end--;
        if (end == start && !required) return null;
        var result = s.substring(start, end);
        if (result.isEmpty() || result.codePointCount(0, result.length()) > max ||
                result.chars().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\t')) throw invalid();
        return result;
    }
}
