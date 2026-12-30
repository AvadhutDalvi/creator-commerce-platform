package com.creatorcommerce.platform.campaign.repository;

import com.creatorcommerce.platform.campaign.dto.CampaignApplicationResponses.Created;
import com.creatorcommerce.platform.campaign.service.CampaignCreatorResolver.Creator;
import com.creatorcommerce.platform.campaign.service.CampaignPublicationTime.SubmissionTime;
import com.creatorcommerce.platform.common.exception.ResourceConflictException;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.UUID;

@Repository
public class CampaignApplicationRepository {
    private final JdbcTemplate jdbc;

    public CampaignApplicationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private record Publisher(UUID profile, UUID user) {}
    private record Account(UUID id, String role, boolean active) {}

    public void lockParticipants(UUID campaign, Creator creator) {
        // Match campaign writes first. Lock users in database order, then profiles in fixed table order.
        var publisher = jdbc.query("""
                SELECT c.business_profile_id, b.user_id FROM campaigns c
                JOIN business_profiles b ON b.id = c.business_profile_id
                WHERE c.id = ? FOR SHARE OF c
                """, (rs, row) -> new Publisher(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)), campaign)
                .stream().findFirst().orElseThrow(CampaignApplicationRepository::hidden);
        var accounts = jdbc.query("""
                SELECT id, role, is_active FROM users WHERE id IN (?, ?) ORDER BY id FOR SHARE
                """, (rs, row) -> new Account(rs.getObject(1, UUID.class), rs.getString(2), rs.getBoolean(3)),
                creator.userId(), publisher.user());
        if (accounts.stream().noneMatch(a -> a.id().equals(creator.userId()) && a.active() && "CREATOR".equals(a.role()))) {
            throw new AccessDeniedException("An active creator is required");
        }
        if (jdbc.queryForList("SELECT id FROM creator_profiles WHERE id = ? AND user_id = ? FOR SHARE",
                UUID.class, creator.profileId(), creator.userId()).isEmpty()) {
            throw new ResourceNotFoundException("Creator profile not found");
        }
        if (accounts.stream().noneMatch(a -> a.id().equals(publisher.user()) && a.active() && "BUSINESS_OWNER".equals(a.role()))
                || jdbc.queryForList("SELECT id FROM business_profiles WHERE id = ? AND user_id = ? FOR SHARE",
                UUID.class, publisher.profile(), publisher.user()).isEmpty()) throw hidden();
    }

    // No eligible row means hidden. An eligible row without a RETURNING row means only the targeted conflict.
    private static final String INSERT = "WITH eligible AS MATERIALIZED (SELECT c.id " + CampaignVisibility.VISIBLE + """
              AND c.id = ?), inserted AS (
                INSERT INTO applications(campaign_id, creator_profile_id, proposal_message, status,
                                         proposed_amount_minor, currency, applied_at, updated_at)
                SELECT id, ?, ?, 'PENDING', NULL, NULL, ?, ? FROM eligible WHERE true
                ON CONFLICT ON CONSTRAINT uq_applications_campaign_creator DO NOTHING
                RETURNING id, campaign_id, status, proposal_message, applied_at
            )
            SELECT i.* FROM eligible e LEFT JOIN inserted i ON true
            """;

    public Created insert(UUID campaign, UUID profile, String message, SubmissionTime time) {
        return jdbc.query(INSERT, (rs, row) -> {
            UUID id = rs.getObject("id", UUID.class);
            if (id == null) throw new ResourceConflictException("Campaign application already exists");
            return new Created(id, rs.getObject("campaign_id", UUID.class), rs.getString("status"),
                    rs.getString("proposal_message"), rs.getObject("applied_at", OffsetDateTime.class));
        }, CampaignVisibility.parameters(time.businessDate(), campaign, profile, message, time.instant(), time.instant()))
                .stream().findFirst().orElseThrow(CampaignApplicationRepository::hidden);
    }

    private static ResourceNotFoundException hidden() {
        return new ResourceNotFoundException("Campaign not found");
    }
}
