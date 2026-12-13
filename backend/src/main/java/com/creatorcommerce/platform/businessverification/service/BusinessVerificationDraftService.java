package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.business.entity.BusinessProfile;
import com.creatorcommerce.platform.businessverification.dto.BusinessVerificationApplicationResponse;
import com.creatorcommerce.platform.businessverification.entity.ChecklistItem;
import com.creatorcommerce.platform.businessverification.entity.ChecklistVersion;
import com.creatorcommerce.platform.businessverification.entity.VerificationApplication;
import com.creatorcommerce.platform.businessverification.enums.ChecklistVersionStatus;
import com.creatorcommerce.platform.businessverification.enums.VerificationAccountType;
import com.creatorcommerce.platform.businessverification.enums.VerificationApplicationStatus;
import com.creatorcommerce.platform.businessverification.exception.ActiveChecklistNotConfiguredException;
import com.creatorcommerce.platform.businessverification.repository.ChecklistItemRepository;
import com.creatorcommerce.platform.businessverification.repository.ChecklistVersionRepository;
import com.creatorcommerce.platform.businessverification.repository.VerificationApplicationRepository;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

@Service
public class BusinessVerificationDraftService {

    private static final Set<VerificationApplicationStatus> ACTIVE_STATUSES = Set.of(
            VerificationApplicationStatus.DRAFT,
            VerificationApplicationStatus.PENDING
    );

    private static final Set<String> ACTIVE_APPLICATION_UNIQUE_CONSTRAINTS = Set.of(
            "uq_va_business_active_profile",
            "uq_verification_applications_pending_user"
    );

    private final BusinessVerificationActorResolver actorResolver;
    private final VerificationApplicationRepository verificationApplicationRepository;
    private final ChecklistVersionRepository checklistVersionRepository;
    private final ChecklistItemRepository checklistItemRepository;
    private final BusinessVerificationApplicationMapper mapper;

    public BusinessVerificationDraftService(
            BusinessVerificationActorResolver actorResolver,
            VerificationApplicationRepository verificationApplicationRepository,
            ChecklistVersionRepository checklistVersionRepository,
            ChecklistItemRepository checklistItemRepository,
            BusinessVerificationApplicationMapper mapper
    ) {
        this.actorResolver = actorResolver;
        this.verificationApplicationRepository = verificationApplicationRepository;
        this.checklistVersionRepository = checklistVersionRepository;
        this.checklistItemRepository = checklistItemRepository;
        this.mapper = mapper;
    }

    @Transactional
    public BusinessVerificationApplicationResponse createDraft() {
        BusinessVerificationActorResolver.ResolvedBusinessOwner actor =
                actorResolver.resolveBusinessOwnerForDraftCreation();
        BusinessProfile profile = actor.businessProfile();

        if (verificationApplicationRepository.findByBusinessProfileIdAndAccountTypeAndStatusIn(
                profile.getId(),
                VerificationAccountType.BUSINESS,
                ACTIVE_STATUSES
        ).isPresent()) {
            throw new ResourceConflictException("An active business verification application already exists");
        }

        if (verificationApplicationRepository.existsByBusinessProfileIdAndAccountTypeAndStatus(
                profile.getId(),
                VerificationAccountType.BUSINESS,
                VerificationApplicationStatus.APPROVED
        )) {
            throw new ResourceConflictException("Business is already verified");
        }

        ChecklistVersion activeChecklist = checklistVersionRepository.findByStatus(ChecklistVersionStatus.ACTIVE)
                .orElseThrow(() -> new ActiveChecklistNotConfiguredException(
                        "No active business verification checklist is configured"));

        List<ChecklistItem> checklistItems = checklistItemRepository
                .findAllByChecklistVersionIdOrderByDisplayOrderAsc(activeChecklist.getId());
        if (checklistItems.isEmpty()) {
            throw new ActiveChecklistNotConfiguredException(
                    "Active business verification checklist has no items configured");
        }

        VerificationApplication previousApplication = resolveEligiblePreviousApplication(profile);

        VerificationApplication draft = VerificationApplication.createBusinessDraft(
                actor.owner(),
                profile,
                activeChecklist,
                previousApplication
        );

        VerificationApplication saved;
        try {
            saved = verificationApplicationRepository.saveAndFlush(draft);
        } catch (DataIntegrityViolationException exception) {
            if (isActiveApplicationUniqueViolation(exception)) {
                throw new ResourceConflictException("An active business verification application already exists");
            }
            throw exception;
        }

        return mapper.toApplicationResponse(saved, checklistItems, 0L, List.of());
    }

    private VerificationApplication resolveEligiblePreviousApplication(BusinessProfile profile) {
        return verificationApplicationRepository
                .findFirstByBusinessProfileIdAndAccountTypeOrderByCreatedAtDesc(
                        profile.getId(),
                        VerificationAccountType.BUSINESS
                )
                .map(latest -> {
                    if (latest.getAccountType() != VerificationAccountType.BUSINESS
                            || latest.getBusinessProfile() == null
                            || !Objects.equals(latest.getBusinessProfile().getId(), profile.getId())) {
                        throw new IllegalStateException(
                                "Previous verification application does not belong to the business profile");
                    }
                    if (latest.getStatus() == VerificationApplicationStatus.REJECTED
                            || latest.getStatus() == VerificationApplicationStatus.NEEDS_CHANGES) {
                        return latest;
                    }
                    throw new ResourceConflictException(
                            "A new business verification draft cannot be created for current status "
                                    + latest.getStatus());
                })
                .orElse(null);
    }

    private static boolean isActiveApplicationUniqueViolation(DataIntegrityViolationException exception) {
        Throwable current = exception;
        while (current != null) {
            if (current instanceof ConstraintViolationException cve
                    && matchesActiveUniqueConstraint(cve.getConstraintName())) {
                return true;
            }
            if (current instanceof SQLException sqlException
                    && "23505".equals(sqlException.getSQLState())
                    && messageMentionsActiveUniqueConstraint(sqlException.getMessage())) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static boolean matchesActiveUniqueConstraint(String constraintName) {
        if (constraintName == null) {
            return false;
        }
        String normalized = constraintName.toLowerCase(Locale.ROOT);
        return ACTIVE_APPLICATION_UNIQUE_CONSTRAINTS.stream().anyMatch(normalized::contains);
    }

    private static boolean messageMentionsActiveUniqueConstraint(String message) {
        if (message == null) {
            return false;
        }
        String normalized = message.toLowerCase(Locale.ROOT);
        return ACTIVE_APPLICATION_UNIQUE_CONSTRAINTS.stream().anyMatch(normalized::contains);
    }
}
