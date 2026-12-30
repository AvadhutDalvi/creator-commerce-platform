package com.creatorcommerce.platform.campaign.repository;

import com.creatorcommerce.platform.campaign.dto.CampaignApplicationPageRequest;
import com.creatorcommerce.platform.campaign.dto.CampaignApplicationResponses.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.creatorcommerce.platform.campaign.dto.CampaignDiscoveryRequest.EDGE_SPACES;

@Repository
public class CampaignApplicationQueryRepository {
    private static final String FIELDS = "SELECT a.id, a.campaign_id, a.status, a.applied_at, ";
    private static final String ORDER = " ORDER BY a.applied_at DESC, a.id DESC LIMIT ? OFFSET ?";
    private static final String CREATOR = FIELDS + """
            c.title, CASE WHEN u.is_active AND u.role = 'BUSINESS_OWNER' THEN b.business_name END AS business_name
            """;
    private static final String PERSONAL = """
            FROM applications a
            LEFT JOIN campaigns c ON c.id = a.campaign_id
            LEFT JOIN business_profiles b ON b.id = c.business_profile_id
            LEFT JOIN users u ON u.id = b.user_id
            WHERE a.creator_profile_id = ?
            """;
    private static final String BUSINESS = FIELDS + """
            p.username, p.profile_image_url, (u.is_active AND u.role = 'CREATOR') AS presentable
            """;
    private static final String OWNED = """
            FROM applications a JOIN campaigns c ON c.id = a.campaign_id
            LEFT JOIN creator_profiles p ON p.id = a.creator_profile_id
            LEFT JOIN users u ON u.id = p.user_id
            WHERE c.business_profile_id = ? AND a.campaign_id = ?
            """;

    private final JdbcTemplate jdbc;

    public CampaignApplicationQueryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean owns(UUID profile, UUID campaign) {
        return jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM campaigns WHERE business_profile_id = ? AND id = ?)",
                Boolean.class, profile, campaign);
    }

    private static String display(String value) {
        return value == null || value.chars().allMatch(c -> EDGE_SPACES.indexOf(c) >= 0) ? null : value;
    }

    private static CreatorSummary personal(ResultSet rs) throws SQLException {
        String title = display(rs.getString("title"));
        if (title != null && (title.codePointCount(0, title.length()) > 200
                || EDGE_SPACES.indexOf(title.charAt(0)) >= 0 || EDGE_SPACES.indexOf(title.charAt(title.length()-1)) >= 0)) {
            title = null;
        }
        return new CreatorSummary(rs.getObject("id", UUID.class), rs.getObject("campaign_id", UUID.class),
                title, display(rs.getString("business_name")), rs.getString("status"), rs.getObject("applied_at", OffsetDateTime.class));
    }

    private static BusinessSummary applicant(ResultSet rs) throws SQLException {
        var creator = rs.getBoolean("presentable")
                ? new Applicant(display(rs.getString("username")), display(rs.getString("profile_image_url"))) : null;
        return new BusinessSummary(rs.getObject("id", UUID.class), rs.getObject("campaign_id", UUID.class),
                creator, rs.getString("status"), rs.getObject("applied_at", OffsetDateTime.class));
    }

    public List<CreatorSummary> applications(UUID profile, CampaignApplicationPageRequest page) {
        return jdbc.query(CREATOR + PERSONAL + ORDER, (rs, row) -> personal(rs),
                profile, page.size(), page.offset());
    }

    public long applicationCount(UUID profile) {
        return jdbc.queryForObject("SELECT count(*) " + PERSONAL, Long.class, profile);
    }

    public Optional<CreatorDetail> application(UUID profile, UUID id) {
        return jdbc.query(CREATOR + ", a.proposal_message " + PERSONAL + " AND a.id = ?", (rs, row) -> {
            var item = personal(rs);
            return new CreatorDetail(item.id(), item.campaignId(), item.campaignTitle(), item.businessName(),
                    item.status(), item.appliedAt(), rs.getString("proposal_message"));
        }, profile, id).stream().findFirst();
    }

    public List<BusinessSummary> applicants(UUID profile, UUID campaign, CampaignApplicationPageRequest page) {
        return jdbc.query(BUSINESS + OWNED + ORDER, (rs, row) -> applicant(rs),
                profile, campaign, page.size(), page.offset());
    }

    public long applicantCount(UUID profile, UUID campaign) {
        return jdbc.queryForObject("SELECT count(*) " + OWNED, Long.class, profile, campaign);
    }

    public Optional<BusinessDetail> applicant(UUID profile, UUID campaign, UUID id) {
        return jdbc.query(BUSINESS + ", a.proposal_message " + OWNED + " AND a.id = ?", (rs, row) -> {
            var item = applicant(rs);
            return new BusinessDetail(item.id(), item.campaignId(), item.creator(),
                    item.status(), item.appliedAt(), rs.getString("proposal_message"));
        }, profile, campaign, id).stream().findFirst();
    }
}
