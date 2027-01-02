package com.creatorcommerce.platform.campaign.integration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import com.creatorcommerce.platform.campaign.support.NegotiationPostgresFixture;
import com.creatorcommerce.platform.identity.entity.UserRole;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.springframework.dao.DataIntegrityViolationException;

class NegotiationPostgresIntegrationTest extends NegotiationPostgresFixture {
    @Test void exactBudgetAndInactiveCommittedParticipant() throws Exception {
        db.update("update campaigns set budget_minor=100,max_creators=1 where id=?",campaign);
        var d=open();
        send(d.url(false,"/accept"),creatorBearer,d.action(),200);
        rejected(d.url(false,"/accept"),creatorBearer,d.action(),409);
        rejected(start,bearer,FORM,409);
        db.update("update users set is_active=false where id=?",creator.getId());
        var second=open(campaign,apply(campaign));
        rejected(second.url(false,"/accept"),second.applicant(),second.action(),409);
        pending(second);
        var detail=fetch(d.url(true,""),bearer,200);
        assertEquals("AGREED",detail.path("currentOffer").path("state").stringValue());
    }

    @Test void stalePointerCannotConfirm() throws Exception {
        var d=open();
        send(d.url(false,"/offers"),creatorBearer,d.counter(),201);
        db.update("update collaborations set current_offer_version_id=? where id=?",d.offer(),d.id());
        rejected(d.url(false,"/accept"),creatorBearer,d.action(),409);
        assertEquals("HISTORICAL",fetch(d.url(true,""),bearer,200).path("currentOffer").path("state").stringValue());
    }

    @Test void cursorTraversesBeyondOffsetLimit() throws Exception {
        var d=open();
        db.update("""
            insert into offer_versions(collaboration_id,version_number,created_by_user_id,amount_minor,
                currency,deliverables_snapshot,revision_limit)
            select ?,i,?,1,'INR','{}',0 from generate_series(2,10052) i
            """,d.id(),owner.getId());
        var path=d.url(false,"/offers");
        var lastOffset=fetch(path+"?page=200&size=50",creatorBearer,200);
        assertEquals(3,lastOffset.path("items").get(49).path("versionNumber").intValue());
        assertEquals(10052,lastOffset.path("totalElements").intValue());
        assertEquals(202,lastOffset.path("totalPages").intValue());
        int cursor=lastOffset.path("items").get(49).path("versionNumber").intValue();
        var remaining=fetch(path+"?beforeVersion="+cursor+"&size=50",creatorBearer,200);
        var expected=db.queryForList("""
            select id from offer_versions where collaboration_id=? and version_number<=52
            order by version_number desc
            """,UUID.class,d.id());
        int index=0;
        for (var page:List.of(lastOffset,remaining)) {
            for (var item:page.path("items")) {
                assertEquals(52-index,item.path("versionNumber").intValue());
                assertEquals(expected.get(index++).toString(),item.path("id").stringValue());
            }
        }
        assertEquals(52,index);
        assertEquals(0,remaining.path("page").intValue());
        var empty=fetch(path+"?beforeVersion=1",creatorBearer,200);
        assertEquals(0,empty.path("totalPages").intValue());
        assertTrue(empty.path("items").isEmpty());
        mvc.perform(get(path+"?page=0&beforeVersion=3").header("Authorization",creatorBearer))
                .andExpect(status().isBadRequest());
        prepareCreator();
        fetch(path+"?beforeVersion=3",creatorBearer,404);
        assertEquals(0,fetch(C,creatorBearer,200).path("totalElements").intValue());
        creatorBearer=d.applicant();
        assertEquals(2,remaining.path("totalElements").intValue());
        assertEquals(1,remaining.path("totalPages").intValue());
        assertEquals(1,remaining.path("items").get(1).path("versionNumber").intValue());
        assertEquals(0,fetch(path+"?beforeVersion=1",creatorBearer,200).path("totalElements").intValue());
    }

