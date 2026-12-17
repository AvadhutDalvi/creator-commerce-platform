package com.creatorcommerce.platform.businessverification.dto;

import com.creatorcommerce.platform.businessverification.enums.VerificationApplicationStatus;

public record BusinessVerificationCurrentResponse(
        boolean verified,
        boolean hasActiveApplication,
        boolean canCreateDraft,
        VerificationApplicationStatus currentStatus,
        BusinessVerificationApplicationResponse application,
        boolean checklistAvailable
) {
}
