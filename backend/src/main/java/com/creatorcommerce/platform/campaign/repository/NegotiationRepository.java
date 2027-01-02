package com.creatorcommerce.platform.campaign.repository;

import com.creatorcommerce.platform.common.exception.ResourceNotFoundException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.*;

import org.springframework.security.access.AccessDeniedException;
import java.sql.ResultSet;
import java.sql.SQLException;

@Repository
public class NegotiationRepository {
    private final JdbcTemplate db;
    public NegotiationRepository(JdbcTemplate db) { this.db = db; }

    public record Actor(boolean business, UUID user, UUID profile) {}
    public record Binding(UUID campaign, UUID application, UUID creator, UUID business, UUID creatorUser, UUID owner) {}
    public record Row(Binding binding, String applicationStatus, UUID id, String status, UUID current,
                      OffsetDateTime created, OffsetDateTime updated, OffsetDateTime confirmed,
                      long budget, int capacity, boolean eligibleParticipants, boolean consistent) {}

    // Use the same proof for current-state projections, writes and committed accounting.
    static final String CHAIN = """
        NOT EXISTS(SELECT FROM offer_versions old
              LEFT JOIN offer_versions parent ON parent.id=old.parent_version_id
              WHERE old.collaboration_id=n.id AND
                ((old.version_number=1 AND old.parent_version_id IS NOT NULL) OR
                 (old.version_number>1 AND parent.version_number IS DISTINCT FROM old.version_number-1)))
        """;
    static final String AGREEMENT = """
        a.status='ACCEPTED' AND n.confirmed_at IS NOT NULL
            AND v.id IS NOT NULL AND v.currency='INR' AND v.amount_minor>0
            AND v.created_at<=n.confirmed_at AND n.confirmed_at<v.expires_at
            AND NOT EXISTS(SELECT FROM offer_versions later WHERE later.collaboration_id=n.id
                AND later.version_number>v.version_number)
            AND (SELECT count(*) FROM offer_acceptances s WHERE s.offer_version_id=v.id)=2
            AND (SELECT count(*) FROM offer_acceptances s WHERE s.offer_version_id=v.id
              AND s.user_id IN (p.user_id,b.user_id) AND s.accepted_at>=v.created_at
              AND s.accepted_at<=n.confirmed_at)=2
            AND NOT EXISTS(SELECT FROM audit_events e WHERE e.entity_id=n.id AND e.entity_type='COLLABORATION'
              AND (e.action='NEGOTIATION_DECLINED' OR (e.action='COLLABORATION_CONFIRMED'
                AND (e.metadata->>'offerVersionId' IS DISTINCT FROM v.id::text
                  OR e.metadata->>'versionNumber' IS DISTINCT FROM v.version_number::text
                  OR e.metadata->>'applicationId' IS DISTINCT FROM a.id::text
                  OR e.metadata->>'status' IS DISTINCT FROM 'CONFIRMED'
                  OR e.created_at<>n.confirmed_at OR e.actor_user_id=v.created_by_user_id))))
        """;