    @Test void chainAndAgreement() throws Exception {
        var d=open();
        pending(d);
        rejected(start,bearer,FORM,409);
        rejected(d.url(true,"/accept"),bearer,d.action(),409);
        rejected(d.url(true,"/offers"),bearer,d.counter(),409);
        var original=db.queryForMap("select * from offer_versions where id=?",d.offer());
        var next=send(d.url(false,"/offers"),creatorBearer,d.counter().replace("\"amountMinor\":100,", "\"amountMinor\":150,"),201);
        assertEquals(2,next.path("versionNumber").intValue());
        assertEquals(d.offer().toString(),next.path("parentOfferId").stringValue());
        rejected(d.url(true,"/accept"),bearer,d.action(),409);
        var latest=UUID.fromString(next.path("id").stringValue());
        var confirmed=send(d.url(true,"/accept"),bearer,d.action().replace(d.offer().toString(),latest.toString()),200);
        assertEquals("ACCEPTED",confirmed.path("applicationStatus").stringValue());
        assertEquals("CONFIRMED",confirmed.path("status").stringValue());
        assertEquals("AGREED",confirmed.path("currentOffer").path("state").stringValue());
        assertEquals(original,db.queryForMap("select * from offer_versions where id=?",d.offer()));
        assertEquals(Set.of(owner.getId(),creator.getId()),new HashSet<>(db.queryForList(
                "select user_id from offer_acceptances where offer_version_id=?",UUID.class,latest)));
        assertEquals(1,db.queryForObject("""
            select count(*) from collaborations n join applications a on a.id=n.application_id
            join audit_events e on e.entity_id=n.id and e.action='COLLABORATION_CONFIRMED'
            join offer_versions v on v.id=n.current_offer_version_id
            where n.id=? and n.confirmed_at=a.updated_at and n.updated_at=e.created_at and e.created_at=n.confirmed_at
            and a.proposed_amount_minor is null and a.currency is null and v.amount_minor=150
            and v.deliverables_snapshot->>'schemaVersion'='1' and e.actor_user_id=? and e.ip_address is null
            and not exists(select from payment_obligations where collaboration_id=n.id)
            and not exists(select from deliverables where collaboration_id=n.id)
            """,Integer.class,d.id(),owner.getId()));
        rejected(d.url(true,"/decline"),bearer,d.action(),409);
        var page=fetch(d.url(false,"/offers?size=1"),creatorBearer,200);
        assertEquals(2,page.path("totalElements").intValue());
        var older=fetch(d.url(true,"/offers?beforeVersion=2&size=1"),bearer,200);
        assertEquals(1,older.path("totalElements").intValue());
        assertEquals("SUPERSEDED",older.path("items").get(0).path("state").stringValue());
    }

    @ParameterizedTest @ValueSource(booleans={true,false})
    void expiredReplacementAndDecline(boolean business) throws Exception {
        var d=open();
        db.update("update offer_versions set created_at=now()-interval '8 days',expires_at=now()-interval '1 day' where id=?",d.offer());
        db.update("update offer_acceptances set accepted_at=(select created_at from offer_versions where id=?) where offer_version_id=?",d.offer(),d.offer());
        rejected(d.url(false,"/accept"),creatorBearer,d.action(),409);
        String token=business?bearer:creatorBearer;
        var next=send(d.url(business,"/offers"),token,d.counter(),201);
        String expected=d.action().replace(d.offer().toString(),next.path("id").stringValue());
        db.update("update campaigns set end_date=current_date-1,start_date=current_date-2 where id=?",campaign);
        var result=send(d.url(business,"/decline"),token,expected,200);
        assertEquals("CANCELLED",result.path("status").stringValue());
        assertEquals("PENDING",result.path("applicationStatus").stringValue());
        assertEquals("DECLINED",result.path("currentOffer").path("state").stringValue());
        rejected(d.url(business,"/decline"),token,expected,409);
        db.update("update campaigns set end_date=current_date+2 where id=?",campaign);
        rejected(start,bearer,FORM,409);
    }

