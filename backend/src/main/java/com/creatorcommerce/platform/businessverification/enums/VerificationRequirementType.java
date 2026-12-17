package com.creatorcommerce.platform.businessverification.enums;

public enum VerificationRequirementType {
    MANDATORY,
    OPTIONAL;

    public static VerificationRequirementType fromRequired(boolean required) {
        return required ? MANDATORY : OPTIONAL;
    }
}
