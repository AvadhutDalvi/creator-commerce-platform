
package com.creatorcommerce.platform.creator.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

@Embeddable
public class CreatorProfileCategoryId implements Serializable {

    @Column(name = "creator_profile_id")
    private UUID creatorProfileId;

    @Column(name = "category_id")
    private UUID categoryId;

    protected CreatorProfileCategoryId() {
        // Required by JPA
    }

    public CreatorProfileCategoryId(UUID creatorProfileId, UUID categoryId) {
        this.creatorProfileId = creatorProfileId;
        this.categoryId = categoryId;
    }

    public UUID getCreatorProfileId() {
        return creatorProfileId;
    }

    public UUID getCategoryId() {
        return categoryId;
    }

    @Override
    public boolean equals(Object object) {
        if (this == object) return true;
        if (!(object instanceof CreatorProfileCategoryId that)) return false;

        return Objects.equals(creatorProfileId, that.creatorProfileId)
                && Objects.equals(categoryId, that.categoryId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(creatorProfileId, categoryId);
    }
}
