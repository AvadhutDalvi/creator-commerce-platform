package com.creatorcommerce.platform.businessverification.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "verification_submissions")
public class VerificationSubmission {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @Column(name = "verification_application_id", nullable = false, updatable = false)
    private UUID applicationId;
    @Column(name = "submission_number", nullable = false, updatable = false)
    private int submissionNumber;
    @Column(name = "submitted_by_user_id", nullable = false, updatable = false)
    private UUID submittedByUserId;
    @Column(name = "checklist_version_id", nullable = false, updatable = false)
    private UUID checklistVersionId;
    @Column(name = "submitted_at", nullable = false, updatable = false)
    private Instant submittedAt;
    @Column(nullable = false)
    private boolean finalized;

    @OneToMany(mappedBy = "submission", cascade = CascadeType.PERSIST)
    private List<VerificationSubmissionDocument> evidence = new ArrayList<>();

    protected VerificationSubmission() {}

    public VerificationSubmission(VerificationApplication application, Instant timestamp,
                                  List<VerificationDocument> documents) {
        application.requireModifiableDraft();
        applicationId = application.getId();
        submittedByUserId = application.getUser().getId();
        checklistVersionId = application.getChecklistVersion().getId();
        submissionNumber = 1;
        submittedAt = timestamp;
        for (var document : documents) {
            evidence.add(new VerificationSubmissionDocument(this, document));
        }
    }

    public void seal() {
        if (finalized || evidence.isEmpty()) {
            throw new IllegalStateException("Cannot finalize submission");
        }
        finalized = true;
    }

    public UUID getId() { return id; }
    public int getSubmissionNumber() { return submissionNumber; }
}
