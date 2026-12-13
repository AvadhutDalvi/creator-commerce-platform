package com.creatorcommerce.platform.businessverification.repository;

import com.creatorcommerce.platform.businessverification.entity.ChecklistItem;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ChecklistItemRepository extends JpaRepository<ChecklistItem, UUID> {

    List<ChecklistItem> findAllByChecklistVersionIdOrderByDisplayOrderAsc(UUID checklistVersionId);

    List<ChecklistItem> findAllByChecklistVersionIdInOrderByChecklistVersionIdAscDisplayOrderAsc(
            Collection<UUID> checklistVersionIds
    );
}
