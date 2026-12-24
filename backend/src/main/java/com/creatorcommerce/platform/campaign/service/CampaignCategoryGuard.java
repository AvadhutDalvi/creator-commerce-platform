package com.creatorcommerce.platform.campaign.service;

import com.creatorcommerce.platform.category.entity.Category;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class CampaignCategoryGuard {
    private final EntityManager em;

    public CampaignCategoryGuard(EntityManager em) {
        this.em = em;
    }

    Category activeCategory(UUID id) {
        try {
            Category category = em.find(Category.class, id, LockModeType.PESSIMISTIC_READ);
            if (category != null) {
                em.refresh(category, LockModeType.PESSIMISTIC_READ);
                if (category.isActive()) return category;
            }
        } catch (EntityNotFoundException ignored) {
            // A removed category is also an invalid selection.
        }
        throw new IllegalArgumentException("Select an active category");
    }
}
