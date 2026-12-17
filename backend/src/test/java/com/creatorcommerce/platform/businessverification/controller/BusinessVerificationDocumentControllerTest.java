package com.creatorcommerce.platform.businessverification.controller;

import com.creatorcommerce.platform.businessverification.dto.DocumentUploadResult;
import com.creatorcommerce.platform.businessverification.enums.VerificationUploadOperationStatus;
import com.creatorcommerce.platform.businessverification.service.BusinessVerificationDocumentQueryService;
import com.creatorcommerce.platform.businessverification.service.BusinessVerificationDocumentService;
import com.creatorcommerce.platform.businessverification.storage.DocumentStorageService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.UUID;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class BusinessVerificationDocumentControllerTest {
    @ParameterizedTest
    @EnumSource(VerificationUploadOperationStatus.class)
    void reportsOnlySafeOperationFields(VerificationUploadOperationStatus state) throws Exception {
        var queries = mock(BusinessVerificationDocumentQueryService.class);
        var controller = new BusinessVerificationDocumentController(mock(BusinessVerificationDocumentService.class),
                queries, mock(DocumentStorageService.class));
        UUID app = UUID.randomUUID();
        UUID op = UUID.randomUUID();
        UUID document = state == VerificationUploadOperationStatus.COMPLETED ? UUID.randomUUID() : null;
        when(queries.status(app, op)).thenReturn(new DocumentUploadResult(op, state, document));
        MockMvcBuilders.standaloneSetup(controller).build()
                .perform(get("/api/business/verification/applications/{app}/upload-operations/{id}", app, op))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(3))
                .andExpect(jsonPath("$.data.operationId").value(op.toString()))
                .andExpect(jsonPath("$.data.status").value(state.name()))
                .andExpect(jsonPath("$.data.documentId").value(document == null ? null : document.toString()));
    }
}
