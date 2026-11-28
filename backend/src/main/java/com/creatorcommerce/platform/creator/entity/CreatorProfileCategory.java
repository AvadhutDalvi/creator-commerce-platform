
package com.creatorcommerce.platform.creator.entity;

import com.creatorcommerce.platform.category.entity.Category;
import jakarta.persistence.*;

@Entity
@Table(name = "creator_profile_categories")
public class CreatorProfileCategory {

    @EmbeddedId
    private CreatorProfileCategoryId id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @MapsId("creatorProfileId")
    @JoinColumn(name = "creator_profile_id", nullable = false)
    private CreatorProfile creatorProfile;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @MapsId("categoryId")
    @JoinColumn(name = "category_id", nullable = false)
    private Category category;

    protected CreatorProfileCategory() {
        // Required by JPA
    }

    public CreatorProfileCategory(
            CreatorProfile creatorProfile,
            Category category
    ) {
        this.creatorProfile = creatorProfile;
        this.category = category;

        this.id = new CreatorProfileCategoryId(
                creatorProfile.getId(),
                category.getId()
        );
    }

    public CreatorProfileCategoryId getId() {
        return id;
    }

    public CreatorProfile getCreatorProfile() {
        return creatorProfile;
    }

    public Category getCategory() {
        return category;
    }
}