    @ParameterizedTest @ValueSource(strings={"init","offers","accept","decline"})
    void auditRollback(String operation) throws Exception {
        var d=operation.equals("init")?null:open();
        var before=snapshot();
        db.execute("""
            create function reject_c5() returns trigger language plpgsql as $$ begin
              if new.action like '%CONFIRMED' then raise exception 'forced'; end if;
              return null; end $$;
            create trigger reject_c5 before insert on audit_events for each row execute function reject_c5()
            """);
        try {
            if (d==null) rejected(start,bearer,FORM,500);
            else rejected(d.url(false,"/"+operation),creatorBearer,operation.equals("offers")?d.counter():d.action(),500);
        } finally { db.execute("drop trigger reject_c5 on audit_events; drop function reject_c5()"); }
        assertEquals(before,snapshot());
    }

    @ParameterizedTest @ValueSource(strings={"CONFIRMED","IN_PROGRESS","COMPLETED","missing","currency","assent","status","evidence"})
    void historicalCommitments(String mode) throws Exception {
        var a=open();
        send(a.url(false,"/accept"),creatorBearer,a.action(),200);
        var b=open(campaign,apply(campaign));
        db.update("update campaigns set budget_minor=199 where id=?",campaign);
        switch(mode) {
            case "missing" -> db.update("update collaborations set current_offer_version_id=null where id=?",a.id());
            case "currency" -> db.update("update offer_versions set currency='USD' where id=?",a.offer());
            case "assent" -> db.update("delete from offer_acceptances where offer_version_id=?",a.offer());
            case "status" -> db.update("update applications set status='PENDING' where id=?",a.application());
            case "evidence" -> db.update("update audit_events set metadata='{}' where entity_id=? and action='COLLABORATION_CONFIRMED'",a.id());
            default -> db.update("update collaborations set status=? where id=?",mode,a.id());
        }
        boolean valid=Set.of("CONFIRMED","IN_PROGRESS","COMPLETED").contains(mode);
        rejected(b.url(false,"/accept"),b.applicant(),b.action(),valid?409:500);
        pending(b);
        if (valid) {
            db.update("update campaigns set budget_minor=200 where id=?",campaign);
            send(b.url(false,"/accept"),b.applicant(),b.action(),200);
        }
    }

    @Test void legacyAndConstraints() throws Exception {
        rejected(start,bearer,FORM.replace("100","5000001"),400);
        db.update("update applications set proposed_amount_minor=25,currency='INR' where id=?",app);
        var d=open();
        var other=open(campaign,apply(campaign));
        assertThrows(DataIntegrityViolationException.class,()->db.update(
                "update collaborations set current_offer_version_id=? where id=?",other.offer(),d.id()));
        assertThrows(DataIntegrityViolationException.class,()->db.update(
                "update offer_versions set parent_version_id=? where id=?",other.offer(),d.offer()));
        var foreign=profile(user(UserRole.BUSINESS_OWNER));
        assertThrows(DataIntegrityViolationException.class,()->db.update(
                "update collaborations set business_profile_id=? where id=?",foreign,d.id()));
        assertThrows(DataIntegrityViolationException.class,()->db.update(
                "update collaborations set creator_profile_id=(select creator_profile_id from collaborations where id=?) where id=?",
                other.id(),d.id()));
        assertThrows(DataIntegrityViolationException.class,()->db.update(
                "insert into offer_acceptances(offer_version_id,user_id) values(?,?)",d.offer(),owner.getId()));
        assertThrows(DataIntegrityViolationException.class,()->db.update("""
                insert into offer_versions(collaboration_id,version_number,created_by_user_id,amount_minor,currency,
                deliverables_snapshot,revision_limit) values(?,1,?,1,'INR','{}',1)
                """,d.id(),owner.getId()));
        db.update("update offer_versions set deliverables_snapshot='{\"legacy\":\"undisclosed\"}' where id=?",d.offer());
        var view=fetch(d.url(true,""),bearer,200);
        assertTrue(view.path("currentOffer").path("deliverables").isNull());
        assertFalse(view.toString().contains("undisclosed"));
        rejected(d.url(false,"/accept"),d.applicant(),d.action(),409);
        db.update("update collaborations set current_offer_version_id=null where id=?",d.id());
        assertTrue(fetch(d.url(true,""),bearer,200).path("currentOffer").isNull());
        var mine=fetch(C,d.applicant(),200);
        assertEquals(1,mine.path("totalElements").intValue());
        assertTrue(mine.path("items").get(0).path("currentOfferState").isNull());
    }

