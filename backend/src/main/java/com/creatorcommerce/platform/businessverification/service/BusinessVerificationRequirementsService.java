package com.creatorcommerce.platform.businessverification.service;

import com.creatorcommerce.platform.businessverification.dto.BusinessVerificationRequirementsResponse;
import com.creatorcommerce.platform.businessverification.entity.ChecklistVersion;
import com.creatorcommerce.platform.businessverification.entity.VerificationApplication;
import com.creatorcommerce.platform.businessverification.enums.ChecklistVersionStatus;
import com.creatorcommerce.platform.businessverification.enums.VerificationAccountType;
import com.creatorcommerce.platform.businessverification.enums.VerificationApplicationStatus;
import com.creatorcommerce.platform.businessverification.enums.VerificationRequirementsSource;
import com.creatorcommerce.platform.businessverification.exception.ActiveChecklistNotConfiguredException;
import com.creatorcommerce.platform.businessverification.repository.ChecklistItemRepository;
import com.creatorcommerce.platform.businessverification.repository.ChecklistVersionRepository;
import com.creatorcommerce.platform.businessverification.repository.VerificationApplicationRepository;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class BusinessVerificationRequirementsService {
    private final BusinessVerificationActorResolver actorResolver;
    private final VerificationApplicationRepository applications;
    private final ChecklistVersionRepository versions;
    private final ChecklistItemRepository items;

    public BusinessVerificationRequirementsService(
            BusinessVerificationActorResolver actorResolver,
            VerificationApplicationRepository applications,
            ChecklistVersionRepository versions,
            ChecklistItemRepository items
    ) {
        this.actorResolver = actorResolver;
        this.applications = applications;
        this.versions = versions;
        this.items = items;
    }

    @Transactional(readOnly = true)
    public BusinessVerificationRequirementsResponse getRequirements() {
        UUID profileId = actorResolver.resolveBusinessOwnerForRead().businessProfile().getId();
        // Follow current-status priority. A prior approval still prevents reapplication.
        var pinned = applications.findByBusinessProfileIdAndAccountTypeAndStatusIn(
                        profileId, VerificationAccountType.BUSINESS, VerificationApplicationStatus.businessOpenStatuses())
                .or(() -> applications.findFirstByBusinessProfileIdAndAccountTypeAndStatusOrderByCreatedAtDescIdDesc(
                        profileId, VerificationAccountType.BUSINESS, VerificationApplicationStatus.APPROVED));

        if (pinned.isPresent()) {
            VerificationApplication application = pinned.get();
            ChecklistVersion version = application.getChecklistVersion();
            if (version == null) {
                throw new ResourceConflictException("This verification application has no assigned checklist");
            }
            return requirements(version, application.getId());
        }

        ChecklistVersion active = versions.findByStatus(ChecklistVersionStatus.ACTIVE)
                .orElseThrow(() -> new ActiveChecklistNotConfiguredException(
                        "No active business verification checklist is configured"));
        return requirements(active, null);
    }

    private BusinessVerificationRequirementsResponse requirements(ChecklistVersion version, UUID applicationId) {
        var requirements = items.findAllByChecklistVersionIdOrderByDisplayOrderAsc(version.getId());
        if (requirements.isEmpty()) {
            if (applicationId != null) {
                throw new ResourceConflictException("The assigned verification checklist has no requirements");
            }
            throw new ActiveChecklistNotConfiguredException("Active business verification checklist has no items configured");
        }
        return new BusinessVerificationRequirementsResponse(
                applicationId == null ? VerificationRequirementsSource.ACTIVE_CHECKLIST
                        : VerificationRequirementsSource.APPLICATION_CHECKLIST,
                applicationId, version.getId(), version.getVersionNumber(), version.getTitle(), version.getDescription(),
                requirements.stream().map(item -> new BusinessVerificationRequirementsResponse.Item(
                        item.getDocumentType(), item.getDisplayName(), item.getDescription(),
                        item.isRequired(), item.getDisplayOrder())).toList());
    }
}
