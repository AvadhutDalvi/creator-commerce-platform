
package com.creatorcommerce.platform.creator.repository;

import com.creatorcommerce.platform.creator.entity.CreatorProfileCategory;
import com.creatorcommerce.platform.creator.entity.CreatorProfileCategoryId;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface CreatorProfileCategoryRepository
        extends JpaRepository<CreatorProfileCategory, CreatorProfileCategoryId> {

    List<CreatorProfileCategory> findAllByCreatorProfileId(UUID creatorProfileId);

    void deleteAllByCreatorProfileId(UUID creatorProfileId);
}
