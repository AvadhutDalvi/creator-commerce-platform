package com.creatorcommerce.platform.campaign.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

@Repository
public class NegotiationAudit {
    private final JdbcTemplate db;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public NegotiationAudit(JdbcTemplate db) { this.db = db; }

    @Transactional(propagation=Propagation.MANDATORY)
    public void record(UUID actor, String action, UUID entity, Map<String, Object> metadata, OffsetDateTime now) {
        String type = action.equals("NEGOTIATION_OFFER_CREATED") ? "OFFER_VERSION" : "COLLABORATION";
        NegotiationRepository.one(db.update("""
            INSERT INTO audit_events(actor_user_id,action,entity_type,entity_id,metadata,created_at)
            VALUES(?,?,?,?,?::jsonb,?)
            """,actor,action,type,entity,JSON.writeValueAsString(metadata),now));
    }
}
