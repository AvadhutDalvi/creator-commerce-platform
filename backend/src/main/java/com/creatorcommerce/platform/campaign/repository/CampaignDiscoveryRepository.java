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

import static com.creatorcommerce.platform.campaign.repository.CampaignVisibility.*;

@Repository
public class CampaignDiscoveryRepository {
    private static final String COLUMNS = """
            SELECT c.id, c.title, b.business_name, k.id AS category_id, k.name, k.slug, k.is_active,
                   c.budget_minor, c.currency, c.max_creators, c.start_date, c.end_date, c.published_at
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
                (rs, row) -> summary(rs), parameters(today, request.categoryId(), request.categoryId(), request.search(), request.search(),
                request.size(), (long) request.page() * request.size()));
    }

    public long count(LocalDate today, CampaignDiscoveryRequest request) {
        return jdbc.queryForObject("SELECT count(*) " + FILTERED, Long.class, parameters(today, request.categoryId(), request.categoryId(), request.search(), request.search()));
    }

    public Optional<CreatorCampaignDetailResponse> detail(LocalDate today, UUID id) {
        return jdbc.query(COLUMNS + ", c.description " + VISIBLE + " AND c.id = ?", (rs, row) -> {
            var item = summary(rs);
            return new CreatorCampaignDetailResponse(item.id(), item.title(), rs.getString("description"),
                    item.businessName(), item.category(), item.budgetMinor(), item.currency(), item.maxCreators(),
                    item.startDate(), item.endDate(), item.publishedAt());
        }, parameters(today, id)).stream().findFirst();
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
