package com.creatorcommerce.platform.campaign.integration;

import com.creatorcommerce.platform.campaign.repository.CampaignPublicationAudit;
import com.creatorcommerce.platform.campaign.service.CampaignPublicationTime;
import com.creatorcommerce.platform.campaign.support.CampaignPostgresFixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.transaction.IllegalTransactionStateException;

import java.time.*;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CampaignPublicationPostgresIntegrationTest extends CampaignPostgresFixture {
    private static final Instant NOW = Instant.parse("2030-02-01T18:30:00.123456789Z");
    @TestBean CampaignPublicationTime publicationTime;
    @Autowired CampaignPublicationAudit audit;

    static CampaignPublicationTime publicationTime() {
        return new CampaignPublicationTime(Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Override
    protected String publicationForm() {
        return form().replace("2001-01-01", "2030-02-02");
    }

    @BeforeEach
    void verified() {
        historical("APPROVED");
    }

    @Test
    void publishesTodayPreservingContentWithOneAtomicAudit() throws Exception {
        UUID id = readyDraft();
        db.update("update campaigns set category='Legacy', updated_at='2001-01-01' where id=?", id);
        var before = read("/" + id);
        var result = data(publish(id, 0), 200);
        assertEquals("PUBLISHED", result.get("status").stringValue());
        assertEquals(1, result.get("version").longValue());
        assertNotEquals(before.get("updatedAt"), result.get("updatedAt"));
        for (String key : new String[]{"id","title","description","category","budgetMinor","currency",
                "maxCreators","startDate","endDate","createdAt"}) assertEquals(before.get(key), result.get(key));
        var actual = OffsetDateTime.parse(result.get("publishedAt").stringValue());
        assertEquals(OffsetDateTime.parse("2030-02-01T18:30:00.123456Z"), actual);
        assertTrue(db.queryForObject("""
                select c.category='Legacy' and c.business_profile_id=? and c.published_at=?
                  and a.created_at=c.published_at and a.actor_user_id=? and a.entity_type='CAMPAIGN'
                  and a.ip_address is null and a.metadata=
                    '{"previousStatus":"DRAFT","resultingStatus":"PUBLISHED","previousVersion":0,"resultingVersion":1}'::jsonb
                from campaigns c join audit_events a on a.entity_id=c.id
                where c.id=? and a.action='CAMPAIGN_PUBLISHED'
                """, Boolean.class, profile, actual, owner.getId(), id));
        assertEquals("PUBLISHED", read("").get("items").get(0).get("status").stringValue());
        publish(id, 0).andExpect(status().isConflict());
        publish(id, 1).andExpect(status().isConflict());
        update(id, edit("No", 1)).andExpect(status().isConflict());
        assertEquals(result, read("/" + id));
        assertEquals(1, events(id));
    }

    @Test
    void futureStartPublishesImmediatelyAtOtherLimits() throws Exception {
        String symbol = Character.toString(0x1F680);
        String body = publicationForm().replace("2030-02-02", "2030-02-03")
                .replace("Minor\":1", "Minor\":1000000000").replace("Creators\":100", "Creators\":1")
                .replace("Launch", symbol.repeat(200)).replace("Video", symbol.repeat(5000));
        var draft = data(create(body), 201);
        var result = data(publish(UUID.fromString(draft.get("id").stringValue()), 0), 200);
        assertEquals("PUBLISHED", result.get("status").stringValue());
        assertEquals("2030-02-03", result.get("startDate").stringValue());
        assertEquals(1_000_000_000L, result.get("budgetMinor").longValue());
        assertEquals(1, result.get("maxCreators").intValue());
        assertEquals(draft.get("description"), result.get("description"));
        assertEquals(draft.get("title"), result.get("title"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"budget_minor=1000000001", "currency='USD'", "max_creators=101", "title='  '",
            "description=repeat('x',5001)", "title=' Launch'", "description='Video '", "start_date='2030-02-01'"})
    void historicalFieldsNeedExplicitCorrection(String change) throws Exception {
        UUID id = readyDraft();
        db.update("update campaigns set " + change + " where id=?", id);
        var before = read("/" + id);
        publish(id, 1).andExpect(status().isConflict());
        publish(id, 0).andExpect(status().isBadRequest());
        assertEquals(before, read("/" + id));
        assertEquals(0, events(id));
        update(id, edit("Corrected", 0).replace("2001-01-01", "2030-02-02")).andExpect(status().isOk());
        assertEquals(2, data(publish(id, 1), 200).get("version").intValue());
        assertEquals(1, events(id));
    }

    @ParameterizedTest
    @ValueSource(strings = {"status='SUBMITTED_FOR_REVIEW'", "status='PUBLISHED'", "status='NEEDS_CHANGES'",
            "status='PAUSED'", "status='CLOSED'", "published_at=now()", "version=9223372036854775807"})
    void stateConflicts(String change) throws Exception {
        UUID id = readyDraft();
        db.update("update campaigns set " + change + " where id=?", id);
        var before = read("/" + id);
        publish(id, before.get("version").longValue()).andExpect(status().isConflict());
        assertEquals(before, read("/" + id));
        assertEquals(0, events(id));
    }

    @Test
    void lastIncrementAndInactiveCategory() throws Exception {
        UUID id = readyDraft();
        db.update("update campaigns set version=? where id=?", Long.MAX_VALUE - 1, id);
        assertEquals(Long.MAX_VALUE, data(publish(id, Long.MAX_VALUE - 1), 200).get("version").longValue());
        UUID second = readyDraft();
        db.update("update categories set is_active=false where id=?", category);
        publish(second, 0).andExpect(status().isBadRequest());
        assertEquals(0, events(second));
        assertEquals("DRAFT", read("/" + second).get("status").stringValue());
    }

    @Test
    void mandatoryAuditTransaction() {
        assertThrows(IllegalTransactionStateException.class,
                () -> audit.record(owner.getId(), UUID.randomUUID(), 0, 1, NOW.atOffset(ZoneOffset.UTC)));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void databaseAuditFailureAfterFlushRollsBack(boolean suppress) throws Exception {
        UUID id = readyDraft();
        var before = read("/" + id);
        // A sequence survives rollback and proves this connection saw the flushed transition.
        db.execute("create sequence publication_seen");
        try {
            db.execute("""
                    create function fail_publication() returns trigger language plpgsql as $$
                    begin
                        if new.action='CAMPAIGN_PUBLISHED' and exists (
                            select 1 from campaigns where id=new.entity_id and version=1 and status='PUBLISHED'
                        ) then
                            perform nextval('publication_seen');
                            %s
                        end if;
                        return new;
                    end $$
                    """.formatted(suppress ? "return null;" : "raise exception 'test_audit_failure';"));
            db.execute("""
                    create trigger fail_publication before insert on audit_events
                    for each row execute function fail_publication()
                    """);
            var failure = publish(id, 0).andExpect(status().isInternalServerError()).andReturn();
            assertFalse(failure.getResponse().getContentAsString().contains("test_audit_failure"));
            assertTrue(db.queryForObject("select is_called from publication_seen", Boolean.class));
            assertEquals(before, read("/" + id));
            assertEquals(0, events(id));
        } finally {
            db.execute("drop trigger if exists fail_publication on audit_events");
            db.execute("drop function if exists fail_publication()");
            db.execute("drop sequence publication_seen");
        }
    }

    @Test
    void failureAfterSuccessfulInsertRollsBackBoth() throws Exception {
        UUID id = readyDraft();
        var before = read("/" + id);
        assertThrows(IllegalStateException.class, () -> tx.executeWithoutResult(transaction -> {
            try {
                publish(id, 0).andExpect(status().isOk());
            } catch (Exception failure) {
                throw new AssertionError(failure);
            }
            assertEquals(1, events(id));
            throw new IllegalStateException("forced rollback");
        }));
        assertEquals(before, read("/" + id));
        assertEquals(0, events(id));
    }
}
