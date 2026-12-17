package com.creatorcommerce.platform.businessverification.entity;

import com.creatorcommerce.platform.businessverification.dto.BusinessVerificationRequirementsResponse;
import com.creatorcommerce.platform.businessverification.dto.ChecklistItemSummaryResponse;
import com.creatorcommerce.platform.businessverification.enums.VerificationRequirementType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

class ChecklistItemTest {
    @ParameterizedTest
    @CsvSource({"true, MANDATORY", "false, OPTIONAL"})
    void bothViewsClassifyTheStoredFlag(boolean required, VerificationRequirementType expected) {
        var item = new ChecklistItem(new ChecklistVersion(1, "Test", null), "LEGACY", "Legacy", null, required, 1);
        var summary = new ChecklistItemSummaryResponse(null, "LEGACY", "Legacy", null, item.isRequired(), 1);
        var requirement = new BusinessVerificationRequirementsResponse.Item("LEGACY", "Legacy", null, item.isRequired(), 1);
        assertEquals(expected, summary.requirementType());
        assertEquals(expected, requirement.requirementType());
    }

    @Test
    void blankDocumentTypesAreInvalid() {
        var version = new ChecklistVersion(1, "Test", null);
        assertThrows(IllegalArgumentException.class, () -> new ChecklistItem(version, " ", "Test", null, true, 1));
        assertThrows(IllegalArgumentException.class, () -> new ChecklistItem(version, null, "Test", null, true, 1));
    }
}
