package com.creatorcommerce.platform.campaign.repository;

import com.creatorcommerce.platform.campaign.repository.NegotiationRepository.Row;
import com.creatorcommerce.platform.campaign.repository.OfferVersionRepository.Version;
import com.creatorcommerce.platform.campaign.service.NegotiationPolicy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class CampaignCommitmentRepository {
    private final JdbcTemplate db;
    public CampaignCommitmentRepository(JdbcTemplate db) { this.db = db; }

    // Separate READ COMMITTED statement after the campaign lock. Never multiply an amount by assent count.
    // Include former associations too. BOUND rejects any mismatch, including malformed evidence.
    // EXISTS keeps repeated matching submissions from multiplying a commitment.
    private static final String TOTAL = """
        SELECT count(*) slots, COALESCE(sum(v.amount_minor),0) money,
          count(*) FILTER (WHERE (
        """ + NegotiationRepository.AGREEMENT + " AND " + NegotiationRepository.CHAIN
            + " AND " + NegotiationRepository.BOUND + """
          ) IS NOT TRUE) invalid
        """ + NegotiationRepository.FROM + """
        WHERE n.status IN ('CONFIRMED','IN_PROGRESS','COMPLETED')
          AND (c.id=? OR EXISTS (
            SELECT FROM audit_events original
            WHERE original.entity_type='CAMPAIGN_APPLICATION'
              AND original.entity_id=a.id AND original.action='CAMPAIGN_APPLICATION_SUBMITTED'
              AND lower(original.metadata->>'campaignId')=?::text))
        """;

    public void check(Row row, Version candidate) {
        db.queryForObject(TOTAL,(rs,i) -> {
            if (rs.getLong("invalid")!=0) throw new IllegalStateException("Invalid campaign commitments");
            NegotiationPolicy.limits(row,rs.getLong("slots"),rs.getBigDecimal("money").toBigIntegerExact(),candidate.amount());
            return true;
        },row.binding().campaign(),row.binding().campaign());
    }
}
