
package com.creatorcommerce.platform.category.repository;

import com.creatorcommerce.platform.category.entity.Category;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Set;
import java.util.UUID;

public interface CategoryRepository extends JpaRepository<Category, UUID> {

    List<Category> findAllByActiveTrueOrderByNameAsc();

    List<Category> findAllByIdInAndActiveTrue(Set<UUID> ids);

}
