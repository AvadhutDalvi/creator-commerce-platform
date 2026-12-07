package com.creatorcommerce.platform.social.repository;

import com.creatorcommerce.platform.social.entity.SocialOAuthTransaction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

public interface SocialOAuthTransactionRepository
        extends JpaRepository<SocialOAuthTransaction, String> {

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE social_oauth_transactions
            SET status = 'PROCESSING',
                processing_started_at = CURRENT_TIMESTAMP
            WHERE state_hash = :stateHash
              AND user_id = :userId
              AND status = 'PENDING'
              AND expires_at > CURRENT_TIMESTAMP
            """, nativeQuery = true)
    int consumePendingState(
            @Param("stateHash") String stateHash,
            @Param("userId") UUID userId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
        UPDATE social_oauth_transactions
        SET status = :terminalStatus,
            completed_at = CURRENT_TIMESTAMP
        WHERE state_hash = :stateHash
          AND status = 'PROCESSING'
        """, nativeQuery = true)
    int completeProcessingTransaction(
            @Param("stateHash") String stateHash,
            @Param("terminalStatus") String terminalStatus
    );

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE social_oauth_transactions
            SET status = 'CANCELLED',
                completed_at = CURRENT_TIMESTAMP
            WHERE user_id = :userId
              AND platform = 'YOUTUBE'
              AND status IN ('PENDING', 'PROCESSING')
            """, nativeQuery = true)
    int cancelOpenYouTubeTransactions(@Param("userId") UUID userId);
}
