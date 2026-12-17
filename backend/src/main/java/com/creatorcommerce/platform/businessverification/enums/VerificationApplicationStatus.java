package com.creatorcommerce.platform.businessverification.enums;

import java.util.Set;

public enum VerificationApplicationStatus {
    DRAFT,
    PENDING,
    APPROVED,
    REJECTED,
    NEEDS_CHANGES;

    private static final Set<VerificationApplicationStatus> BUSINESS_OPEN_STATUSES =
            Set.of(DRAFT, PENDING, NEEDS_CHANGES);

    public static Set<VerificationApplicationStatus> businessOpenStatuses() {
        return BUSINESS_OPEN_STATUSES;
    }
}
