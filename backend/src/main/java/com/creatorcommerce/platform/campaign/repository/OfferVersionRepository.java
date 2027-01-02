package com.creatorcommerce.platform.campaign.repository;

import com.creatorcommerce.platform.campaign.dto.NegotiationRequests.Proposal;
import com.creatorcommerce.platform.campaign.dto.NegotiationRequests.Window;
import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.*;

import static com.creatorcommerce.platform.campaign.repository.NegotiationRepository.one;

@Repository
public class OfferVersionRepository {
    private final JdbcTemplate db;
    public OfferVersionRepository(JdbcTemplate db) { this.db = db; }

    public record Version(UUID id, int number, UUID parent, UUID author, long amount, String currency,
                          int revisions, String snapshot, OffsetDateTime created, OffsetDateTime expiry,
                          boolean standard, int assents, OffsetDateTime proposerAt, boolean latest) {
        public boolean proposer() { return proposerAt != null; }
    }

    private static final String SELECT = """
        SELECT v.id,v.version_number,v.parent_version_id,v.created_by_user_id,v.amount_minor,v.currency,
          v.revision_limit,CASE WHEN octet_length(v.deliverables_snapshot::text)<=150000
            THEN v.deliverables_snapshot::text END terms,v.created_at,v.expires_at,
          (v.start_date IS NULL AND v.due_date IS NULL AND v.usage_rights IS NULL AND v.payment_terms IS NULL) standard,
          (SELECT count(*) FROM offer_acceptances s WHERE s.offer_version_id=v.id) assents,
          (SELECT s.accepted_at FROM offer_acceptances s WHERE s.offer_version_id=v.id AND s.user_id=v.created_by_user_id) proposer,
          NOT EXISTS(SELECT FROM offer_versions newer WHERE newer.collaboration_id=v.collaboration_id
              AND newer.version_number>v.version_number) latest
        FROM offer_versions v
        """;

    private Version version(ResultSet rs, int index) throws SQLException {
        return new Version(rs.getObject(1,UUID.class),rs.getInt(2),rs.getObject(3,UUID.class),rs.getObject(4,UUID.class),
                rs.getLong(5),rs.getString(6),rs.getInt(7),rs.getString(8),rs.getObject(9,OffsetDateTime.class),
                rs.getObject(10,OffsetDateTime.class),rs.getBoolean(11),rs.getInt(12),rs.getObject(13,OffsetDateTime.class),rs.getBoolean(14));
    }

    public Version get(UUID negotiation, UUID id) {
        return db.query(SELECT+" WHERE v.collaboration_id=? AND v.id=?",this::version,negotiation,id)
                .stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("Offer not found"));
    }

    public Map<UUID,Version> current(List<NegotiationRepository.Row> rows) {
        var ids = rows.stream().map(NegotiationRepository.Row::current).filter(Objects::nonNull).toList();
        if (ids.isEmpty()) return Map.of();
        var sql = SELECT+" WHERE v.id IN ("+String.join(",",Collections.nCopies(ids.size(),"?"))+")";
        var versions = new HashMap<UUID,Version>();
        for (var v : db.query(sql,this::version,ids.toArray())) versions.put(v.id(),v);
        return versions;
    }

    public List<Version> history(UUID id, Window page) {
        return db.query(SELECT+"""
            WHERE v.collaboration_id=? AND v.version_number < ?
            ORDER BY v.version_number DESC,v.id DESC LIMIT ? OFFSET ?
            """,this::version,id,bound(page),page.size(),page.offset());
    }

    private long bound(Window page) {
        return page.beforeVersion()==null ? 2147483648L : page.beforeVersion().longValue();
    }

    public long count(UUID id, Window page) {
        return db.queryForObject("SELECT count(*) FROM offer_versions WHERE collaboration_id=? AND version_number<?",
                Long.class,id,bound(page));
    }

    public UUID insert(UUID negotiation, UUID author, int number, Proposal terms, OffsetDateTime now, OffsetDateTime expiry) {
        return db.queryForObject("""
            INSERT INTO offer_versions(collaboration_id,version_number,parent_version_id,created_by_user_id,
                amount_minor,currency,deliverables_snapshot,revision_limit,created_at,expires_at)
            VALUES(?,?,?,?,?,'INR',?::jsonb,?,?,?) RETURNING id
            """,UUID.class,negotiation,number,terms.expectedCurrentOfferId(),author,terms.amountMinor(),
                terms.snapshot().json(),terms.revisionLimit(),now,expiry);
    }

    public void assent(UUID offer, UUID actor, OffsetDateTime now) {
        one(db.update("INSERT INTO offer_acceptances(offer_version_id,user_id,accepted_at) VALUES(?,?,?)",offer,actor,now));
    }

    public void verify(UUID offer, UUID proposer, UUID recipient) {
        if (!new HashSet<>(db.queryForList("SELECT user_id FROM offer_acceptances WHERE offer_version_id=?",
                UUID.class,offer)).equals(Set.of(proposer,recipient))) throw new IllegalStateException("Invalid agreement");
    }
}