    @ParameterizedTest @ValueSource(strings={"early","future"})
    void invalidProposerTime(String mode) throws Exception {
        var d=open();
        db.update("""
            update offer_acceptances s set accepted_at=case when ?='early'
              then v.created_at-interval '1 microsecond' else v.created_at+interval '1 day' end
            from offer_versions v where v.id=s.offer_version_id and v.id=?
            """,mode,d.offer());
        rejected(d.url(false,"/accept"),d.applicant(),d.action(),409);
        rejected(d.url(false,"/offers"),d.applicant(),d.counter(),409);
        pending(d);
        var other=open(campaign,apply(campaign));
        send(other.url(false,"/accept"),other.applicant(),other.action(),200);
    }

    private UUID anotherCampaign() {
        return historicalCampaign(LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(15));
    }

    @ParameterizedTest @ValueSource(strings={"budget","capacity"})
    void movedCommitment(String mode) throws Exception {
        var destination=anotherCampaign();
        db.update("update campaigns set budget_minor=?,max_creators=? where id=?",
                mode.equals("budget")?100:500,mode.equals("capacity")?1:5,campaign);
        var first=open();
        send(first.url(false,"/accept"),first.applicant(),first.action(),200);
        assertEquals(campaign.toString(),db.queryForObject("""
            select metadata->>'campaignId' from audit_events where entity_type='CAMPAIGN_APPLICATION'
            and action='CAMPAIGN_APPLICATION_SUBMITTED' and entity_id=?
            """,String.class,first.application()));
        db.update("update applications set campaign_id=? where id=?",destination,first.application());
        for (UUID affected:List.of(campaign,destination)) {
            var next=open(affected,apply(affected));
            rejected(next.url(false,"/accept"),next.applicant(),next.action(),500);
            pending(next);
        }
        var unrelated=anotherCampaign();
        var valid=open(unrelated,apply(unrelated));
        send(valid.url(false,"/accept"),valid.applicant(),valid.action(),200);
    }

    @ParameterizedTest @ValueSource(strings={"legacy","duplicate","conflict","malformed","missing","unrelated"})
    void campaignEvidence(String mode) throws Exception {
        var first=open();
        send(first.url(false,"/accept"),first.applicant(),first.action(),200);
        var second=open(campaign,apply(campaign));
        var other=anotherCampaign();
        db.update("update campaigns set budget_minor=199 where id=?",campaign);
        switch(mode) {
            case "legacy" -> db.update("delete from audit_events where entity_id=?",app);
            case "missing","malformed" -> db.update("update audit_events set metadata=?::jsonb where entity_id=?",
                    mode.equals("missing")?"{}":"{\"campaignId\":\"invalid\"}",app);
            default -> db.update("""
                insert into audit_events(actor_user_id,action,entity_type,entity_id,metadata)
                select actor_user_id,case when ?='unrelated' then 'OTHER' else action end,entity_type,entity_id,
                    jsonb_build_object('campaignId',?::text) from audit_events where entity_id=?
                """,mode,(mode.equals("duplicate")?campaign:other).toString().toUpperCase(Locale.ROOT),app);
        }
        boolean corrupt=Set.of("conflict","malformed","missing").contains(mode);
        rejected(second.url(false,"/accept"),second.applicant(),second.action(),corrupt?500:409);
        db.update("update campaigns set budget_minor=200 where id=?",campaign);
        if(corrupt) rejected(second.url(false,"/accept"),second.applicant(),second.action(),500);
        else send(second.url(false,"/accept"),second.applicant(),second.action(),200);
        var third=open(other,apply(other));
        if(mode.equals("conflict")) rejected(third.url(false,"/accept"),third.applicant(),third.action(),500);
        else send(third.url(false,"/accept"),third.applicant(),third.action(),200);
    }

