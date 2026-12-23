package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.businessverification.dto.BusinessVerificationApplicationResponse;
import com.creatorcommerce.platform.businessverification.dto.BusinessVerificationCurrentResponse;
import com.creatorcommerce.platform.businessverification.entity.ChecklistItem;
import com.creatorcommerce.platform.businessverification.entity.VerificationApplication;
import com.creatorcommerce.platform.businessverification.entity.VerificationDecision;
import com.creatorcommerce.platform.businessverification.enums.ChecklistVersionStatus;
import com.creatorcommerce.platform.businessverification.enums.VerificationAccountType;
import com.creatorcommerce.platform.businessverification.enums.VerificationApplicationStatus;
import com.creatorcommerce.platform.businessverification.repository.ChecklistItemRepository;
import com.creatorcommerce.platform.businessverification.repository.VerificationApplicationRepository;
import com.creatorcommerce.platform.businessverification.repository.VerificationDecisionRepository;
import com.creatorcommerce.platform.businessverification.repository.VerificationDocumentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class BusinessVerificationQueryService {

    private final BusinessVerificationActorResolver actorResolver;
    private final VerificationApplicationRepository verificationApplicationRepository;
    private final ChecklistItemRepository checklistItemRepository;
    private final VerificationDocumentRepository verificationDocumentRepository;
    private final VerificationDecisionRepository verificationDecisionRepository;
    private final BusinessVerificationApplicationMapper mapper;

    public BusinessVerificationQueryService(
            BusinessVerificationActorResolver actorResolver,
            VerificationApplicationRepository verificationApplicationRepository,
            ChecklistItemRepository checklistItemRepository,
            VerificationDocumentRepository verificationDocumentRepository,
            VerificationDecisionRepository verificationDecisionRepository,
            BusinessVerificationApplicationMapper mapper
    ) {
        this.actorResolver = actorResolver;
        this.verificationApplicationRepository = verificationApplicationRepository;
        this.checklistItemRepository = checklistItemRepository;
        this.verificationDocumentRepository = verificationDocumentRepository;
        this.verificationDecisionRepository = verificationDecisionRepository;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BusinessVerificationCurrentResponse getCurrentApplication() {
        UUID businessProfileId = actorResolver.resolveBusinessOwnerForRead()
                .businessProfile()
                .getId();

        boolean verified = verificationApplicationRepository.existsByBusinessProfileIdAndAccountTypeAndStatus(
                businessProfileId,
                VerificationAccountType.BUSINESS,
                VerificationApplicationStatus.APPROVED
        );

        Optional<VerificationApplication> activeApplication =
                verificationApplicationRepository.findByBusinessProfileIdAndAccountTypeAndStatusIn(
                        businessProfileId,
                        VerificationAccountType.BUSINESS,
                        VerificationApplicationStatus.businessOpenStatuses()
                );

        boolean hasActiveApplication = activeApplication.isPresent();
        Optional<VerificationApplication> currentOptional = activeApplication.isPresent()
                ? activeApplication
                : verificationApplicationRepository.findFirstByBusinessProfileIdAndAccountTypeOrderByCreatedAtDescIdDesc(
                        businessProfileId,
                        VerificationAccountType.BUSINESS
                );

        boolean canCreateDraft = !verified && !hasActiveApplication;
        boolean checklistAvailable = checklistItemRepository.existsByChecklistVersion_Status(
                ChecklistVersionStatus.ACTIVE);

        if (currentOptional.isEmpty()) {
            return new BusinessVerificationCurrentResponse(
                    verified,
                    false,
                    canCreateDraft,
                    null,
                    null,
                    checklistAvailable
            );
        }

        VerificationApplication current = currentOptional.get();
        List<ChecklistItem> checklistItems = current.getChecklistVersion() == null
                ? List.of()
                : checklistItemRepository.findAllByChecklistVersionIdOrderByDisplayOrderAsc(
                        current.getChecklistVersion().getId());

        long documentCount = verificationDocumentRepository.countByVerificationApplicationId(current.getId());
        List<VerificationDecision> decisions = verificationDecisionRepository
                .findAllByVerificationApplicationIdOrderByCreatedAtAsc(current.getId());

        BusinessVerificationApplicationResponse applicationResponse = mapper.toApplicationResponse(
                current,
                checklistItems,
                documentCount,
                decisions
        );

        return new BusinessVerificationCurrentResponse(
                verified,
                hasActiveApplication,
                canCreateDraft,
                current.getStatus(),
                applicationResponse,
                checklistAvailable
        );
    }
}
