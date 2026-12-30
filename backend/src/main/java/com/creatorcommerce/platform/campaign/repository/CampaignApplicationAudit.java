package com.creatorcommerce.platform.campaign.repository;

import com.creatorcommerce.platform.campaign.dto.CampaignApplicationResponses.Created;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Repository
public class CampaignApplicationAudit {
    private final JdbcTemplate jdbc;

    public CampaignApplicationAudit(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(UUID actor, Created application) {
        try {
            int written = jdbc.update("""
                    INSERT INTO audit_events(actor_user_id, action, entity_type, entity_id, metadata, created_at)
                    VALUES (?, 'CAMPAIGN_APPLICATION_SUBMITTED', 'CAMPAIGN_APPLICATION', ?,
                            jsonb_build_object('campaignId', ?::uuid, 'status', 'PENDING'), ?)
                    """, actor, application.id(), application.campaignId(), application.appliedAt());
            if (written == 1) return;
        } catch (DataAccessException failure) {
            // Keep database diagnostics out of the response.
        }
        throw new IllegalStateException("Campaign application audit could not be recorded");
    }
}