    private void projection(Deal d,String state) throws Exception {
        var before=snapshot();
        assertEquals(state,fetch(B,bearer,200).path("items").get(0).path("currentOfferState").stringValue());
        assertEquals(state,fetch(d.url(true,""),bearer,200).path("currentOffer").path("state").stringValue());
        assertEquals(state,fetch(d.url(false,"/offers"),d.applicant(),200).path("items").get(0).path("state").stringValue());
        assertEquals(before,snapshot());
    }

    @ParameterizedTest @ValueSource(strings={"gap","parent","confirmation","decline","late","early"})
    void inconsistentOpen(String mode) throws Exception {
        var d=open();
        switch(mode) {
            case "gap","parent" -> db.update("update offer_versions set version_number=?,parent_version_id=? where id=?",
                    mode.equals("gap")?2:1,mode.equals("gap")?null:d.offer(),d.offer());
            case "late","early" -> db.update("""
                update offer_acceptances set accepted_at=now()+case when ?='late' then interval '1 day'
                  else interval '-1 day' end where offer_version_id=?
                """,mode,d.offer());
            default -> db.update("""
                insert into audit_events(actor_user_id,action,entity_type,entity_id,metadata)
                values(?,?,'COLLABORATION',?,jsonb_build_object('currentOfferId',gen_random_uuid()))
                """,creator.getId(),mode.equals("decline")?"NEGOTIATION_DECLINED":"COLLABORATION_CONFIRMED",d.id());
        }
        projection(d,"HISTORICAL");
        rejected(d.url(false,"/accept"),d.applicant(),d.action(),409);
        rejected(d.url(false,"/offers"),d.applicant(),d.counter(),409);
        rejected(d.url(true,"/decline"),bearer,d.action(),409);
        // pending() also asserts no confirmation audit, except the deliberately seeded one.
        if (!mode.equals("confirmation")) pending(d);
    }

    @ParameterizedTest @ValueSource(strings={"currency","amount","time","assent","parent","audit","terms","expired"})
    void historicalAgreement(String mode) throws Exception {
        var d=open();
        assertTrue(db.queryForObject("""
            select accepted_at=created_at from offer_acceptances join offer_versions v on v.id=offer_version_id
            where v.id=?
            """,Boolean.class,d.offer()));
        send(d.url(false,"/accept"),d.applicant(),d.action(),200);
        assertTrue(db.queryForObject("""
            select accepted_at=confirmed_at from collaborations join offer_acceptances on offer_version_id=current_offer_version_id
            where collaborations.id=? and user_id=?
            """,Boolean.class,d.id(),creator.getId()));
        switch(mode) {
            case "currency" -> db.update("update offer_versions set currency='USD' where id=?",d.offer());
            case "amount" -> db.update("update campaigns set budget_minor=99 where id=?",campaign);
            case "time" -> db.update("update offer_acceptances set accepted_at=now()+interval '1 day' where offer_version_id=?",d.offer());
            case "assent" -> db.update("delete from offer_acceptances where offer_version_id=? and user_id=?",d.offer(),creator.getId());
            case "parent" -> db.update("update offer_versions set parent_version_id=id where id=?",d.offer());
            case "audit" -> db.update("update audit_events set metadata='{}' where entity_id=? and action='COLLABORATION_CONFIRMED'",d.id());
            case "terms" -> db.update("update offer_versions set deliverables_snapshot='[]' where id=?",d.offer());
            case "expired" -> {
                db.update("update offer_versions set created_at=created_at-interval '8 days',expires_at=expires_at-interval '8 days' where id=?",d.offer());
                db.update("update offer_acceptances set accepted_at=accepted_at-interval '8 days' where offer_version_id=?",d.offer());
                db.update("update collaborations set created_at=created_at-interval '8 days',confirmed_at=confirmed_at-interval '8 days',updated_at=updated_at-interval '8 days' where id=?",d.id());
                db.update("update audit_events set created_at=created_at-interval '8 days' where entity_id=?",d.id());
                db.update("delete from verification_applications where business_profile_id=?",profile);
            }
        }
        projection(d,mode.equals("expired")?"AGREED":"HISTORICAL");
    }

