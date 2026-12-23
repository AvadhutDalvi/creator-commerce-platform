package com.creatorcommerce.platform.businessverification.entity;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "verification_submission_documents")
public class VerificationSubmissionDocument {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "submission_id", nullable = false, updatable = false)
    private VerificationSubmission submission;
    @Column(name = "verification_application_id", nullable = false, updatable = false)
    private UUID applicationId;
    @Column(name = "verification_document_id", nullable = false, updatable = false)
    private UUID documentId;
    @Column(name = "document_type", length = 60, nullable = false, updatable = false)
    private String documentType;

    protected VerificationSubmissionDocument() {}

    VerificationSubmissionDocument(VerificationSubmission submission, VerificationDocument document) {
        this.submission = submission;
        applicationId = document.getVerificationApplication().getId();
        documentId = document.getId();
        documentType = document.getDocumentType();
    }
}
