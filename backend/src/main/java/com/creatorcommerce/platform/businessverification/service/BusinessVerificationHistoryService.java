package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.businessverification.dto.BusinessVerificationApplicationResponse;
import com.creatorcommerce.platform.businessverification.entity.ChecklistItem;
import com.creatorcommerce.platform.businessverification.entity.VerificationApplication;
import com.creatorcommerce.platform.businessverification.entity.VerificationDecision;
import com.creatorcommerce.platform.businessverification.enums.VerificationAccountType;
import com.creatorcommerce.platform.businessverification.repository.ChecklistItemRepository;
import com.creatorcommerce.platform.businessverification.repository.VerificationApplicationRepository;
import com.creatorcommerce.platform.businessverification.repository.VerificationDecisionRepository;
import com.creatorcommerce.platform.businessverification.repository.VerificationDocumentRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class BusinessVerificationHistoryService {

    private final BusinessVerificationActorResolver actorResolver;
    private final VerificationApplicationRepository verificationApplicationRepository;
    private final ChecklistItemRepository checklistItemRepository;
    private final VerificationDocumentRepository verificationDocumentRepository;
    private final VerificationDecisionRepository verificationDecisionRepository;
    private final BusinessVerificationApplicationMapper mapper;

    public BusinessVerificationHistoryService(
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
    public List<BusinessVerificationApplicationResponse> getApplicationHistory() {
        UUID businessProfileId = actorResolver.resolveBusinessOwnerForRead()
                .businessProfile()
                .getId();

        List<VerificationApplication> applications =
                verificationApplicationRepository.findAllByBusinessProfileIdAndAccountTypeOrderByCreatedAtDescIdDesc(
                        businessProfileId,
                        VerificationAccountType.BUSINESS
                );

        if (applications.isEmpty()) {
            return List.of();
        }

        List<UUID> applicationIds = applications.stream()
                .map(VerificationApplication::getId)
                .toList();

        Set<UUID> checklistVersionIds = new LinkedHashSet<>();
        for (VerificationApplication application : applications) {
            if (application.getChecklistVersion() != null) {
                checklistVersionIds.add(application.getChecklistVersion().getId());
            }
        }

        Map<UUID, List<ChecklistItem>> itemsByVersionId = loadItemsByVersionId(checklistVersionIds);
        Map<UUID, List<VerificationDecision>> decisionsByApplicationId = loadDecisionsByApplicationId(applicationIds);
        Map<UUID, Long> documentCountsByApplicationId = loadDocumentCountsByApplicationId(applicationIds);

        return applications.stream()
                .map(application -> {
                    UUID versionId = application.getChecklistVersion() != null
                            ? application.getChecklistVersion().getId()
                            : null;
                    List<ChecklistItem> items = versionId == null
                            ? List.of()
                            : itemsByVersionId.getOrDefault(versionId, List.of());
                    long documentCount = documentCountsByApplicationId.getOrDefault(application.getId(), 0L);
                    List<VerificationDecision> decisions =
                            decisionsByApplicationId.getOrDefault(application.getId(), List.of());
                    return mapper.toApplicationResponse(application, items, documentCount, decisions);
                })
                .toList();
    }

    private Map<UUID, List<ChecklistItem>> loadItemsByVersionId(Set<UUID> versionIds) {
        if (versionIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, List<ChecklistItem>> grouped = new HashMap<>();
        List<ChecklistItem> items = checklistItemRepository
                .findAllByChecklistVersionIdInOrderByChecklistVersionIdAscDisplayOrderAsc(versionIds);
        for (ChecklistItem item : items) {
            UUID versionId = item.getChecklistVersion().getId();
            grouped.computeIfAbsent(versionId, ignored -> new ArrayList<>()).add(item);
        }
        return grouped;
    }

    private Map<UUID, List<VerificationDecision>> loadDecisionsByApplicationId(List<UUID> applicationIds) {
        Map<UUID, List<VerificationDecision>> grouped = new HashMap<>();
        List<VerificationDecision> decisions = verificationDecisionRepository
                .findAllByVerificationApplicationIdInOrderByCreatedAtAsc(applicationIds);
        for (VerificationDecision decision : decisions) {
            UUID applicationId = decision.getVerificationApplication().getId();
            grouped.computeIfAbsent(applicationId, ignored -> new ArrayList<>()).add(decision);
        }
        return grouped;
    }

    private Map<UUID, Long> loadDocumentCountsByApplicationId(List<UUID> applicationIds) {
        Map<UUID, Long> counts = new HashMap<>();
        for (Object[] row : verificationDocumentRepository.countByVerificationApplicationIds(applicationIds)) {
            UUID applicationId = (UUID) row[0];
            Long count = (Long) row[1];
            counts.put(applicationId, count);
        }
        return counts;
    }
}