    static final String FIELDS = """
        SELECT c.id campaign,a.id application,a.creator_profile_id,c.business_profile_id,
          p.user_id creator_user,b.user_id owner_user,a.status app_status,n.id,n.status,n.current_offer_version_id,
          n.created_at,n.updated_at,n.confirmed_at,c.budget_minor,c.max_creators,
          (u.is_active AND u.role='CREATOR' AND w.is_active AND w.role='BUSINESS_OWNER') participants,
          (
        """ + CHAIN + """
          AND CASE n.status
            WHEN 'NEGOTIATING' THEN n.confirmed_at IS NULL AND n.completed_at IS NULL AND a.status='PENDING'
              AND NOT EXISTS(SELECT FROM audit_events e WHERE e.entity_type='COLLABORATION'
                AND e.entity_id=n.id AND e.action IN ('NEGOTIATION_DECLINED','COLLABORATION_CONFIRMED'))
            WHEN 'CANCELLED' THEN n.confirmed_at IS NULL AND n.completed_at IS NULL AND a.status='PENDING'
              AND (SELECT count(*)=1 AND bool_and(e.action='NEGOTIATION_DECLINED'
                    AND e.metadata->>'currentOfferId' IS NOT DISTINCT FROM n.current_offer_version_id::text
                    AND e.metadata->>'status' IS NOT DISTINCT FROM 'CANCELLED' AND e.created_at=n.updated_at)
                   FROM audit_events e WHERE e.entity_type='COLLABORATION' AND e.entity_id=n.id
                     AND e.action IN ('NEGOTIATION_DECLINED','COLLABORATION_CONFIRMED'))
            ELSE
        """ + AGREEMENT + """
          END) consistent
        """;
    static final String FROM = """
        FROM applications a JOIN campaigns c ON c.id=a.campaign_id
        JOIN creator_profiles p ON p.id=a.creator_profile_id JOIN users u ON u.id=p.user_id
        JOIN business_profiles b ON b.id=c.business_profile_id JOIN users w ON w.id=b.user_id
        LEFT JOIN collaborations n ON n.application_id=a.id
        LEFT JOIN offer_versions v ON v.id=n.current_offer_version_id AND v.collaboration_id=n.id
        """;
    // Apply the same binding checks to counts, detail, history and post-lock authorization.
    static final String BOUND = """
        p.user_id<>b.user_id AND (n.id IS NULL OR
          (n.business_profile_id=b.id AND n.creator_profile_id=p.id))
        AND NOT EXISTS(SELECT FROM audit_events e WHERE e.entity_type='CAMPAIGN'
          AND e.entity_id=c.id AND e.action='CAMPAIGN_PUBLISHED' AND e.actor_user_id IS DISTINCT FROM b.user_id)
        AND NOT EXISTS(SELECT FROM audit_events e WHERE e.entity_type='CAMPAIGN_APPLICATION'
          AND e.entity_id=a.id AND e.action='CAMPAIGN_APPLICATION_SUBMITTED'
          AND (e.actor_user_id IS DISTINCT FROM p.user_id OR lower(e.metadata->>'campaignId') IS DISTINCT FROM c.id::text))
        AND NOT EXISTS(SELECT FROM audit_events e WHERE e.entity_type='COLLABORATION' AND e.entity_id=n.id
          AND ((e.action='NEGOTIATION_INITIATED' AND (e.actor_user_id IS DISTINCT FROM b.user_id
               OR e.metadata->>'applicationId'<>a.id::text))
           OR (e.action IN ('COLLABORATION_CONFIRMED','NEGOTIATION_DECLINED')
              AND (e.actor_user_id IS NULL OR e.actor_user_id NOT IN (p.user_id,b.user_id)))))
        AND NOT EXISTS(SELECT FROM offer_versions v WHERE v.collaboration_id=n.id AND
          (v.created_by_user_id NOT IN (p.user_id,b.user_id)
           OR EXISTS(SELECT FROM offer_acceptances s WHERE s.offer_version_id=v.id
              AND s.user_id NOT IN (p.user_id,b.user_id))
           OR EXISTS(SELECT FROM audit_events e WHERE e.entity_type='OFFER_VERSION' AND e.entity_id=v.id
              AND e.action='NEGOTIATION_OFFER_CREATED' AND (e.actor_user_id IS DISTINCT FROM v.created_by_user_id
                OR e.metadata->>'collaborationId'<>n.id::text))))
        """;

    static String scope(Actor actor) {
        return " WHERE " + BOUND + (actor.business() ? " AND b.id=? AND b.user_id=? " : " AND p.id=? AND p.user_id=? ");
    }

    static Row map(ResultSet rs, int index) throws SQLException {
        var binding = new Binding(rs.getObject("campaign",UUID.class),rs.getObject("application",UUID.class),
                rs.getObject("creator_profile_id",UUID.class),rs.getObject("business_profile_id",UUID.class),
                rs.getObject("creator_user",UUID.class),rs.getObject("owner_user",UUID.class));
        return new Row(binding,rs.getString("app_status"),rs.getObject("id",UUID.class),rs.getString("status"),
                rs.getObject("current_offer_version_id",UUID.class),rs.getObject("created_at",OffsetDateTime.class),
                rs.getObject("updated_at",OffsetDateTime.class),rs.getObject("confirmed_at",OffsetDateTime.class),
                rs.getLong("budget_minor"),rs.getInt("max_creators"),rs.getBoolean("participants"),rs.getBoolean("consistent"));
    }

