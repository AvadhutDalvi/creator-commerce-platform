package com.creatorcommerce.platform.businessverification.dto;

import com.creatorcommerce.platform.businessverification.enums.VerificationDecisionType;
import com.fasterxml.jackson.annotation.JsonCreator;
import tools.jackson.databind.JsonNode;

public record AdminVerificationDecisionRequest(VerificationDecisionType decision, String remarks) {
    // Explicit allowlist avoids scalar coercion and silent acceptance of client authority fields.
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static AdminVerificationDecisionRequest parse(JsonNode body) {
        if (body == null || !body.isObject() || !body.path("decision").isString()
                || body.size() != (body.has("remarks") ? 2 : 1)
                || (body.hasNonNull("remarks") && !body.get("remarks").isString())) {
            throw new IllegalArgumentException("Invalid decision request");
        }
        var outcome = switch (body.get("decision").stringValue()) {
            case "APPROVED" -> VerificationDecisionType.APPROVED;
            case "REJECTED" -> VerificationDecisionType.REJECTED;
            default -> throw new IllegalArgumentException("Unsupported decision");
        };
        return new AdminVerificationDecisionRequest(outcome,
                body.hasNonNull("remarks") ? body.get("remarks").stringValue() : null);
    }
}