    private Deal contradictoryCompletion(String mode) throws Exception {
        var d=open();
        boolean expired=mode.equals("expired");
        boolean cancelled=mode.equals("cancelled");
        if (expired) {
            assertEquals(1,db.update("""
                update offer_versions set created_at=created_at-interval '8 days',expires_at=expires_at-interval '8 days'
                where id=?
                """,d.offer()));
            assertEquals(1,db.update("""
                update offer_acceptances set accepted_at=(select created_at from offer_versions where id=?)
                where offer_version_id=?
                """,d.offer(),d.offer()));
        }
        if (cancelled) send(d.url(true,"/decline"),bearer,d.action(),200);
        else pending(d);
        projection(d,cancelled?"DECLINED":expired?"EXPIRED":"CURRENT");
        assertEquals(1,db.update("""
            update collaborations set completed_at=now()
            where id=? and status=? and confirmed_at is null and completed_at is null
            """,d.id(),cancelled?"CANCELLED":"NEGOTIATING"));
        return d;
    }

    @ParameterizedTest @ValueSource(strings={"counter","replace","accept","decline"})
    void completionBlocksMutation(String operation) throws Exception {
        var d=contradictoryCompletion(operation.equals("replace")?"expired":"active");
        switch (operation) {
            case "counter" -> rejected(d.url(false,"/offers"),d.applicant(),d.counter(),409);
            case "replace" -> rejected(d.url(true,"/offers"),bearer,d.counter(),409);
            case "accept" -> rejected(d.url(false,"/accept"),d.applicant(),d.action(),409);
            case "decline" -> rejected(d.url(true,"/decline"),bearer,d.action(),409);
            default -> fail(operation);
        }
        pending(d);
    }

    @ParameterizedTest @ValueSource(strings={"active","expired","cancelled"})
    void completionPresentation(String mode) throws Exception {
        var d=contradictoryCompletion(mode);
        var before=snapshot();
        var summary=fetch(B,bearer,200).path("items").get(0);
        var detail=fetch(d.url(true,""),bearer,200);
        var history=fetch(d.url(false,"/offers"),d.applicant(),200).path("items").get(0);
        assertEquals(d.id().toString(),summary.path("id").stringValue());
        assertEquals(d.id().toString(),detail.path("id").stringValue());
        assertEquals(d.offer().toString(),summary.path("currentOfferId").stringValue());
        assertEquals(d.offer().toString(),detail.path("currentOffer").path("id").stringValue());
        assertEquals(d.offer().toString(),history.path("id").stringValue());
        assertEquals(before,snapshot());
        assertEquals("HISTORICAL/HISTORICAL/HISTORICAL",String.join("/",summary.path("currentOfferState").stringValue(),
                detail.path("currentOffer").path("state").stringValue(),history.path("state").stringValue()));
    }

    @ParameterizedTest @ValueSource(booleans={true,false})
    void completedAccounting(boolean stamped) throws Exception {
        var d=open();
        send(d.url(false,"/accept"),d.applicant(),d.action(),200);
        assertEquals(1,db.update("""
            update collaborations set status='COMPLETED',
              completed_at=case when ? then confirmed_at+interval '1 microsecond' else null end
            where id=? and status='CONFIRMED'
            """,stamped,d.id()));
        projection(d,"AGREED");
        String row="select row_to_json(n)::text from collaborations n where id=?";
        var completed=db.queryForObject(row,String.class,d.id());
        var next=open(campaign,apply(campaign));
        db.update("update campaigns set budget_minor=199,max_creators=2 where id=?",campaign);
        rejected(next.url(false,"/accept"),next.applicant(),next.action(),409);
        db.update("update campaigns set budget_minor=200,max_creators=1 where id=?",campaign);
        rejected(next.url(false,"/accept"),next.applicant(),next.action(),409);
        db.update("update campaigns set max_creators=2 where id=?",campaign);
        send(next.url(false,"/accept"),next.applicant(),next.action(),200);
        assertEquals(completed,db.queryForObject(row,String.class,d.id()));
    }
}