    public Row find(Actor actor, UUID campaign, UUID target) {
        var sql = FIELDS + FROM + scope(actor);
        var rows = campaign == null
                ? db.query(sql+" AND n.id=?", NegotiationRepository::map,actor.profile(),actor.user(),target)
                : db.query(sql+" AND c.id=? AND a.id=?", NegotiationRepository::map,actor.profile(),actor.user(),campaign,target);
        return rows.stream().findFirst().orElseThrow(() -> new ResourceNotFoundException(
                campaign == null ? "Negotiation not found" : "Campaign application not found"));
    }

    public void lockCampaign(UUID campaign) {
        if (db.queryForList("SELECT id FROM campaigns WHERE id=? FOR UPDATE",UUID.class,campaign).isEmpty())
            throw new ResourceNotFoundException("Campaign not found");
    }

    public Row lock(Actor actor, UUID campaign, UUID target) {
        var key = find(actor,campaign,target).binding();
        lockCampaign(key.campaign());
        var users = db.queryForList("SELECT id FROM users WHERE id IN (?,?) ORDER BY id FOR SHARE",
                UUID.class,key.creatorUser(),key.owner());
        if (users.size()!=2) throw new ResourceNotFoundException("Negotiation not found");
        db.queryForList("SELECT id FROM creator_profiles WHERE id=? FOR SHARE",UUID.class,key.creator());
        db.queryForList("SELECT id FROM business_profiles WHERE id=? FOR SHARE",UUID.class,key.business());
        db.queryForList("SELECT id FROM applications WHERE id=? FOR UPDATE",UUID.class,key.application());
        var ids = db.queryForList("SELECT current_offer_version_id FROM collaborations WHERE application_id=? FOR UPDATE",
                UUID.class,key.application());
        if (!ids.isEmpty() && ids.getFirst()!=null) {
            db.queryForList("SELECT id FROM offer_versions WHERE id=? FOR SHARE",UUID.class,ids.getFirst());
        }
        if (!Boolean.TRUE.equals(db.queryForObject("SELECT is_active AND role=? FROM users WHERE id=?",Boolean.class,
                actor.business() ? "BUSINESS_OWNER":"CREATOR",actor.user()))) throw new AccessDeniedException("Access denied");
        var fresh = find(actor,campaign,target);
        if (!key.equals(fresh.binding())) throw new ResourceNotFoundException("Negotiation not found");
        return fresh;
    }

    public boolean visible(UUID campaign, java.time.LocalDate day) {
        return Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 "+CampaignVisibility.VISIBLE+" AND c.id=?)",
                Boolean.class,CampaignVisibility.parameters(day,campaign)));
    }

    public UUID create(Binding k, OffsetDateTime now) {
        return db.queryForObject("""
            INSERT INTO collaborations(application_id,creator_profile_id,business_profile_id,created_at,updated_at)
            VALUES(?,?,?,?,?) RETURNING id
            """,UUID.class,k.application(),k.creator(),k.business(),now,now);
    }

    public static void one(int count) {
        if (count != 1) throw new IllegalStateException("Negotiation integrity failure");
    }

    public void advance(UUID id, UUID previous, UUID next, OffsetDateTime now) {
        one(db.update("""
            UPDATE collaborations SET current_offer_version_id=?,updated_at=?
            WHERE id=? AND status='NEGOTIATING' AND current_offer_version_id IS NOT DISTINCT FROM ?
              AND confirmed_at IS NULL AND completed_at IS NULL
            """,next,now,id,previous));
    }

    public void finish(Row row, boolean confirm, OffsetDateTime now) {
        one(db.update("""
            UPDATE collaborations SET status=?,updated_at=?,confirmed_at=?
            WHERE id=? AND status='NEGOTIATING' AND current_offer_version_id=? AND confirmed_at IS NULL
              AND completed_at IS NULL
            """,confirm ? "CONFIRMED":"CANCELLED",now,confirm ? now:null,row.id(),row.current()));
        if (confirm) one(db.update("UPDATE applications SET status='ACCEPTED',updated_at=? WHERE id=? AND status='PENDING'",
                now,row.binding().application()));
    }
}
