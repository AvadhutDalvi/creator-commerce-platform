package com.creatorcommerce.platform.businessverification.repository;

import com.creatorcommerce.platform.businessverification.entity.VerificationDocument;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface VerificationDocumentRepository extends JpaRepository<VerificationDocument, UUID> {

    long countByVerificationApplicationId(UUID verificationApplicationId);

    @Query("""
            select d.verificationApplication.id, count(d)
            from VerificationDocument d
            where d.verificationApplication.id in :applicationIds
            group by d.verificationApplication.id
            """)
    List<Object[]> countByVerificationApplicationIds(@Param("applicationIds") Collection<UUID> applicationIds);
}
