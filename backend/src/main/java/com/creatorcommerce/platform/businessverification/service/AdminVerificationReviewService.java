package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.businessverification.dto.AdminVerificationReview.*;
import com.creatorcommerce.platform.businessverification.enums.VerificationApplicationStatus;
import com.creatorcommerce.platform.businessverification.repository.AdminVerificationReviewRepository;
import com.creatorcommerce.platform.businessverification.repository.AdminVerificationReviewRepository.Item;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class AdminVerificationReviewService {
    private final BusinessVerificationAdminActorResolver actors;
    private final AdminVerificationReviewRepository reviews;

    public AdminVerificationReviewService(BusinessVerificationAdminActorResolver actors,
                                          AdminVerificationReviewRepository reviews) {
        this.actors = actors;
        this.reviews = reviews;
    }

    public Page queue(int page, int size) {
        actors.requireAdmin();
        if (page < 0 || size < 1 || size > 100) {
            throw new IllegalArgumentException("Page must be non-negative and size must be between 1 and 100");
        }
        long total = reviews.countPending();
        return new Page(reviews.pending((long) page * size, size), page, size, total, Math.ceilDiv(total, (long) size));
    }

    public Detail detail(UUID applicationId) {
        actors.requireAdmin();
        var h = reviews.header(applicationId)
                .orElseThrow(() -> new ResourceNotFoundException("Pending verification application not found"));
        var items = reviews.items(applicationId, h);
        var snapshot = new Submission(h.submissionId(), h.number(), h.submittedAt(), h.checklistId(),
                h.version(), h.title(), items.stream().map(Item::requirement).toList(),
                items.stream().map(Item::evidence).filter(Objects::nonNull).toList());
        return new Detail(applicationId, VerificationApplicationStatus.PENDING, h.profile(), snapshot);
    }
}
