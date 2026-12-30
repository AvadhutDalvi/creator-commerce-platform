package com.creatorcommerce.platform.campaign.repository;

import com.creatorcommerce.platform.campaign.dto.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.creatorcommerce.platform.campaign.dto.CampaignDiscoveryRequest.EDGE_SPACES;

@Repository
public class CampaignDiscoveryRepository {
    private static final String COLUMNS = """
            SELECT c.id, c.title, b.business_name, k.id AS category_id, k.name, k.slug, k.is_active,
                   c.budget_minor, c.currency, c.max_creators, c.start_date, c.end_date, c.published_at
            """;

    // UTF-8 PostgreSQL text cannot contain NUL or unpaired surrogates. Removing any
    // edge whitespace reduces byte length even under a nondeterministic collation.
    private static final String VISIBLE = """
            FROM campaigns c
            JOIN categories k ON k.id = c.category_id
            JOIN business_profiles b ON b.id = c.business_profile_id
            JOIN users u ON u.id = b.user_id
            WHERE c.status = 'PUBLISHED' AND c.published_at IS NOT NULL
              AND c.start_date >= DATE '0001-01-01' AND c.end_date <= DATE '9999-12-31'
              AND c.end_date >= c.start_date AND c.end_date >= ?
              AND u.is_active AND u.role = 'BUSINESS_OWNER'
              AND EXISTS (SELECT 1 FROM verification_applications a
                          WHERE a.business_profile_id = b.id AND a.user_id = u.id
                            AND a.account_type = 'BUSINESS' AND a.status = 'APPROVED')
              AND c.currency = 'INR' AND c.budget_minor BETWEEN 1 AND 1000000000
              AND c.max_creators BETWEEN 1 AND 100
              AND char_length(c.title) BETWEEN 1 AND 200
              AND char_length(c.description) BETWEEN 1 AND 5000
              AND octet_length(btrim(c.title, ?)) = octet_length(c.title)
              AND octet_length(btrim(c.description, ?)) = octet_length(c.description)
              AND octet_length(btrim(b.business_name, ?)) > 0
            """;

    private static final String FILTERED = VISIBLE + """
              AND (?::uuid IS NULL OR k.id = ?)
              AND (?::text IS NULL OR strpos(lower(c.title), lower(?::text)) > 0)
            """;

    private final JdbcTemplate jdbc;

    public CampaignDiscoveryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<CreatorCampaignSummaryResponse> summaries(LocalDate today, CampaignDiscoveryRequest request) {
        return jdbc.query(COLUMNS + FILTERED + " ORDER BY c.published_at DESC, c.id DESC LIMIT ? OFFSET ?",
                (rs, row) -> summary(rs), today, EDGE_SPACES, EDGE_SPACES, EDGE_SPACES,
                request.categoryId(), request.categoryId(), request.search(), request.search(),
                request.size(), (long) request.page() * request.size());
    }

    public long count(LocalDate today, CampaignDiscoveryRequest request) {
        return jdbc.queryForObject("SELECT count(*) " + FILTERED, Long.class, today, EDGE_SPACES, EDGE_SPACES,
                EDGE_SPACES, request.categoryId(), request.categoryId(), request.search(), request.search());
    }

    public Optional<CreatorCampaignDetailResponse> detail(LocalDate today, UUID id) {
        return jdbc.query(COLUMNS + ", c.description " + VISIBLE + " AND c.id = ?", (rs, row) -> {
            var item = summary(rs);
            return new CreatorCampaignDetailResponse(item.id(), item.title(), rs.getString("description"),
                    item.businessName(), item.category(), item.budgetMinor(), item.currency(), item.maxCreators(),
                    item.startDate(), item.endDate(), item.publishedAt());
        }, today, EDGE_SPACES, EDGE_SPACES, EDGE_SPACES, id).stream().findFirst();
    }

    private static CreatorCampaignSummaryResponse summary(ResultSet rs) throws SQLException {
        var category = new CampaignCategoryResponse(rs.getObject("category_id", UUID.class),
                rs.getString("name"), rs.getString("slug"), rs.getBoolean("is_active"));
        return new CreatorCampaignSummaryResponse(rs.getObject("id", UUID.class), rs.getString("title"),
                rs.getString("business_name"), category, rs.getLong("budget_minor"), rs.getString("currency"),
                rs.getInt("max_creators"), rs.getObject("start_date", LocalDate.class),
                rs.getObject("end_date", LocalDate.class), rs.getObject("published_at", OffsetDateTime.class));
    }
}
