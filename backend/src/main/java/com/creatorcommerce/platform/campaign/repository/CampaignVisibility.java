package com.creatorcommerce.platform.campaign.repository;

import java.time.LocalDate;

import static com.creatorcommerce.platform.campaign.dto.CampaignDiscoveryRequest.EDGE_SPACES;

final class CampaignVisibility {
    private CampaignVisibility() {}

    // UTF-8 PostgreSQL text cannot contain NUL or unpaired surrogates. Removing any
    // edge whitespace reduces byte length even under a nondeterministic collation.
    static final String VISIBLE = """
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

    static Object[] parameters(LocalDate today, Object... extra) {
        Object[] args = new Object[4 + extra.length];
        args[0] = today;
        args[1] = args[2] = args[3] = EDGE_SPACES;
        System.arraycopy(extra, 0, args, 4, extra.length);
        return args;
    }
}
