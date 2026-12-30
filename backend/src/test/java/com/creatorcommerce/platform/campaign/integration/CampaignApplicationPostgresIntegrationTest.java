package com.creatorcommerce.platform.campaign.integration;

import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import static org.mockito.Mockito.*;

import com.creatorcommerce.platform.campaign.support.CampaignPostgresFixture;
import com.creatorcommerce.platform.identity.entity.UserRole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CampaignApplicationPostgresIntegrationTest extends CampaignPostgresFixture {
    private static final String MINE = "/api/creator/applications";

    private JsonNode submit(UUID id, String token, int expected) throws Exception {
        return data(mvc.perform(post(DISCOVERY + "/" + id + "/applications").header("Authorization", token)
                .contentType("application/json").content("{\"message\":\"  plain\\r\\ntext  \"}")), expected);
    }

    private JsonNode history(String path, String token) throws Exception {
        return data(mvc.perform(get(path).header("Authorization", token))
                .andExpect(header().string("Cache-Control", "private, no-store, max-age=0")), 200);
    }

    @MockitoSpyBean JdbcTemplate observed;

    private LocalDate today() {
        return LocalDate.now(ZoneId.of("Asia/Kolkata"));
    }

    private void parity(UUID campaign, boolean visible) throws Exception {
        mvc.perform(get(DISCOVERY + "/" + campaign).header("Authorization", creatorBearer))
                .andExpect(status().is(visible ? 200 : 404));
        submit(campaign, creatorBearer, visible ? 201 : 404);
    }

    @Test
    void publicationAndApprovalParity() throws Exception {
        prepareCreator();
        UUID id = historicalCampaign(today());
        parity(id, false);
        var other = user(UserRole.BUSINESS_OWNER);
        db.update("""
                insert into verification_applications(user_id,business_profile_id,account_type,status,submitted_at)
                values (?,?,'BUSINESS','APPROVED',now())
                """, other.getId(), profile(other));
        parity(id, false);
        db.update("""
                insert into verification_applications(user_id,account_type,status,submitted_at)
                values (?,'CREATOR','APPROVED',now())
                """, owner.getId());
        parity(id, false);
        historical("APPROVED");
        parity(publishedDraft(), true);
        historical("APPROVED");
        historical("REJECTED");
        db.update("update categories set is_active=false where id=?", category);
        parity(id, true);
        parity(historicalCampaign(today().minusDays(1)), false);
        for (String change : List.of("is_active=false", "is_active=true,role='CREATOR'")) {
            db.update("update users set " + change + " where id=?", owner.getId());
            parity(id, false);
        }
    }

    @Test
    void historicalInvalidContentParity() throws Exception {
        prepareCreator();
        historical("APPROVED");
        for (String change : List.of("status='DRAFT'", "status='SUBMITTED_FOR_REVIEW'", "status='NEEDS_CHANGES'",
                "status='PAUSED'", "status='CLOSED'", "published_at=null", "currency='USD'", "budget_minor=1000000001",
                "max_creators=101", "title=' Launch'", "description='Video '", "description=repeat('x',5001)",
                "start_date=date '0001-01-01 BC'", "end_date=date '10000-01-01'")) {
            UUID id = historicalCampaign(today());
            db.update("update campaigns set " + change + " where id=?", id);
            parity(id, false);
        }
        for (String name : List.of("", " \u0085")) {
            db.update("update business_profiles set business_name=? where id=?", name, profile);
            parity(historicalCampaign(today()), false);
        }
        parity(UUID.randomUUID(), false);
    }

    private List<String> snapshot(UUID id) {
        return db.queryForList("""
                select row_to_json(c)::text from campaigns c where id=?
                union all select row_to_json(b)::text from collaborations b
                union all select row_to_json(o)::text from offer_versions o
                union all select row_to_json(a)::text from offer_acceptances a order by 1
                """, String.class, id);
    }

    @Test
    void exactSubmissionAndAtomicAuditWithoutCapacityOrCampaignWrites() throws Exception {
        prepareCreator();
        historical("APPROVED");
        UUID id = publishedDraft();
        db.update("update campaigns set max_creators=1 where id=?", id);
        var before = snapshot(id);
        var created = submit(id, creatorBearer, 201);
        UUID application = UUID.fromString(created.get("id").stringValue());
        assertEquals("plain\ntext", created.get("message").stringValue());
        var applied = OffsetDateTime.parse(created.get("appliedAt").stringValue());
        assertEquals(0, applied.getNano() % 1000);
        assertEquals(ZoneOffset.UTC, applied.getOffset());
        assertEquals(1, db.queryForObject("""
                select count(*) from applications a join creator_profiles p on p.id=a.creator_profile_id
                join audit_events e on e.entity_id=a.id
                where a.id=? and a.campaign_id=? and p.user_id=? and e.actor_user_id=p.user_id
                and a.status='PENDING' and a.proposal_message=? and a.proposed_amount_minor is null and a.currency is null
                and a.applied_at=? and a.updated_at=a.applied_at and e.created_at=a.applied_at
                and e.action='CAMPAIGN_APPLICATION_SUBMITTED' and e.entity_type='CAMPAIGN_APPLICATION'
                and e.ip_address is null and e.metadata=jsonb_build_object('campaignId',a.campaign_id,'status','PENDING')
                """, Integer.class, application, id, creator.getId(), "plain\ntext", applied));
        String path = ROOT + "/" + id + "/applications";
        for (String state : List.of("PENDING", "WITHDRAWN", "ACCEPTED", "REJECTED")) {
            db.update("update applications set status=? where id=?", state, application);
            submit(id, creatorBearer, 409);
            assertEquals(state, history(MINE + "/" + application, creatorBearer).get("status").stringValue());
            assertEquals(state, history(path + "/" + application, bearer).get("status").stringValue());
        }
        assertEquals(1, db.queryForObject("select count(*) from audit_events where actor_user_id=?", Integer.class, creator.getId()));
        prepareCreator();
        submit(id, creatorBearer, 201);
        assertEquals(2, db.queryForObject("select count(*) from applications where campaign_id=?", Integer.class, id));
        assertEquals(before, snapshot(id));
    }

    @ParameterizedTest
    @ValueSource(strings = {"return null;", "raise exception 'forced audit failure';"})
    void failedOrSuppressedAuditRollsBack(String action) throws Exception {
        historical("APPROVED");
        prepareCreator();
        UUID id = publishedDraft();
        db.execute("""
                create function fail_event() returns trigger language plpgsql as $$ begin %s end $$;
                create trigger c4_failure before insert on audit_events for each row execute function fail_event()
                """.formatted(action));
        try {
            submit(id, creatorBearer, 500);
            assertEquals(0, db.queryForObject("select count(*) from applications where campaign_id=?", Integer.class, id));
            assertEquals(0, db.queryForObject("select count(*) from audit_events where actor_user_id=?", Integer.class, creator.getId()));
        } finally {
            db.execute("drop trigger c4_failure on audit_events; drop function fail_event()");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void entireTiedSequenceAndBoundedJdbcTemplateReads(boolean business) throws Exception {
        historical("APPROVED");
        prepareCreator();
        UUID id = publishedDraft();
        for (int i = 0; i < 53; i++) {
            if (business) prepareCreator();
            UUID campaign = business ? id : historicalCampaign(today());
            db.update("""
                    insert into applications(campaign_id,creator_profile_id,applied_at)
                    select ?,id,'2025-01-01' from creator_profiles where user_id=?
                    """, campaign, creator.getId());
        }
        String root = business ? ROOT + "/" + id + "/applications" : MINE;
        String token = business ? bearer : creatorBearer;
        var expected = db.queryForList("select a.id::text from applications a where " + (business
                ? "campaign_id=?" : "creator_profile_id=(select id from creator_profiles where user_id=?)")
                + " order by a.id desc", String.class, business ? id : creator.getId());
        assertEquals(53, expected.size());
        for (int size : List.of(1, 50)) {
            List<String> actual = new ArrayList<>();
            int pages = Math.ceilDiv(53, size);
            for (int page = 0; page <= pages; page++) {
                clearInvocations(observed);
                var result = history(root + "?size=" + size + "&page=" + page, token);
                long calls = mockingDetails(observed).getInvocations().stream().filter(call -> {
                    var method = call.getMethod();
                    return method.getParameterCount() == 3 && method.getParameterTypes()[0] == String.class
                            && ((method.getName().equals("query") && method.getParameterTypes()[1] == RowMapper.class)
                            || (method.getName().equals("queryForObject") && method.getParameterTypes()[1] == Class.class));
                }).count();
                assertEquals(business ? 3 : 2, calls);
                assertEquals(53, result.get("totalElements").intValue());
                assertEquals(pages, result.get("totalPages").intValue());
                if (page == pages) assertTrue(result.get("items").isEmpty());
                result.get("items").forEach(row -> actual.add(row.get("id").stringValue()));
            }
            assertEquals(expected, actual);
        }
    }
}
