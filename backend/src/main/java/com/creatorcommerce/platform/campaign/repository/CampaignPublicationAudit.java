package com.creatorcommerce.platform.campaign.repository;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.UUID;

@Repository
public class CampaignPublicationAudit {
    private final JdbcTemplate jdbc;

    public CampaignPublicationAudit(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(UUID actor, UUID campaign, long previous, long resulting, OffsetDateTime publishedAt) {
        try {
            int written = jdbc.update("""
                    INSERT INTO audit_events(actor_user_id, action, entity_type, entity_id, metadata, created_at)
                    VALUES (?, 'CAMPAIGN_PUBLISHED', 'CAMPAIGN', ?,
                        jsonb_build_object('previousStatus', 'DRAFT', 'resultingStatus', 'PUBLISHED',
                            'previousVersion', ?::bigint, 'resultingVersion', ?::bigint), ?)
                    """, actor, campaign, previous, resulting, publishedAt);
            if (written == 1) return;
        } catch (DataAccessException failure) {
            // Keep database diagnostics out of the application error.
        }
        throw new IllegalStateException("Campaign publication audit could not be recorded");
    }
}
