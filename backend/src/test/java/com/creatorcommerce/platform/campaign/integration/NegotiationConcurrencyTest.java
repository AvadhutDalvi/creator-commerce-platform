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

import com.creatorcommerce.platform.campaign.repository.*;
import com.creatorcommerce.platform.campaign.service.CampaignPublicationTime;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.mockito.Mockito.*;

class NegotiationConcurrencyTest extends NegotiationPostgresFixture {
    @org.springframework.beans.factory.annotation.Autowired
    com.creatorcommerce.platform.campaign.service.NegotiationQueryService reads;
    @MockitoSpyBean NegotiationRepository negotiations;
    @MockitoSpyBean CampaignApplicationRepository applications;
    @MockitoSpyBean CampaignCommitmentRepository commitments;
    @MockitoSpyBean NegotiationQueryRepository queries;
    @MockitoSpyBean CampaignPublicationTime clock;

    private int pid() { return db.queryForObject("select pg_backend_pid()",Integer.class); }

    private void blocked(int waiter,int holder) {
        assertNotEquals(waiter,holder);
        long until=System.nanoTime()+SECONDS.toNanos(10);
        while (System.nanoTime()<until) {
            if (db.queryForObject("select ?=any(pg_blocking_pids(?))",Boolean.class,holder,waiter)) {
                System.out.printf("C5 observed wait pid=%d blocker=%d%n",waiter,holder);
                return;
            }
        }
        fail("Expected PostgreSQL lock wait");
    }

    private int accept(Deal d) throws Exception { return code(d.url(false,"/accept"),d.applicant(),d.action()); }
    private int counter(Deal d) throws Exception { return code(d.url(false,"/offers"),d.applicant(),d.counter()); }

    // Stop the first transaction after its campaign lock. Observe the second connection waiting before release.
    private void race(Callable<Integer> first,Callable<Integer> second,int firstStatus,int secondStatus,boolean independent)
            throws Exception {
        var holder=new CompletableFuture<Integer>();
        var waiter=new CompletableFuture<Integer>();
        var release=new CountDownLatch(1);
        var leader=new AtomicBoolean(true);
        doAnswer(call->{
            assertEquals("read committed",db.queryForObject("show transaction_isolation",String.class));
            assertEquals("off",db.queryForObject("show transaction_read_only",String.class));
            if (leader.getAndSet(false)) {
                call.callRealMethod();
                holder.complete(pid());
                assertTrue(release.await(20,SECONDS));
            } else {
                waiter.complete(pid());
                call.callRealMethod();
            }
            return null;
        }).when(negotiations).lockCampaign(any());
        try(var workers=Executors.newFixedThreadPool(2)) {
            var a=workers.submit(first);
            Future<Integer> b;
            try {
                int pid=holder.get(10,SECONDS);
                b=workers.submit(second);
                int contender=waiter.get(10,SECONDS);
                if (independent) {
                    assertNotEquals(pid,contender);
                    assertEquals(secondStatus,b.get(10,SECONDS));
                } else blocked(contender,pid);
            } finally { release.countDown(); }
            assertEquals(firstStatus,a.get(10,SECONDS));
            assertEquals(secondStatus,b.get(10,SECONDS));
        }
    }

    @Test void C01_duplicateInitiation() throws Exception {
        race(()->code(start,bearer,FORM),()->code(start,bearer,FORM),201,409,false);
        assertEquals(1,db.queryForObject("""
            select count(*) from collaborations n join offer_versions v on v.collaboration_id=n.id
            join audit_events e on e.entity_id=n.id where n.application_id=? and e.action='NEGOTIATION_INITIATED'
            """,Integer.class,app));
    }

    @ParameterizedTest @ValueSource(strings={"C02","C03","C04","C05","C19"})
    void sameOffer(String scenario) throws Exception {
        var d=open();
        boolean expired=scenario.equals("C19");
        if (expired) db.update("update offer_versions set created_at=now()-interval '8 days',expires_at=now()-interval '1 day' where id=?",d.offer());
        if (expired) db.update("update offer_acceptances set accepted_at=(select created_at from offer_versions where id=?) where offer_version_id=?",d.offer(),d.offer());
        boolean confirming=Set.of("C04","C05").contains(scenario);
        race(()->confirming?accept(d):counter(d),()->switch(scenario) {
            case "C02" -> counter(d);
            case "C04" -> code(d.url(true,"/decline"),bearer,d.action());
            case "C19" -> code(d.url(true,"/offers"),bearer,d.counter());
            default -> accept(d);
        },confirming?200:201,409,false);
        assertEquals(confirming?"CONFIRMED":"NEGOTIATING",db.queryForObject(
                "select status from collaborations where id=?",String.class,d.id()));
        assertEquals(confirming?1:2,db.queryForObject("select count(*) from offer_versions where collaboration_id=?",Integer.class,d.id()));
        assertEquals(2,db.queryForObject("""
            select count(*) from offer_acceptances s join offer_versions v on v.id=s.offer_version_id where v.collaboration_id=?
            """,Integer.class,d.id()));
    }

    @ParameterizedTest @ValueSource(strings={"C06","C07","C08","C09","C14"})
    void competingCommitments(String scenario) throws Exception {
        var a=open();
        var b=open(campaign,apply(campaign));
        boolean rollback=Set.of("C09","C14").contains(scenario);
        boolean both=scenario.equals("C08");
        int cap=scenario.equals("C06") || rollback?1:2;
        int money=scenario.equals("C07")?199:200;
        db.update("update campaigns set budget_minor=?,max_creators=? where id=?",money,cap,campaign);
        if (rollback) db.execute("""
            create function fail_confirmation() returns trigger language plpgsql as $$ begin
            if new.entity_id='%s' then %s end if; return new; end $$;
            create trigger fail_confirmation before insert on audit_events for each row execute function fail_confirmation()
            """.formatted(a.id(),scenario.equals("C14")?"raise exception 'audit rejected';":"return null;"));
        var seen=new CopyOnWriteArrayList<Integer>();
        doAnswer(call->{
            seen.add(db.queryForObject("""
                select count(*) from collaborations n join applications a on a.id=n.application_id
                where a.campaign_id=? and n.status='CONFIRMED'
                """,Integer.class,campaign));
            return call.callRealMethod();
        }).when(commitments).check(any(),any());
        try {
            race(()->accept(a),()->accept(b),rollback?500:200,both||rollback?200:409,false);
        } finally {
            if(rollback) db.execute("drop trigger fail_confirmation on audit_events; drop function fail_confirmation()");
        }
        assertEquals(List.of(0,rollback?0:1),seen);
        if(!both) pending(rollback?a:b);
        assertEquals(both?2:1,db.queryForObject("""
            select count(*) from collaborations n join applications a on a.id=n.application_id
            join offer_versions v on v.id=n.current_offer_version_id
            where a.campaign_id=? and n.status='CONFIRMED' and a.status='ACCEPTED'
            having count(*)<=? and sum(v.amount_minor)<=?
            """,Integer.class,campaign,cap,money));
    }

    @ParameterizedTest @ValueSource(strings={"C10","C11","C12","C13","C16"})
    void decisionAfterWait(String scenario) throws Exception {
        boolean initial=scenario.equals("C16");
        var d=initial?null:open();
        var connection=new CompletableFuture<Integer>();
        doAnswer(call->{connection.complete(pid());return call.callRealMethod();}).when(negotiations).lockCampaign(any());
        var instant=new AtomicReference<>(Instant.now());
        var midnight=LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(1)
                .atStartOfDay(ZoneId.of("Asia/Kolkata")).toInstant();
        if(scenario.equals("C12")) {
            db.update("update campaigns set start_date=?,end_date=? where id=?",
                    midnight.atZone(ZoneId.of("Asia/Kolkata")).toLocalDate().minusDays(2),
                    midnight.atZone(ZoneId.of("Asia/Kolkata")).toLocalDate().minusDays(1),campaign);
            instant.set(midnight.minusNanos(1000));
        }
        var ticks=new AtomicInteger();
        doAnswer(call->{
            ticks.incrementAndGet();
            return new CampaignPublicationTime(Clock.fixed(instant.get(),ZoneOffset.UTC)).submissionTime();
        }).when(clock).submissionTime();
        try(var workers=Executors.newSingleThreadExecutor()) {
            var result=tx.execute(status->{
                int holder=pid();
                switch(scenario) {
                    case "C10" -> db.update("update users set is_active=false where id=?",creator.getId());
                    case "C11" -> db.update("update users set role='ADMIN' where id=?",owner.getId());
                    default -> db.queryForObject("select id from campaigns where id=? for update",UUID.class,campaign);
                }
                var request=workers.submit(()->initial?code(start,bearer,FORM):accept(d));
                blocked(connection.orTimeout(10,SECONDS).join(),holder);
                assertEquals(0,ticks.get());
                if(scenario.equals("C12")) {
                    instant.set(midnight);
                }
                if(scenario.equals("C13")) instant.set(db.queryForObject("select expires_at from offer_versions where id=?",
                        OffsetDateTime.class,d.offer()).toInstant());
                return request;
            });
            assertEquals(initial?201:scenario.equals("C10")?403:409,result.get(10,SECONDS));
            if(!initial) pending(d);
            if(initial) assertTrue(db.queryForObject("""
                select exists(select from pg_trigger where tgname='trg_validate_collaboration_business' and tgenabled='O')
                """,Boolean.class));
        }
    }

    @Test void C15_sharedApplicationLock() throws Exception {
        prepareCreator();
        var holder=new CompletableFuture<Integer>();
        var contender=new CompletableFuture<Integer>();
        var release=new CountDownLatch(1);
        doAnswer(call->{
            call.callRealMethod();
            holder.complete(pid());
            assertTrue(release.await(20,SECONDS));
            return null;
        }).when(applications).lockParticipants(any(),any());
        doAnswer(call->{contender.complete(pid());return call.callRealMethod();}).when(negotiations).lockCampaign(any());
        try(var workers=Executors.newFixedThreadPool(2)) {
            var c4=workers.submit(()->code(DISCOVERY+"/"+campaign+"/applications",creatorBearer,"{}"));
            Future<Integer> c5;
            try {
                int writer=holder.get(10,SECONDS);
                c5=workers.submit(()->code(start,bearer,FORM));
                blocked(contender.get(10,SECONDS),writer);
            } finally { release.countDown(); }
            assertEquals(201,c4.get(10,SECONDS));
            assertEquals(201,c5.get(10,SECONDS));
        }
    }

    @ParameterizedTest @ValueSource(strings={"C17","C18"})
    void stableHistory(String scenario) throws Exception {
        var d=open();
        var original=fetch(d.url(true,""),bearer,200);
        var originalHistory=fetch(d.url(true,"/offers"),bearer,200);
        var second=apply(campaign);
        var ready=new CompletableFuture<Integer>();
        var release=new CountDownLatch(1);
        doAnswer(call->{
            var rows=call.callRealMethod();
            assertEquals("repeatable read",db.queryForObject("show transaction_isolation",String.class));
            assertEquals("on",db.queryForObject("show transaction_read_only",String.class));
            // The second list request must see the later state in a new transaction.
            if (!ready.complete(pid())) return rows;
            assertTrue(release.await(20,SECONDS));
            // Join the paused list transaction after the writer commits.
            var detail=reads.get(true,d.id());
            var page=reads.history(true,d.id(),new com.creatorcommerce.platform.campaign.dto.NegotiationRequests.Window(0,20,null));
            assertEquals("PENDING",detail.applicationStatus());
            assertEquals("NEGOTIATING",detail.status());
            assertNull(detail.confirmedAt());
            assertEquals(1,page.totalElements());
            assertEquals(List.of(detail.currentOffer()),page.items());
            var offer=detail.currentOffer();
            assertEquals(d.offer(),offer.id());
            assertEquals("CURRENT",offer.state());
            assertEquals(100L,offer.amountMinor());
            assertEquals("Video",offer.deliverables().getFirst().title());
            assertEquals("Demo",offer.deliverables().getFirst().description());
            assertEquals(1,offer.revisionLimit());
            assertEquals("Offer",offer.note());
            assertEquals(detail.updatedAt(),offer.createdAt());
            return rows;
        }).when(queries).list(any(),any());
        boolean accept=scenario.equals("C18");
        try(var worker=Executors.newSingleThreadExecutor()) {
            var read=worker.submit(()->fetch(B,bearer,200));
            try {
                ready.get(10,SECONDS);
                if(accept) assertEquals(200,accept(d)); else assertEquals(201,counter(d));
                open(campaign,second);
            } finally { release.countDown(); }
            var earlier=read.get(10,SECONDS);
            assertEquals(1,earlier.path("totalElements").intValue());
            var old=earlier.path("items").get(0);
            assertEquals("NEGOTIATING",old.path("status").stringValue());
            assertEquals("CURRENT",old.path("currentOfferState").stringValue());
            assertEquals(1,old.path("currentVersionNumber").intValue());
            assertEquals("PENDING",old.path("applicationStatus").stringValue());
            assertEquals(d.offer().toString(),old.path("currentOfferId").stringValue());
            assertEquals(original.path("updatedAt"),old.path("updatedAt"));
            assertTrue(old.path("confirmedAt").isNull());
            assertEquals(2,fetch(B,bearer,200).path("totalElements").intValue());
            var latest=fetch(d.url(true,""),bearer,200);
            assertEquals(accept?"CONFIRMED":"NEGOTIATING",latest.path("status").stringValue());
            assertEquals(accept?1:2,latest.path("currentOffer").path("versionNumber").intValue());
            assertEquals(accept?"ACCEPTED":"PENDING",latest.path("applicationStatus").stringValue());
            var current=latest.path("currentOffer");
            assertEquals(accept?"AGREED":"CURRENT",current.path("state").stringValue());
            assertEquals(accept,current.path("id").stringValue().equals(d.offer().toString()));
            assertEquals(accept?latest.path("confirmedAt"):current.path("createdAt"),latest.path("updatedAt"));
            assertEquals(!accept,latest.path("confirmedAt").isNull());
            var history=fetch(d.url(true,"/offers"),bearer,200);
            assertEquals(accept?1:2,history.path("totalElements").intValue());
            assertEquals(current,history.path("items").get(0));
            for(String key:List.of("amountMinor","deliverables","revisionLimit","note"))
                assertEquals(originalHistory.path("items").get(0).path(key),current.path(key));
            if(!accept) {
                assertEquals(d.offer().toString(),history.path("items").get(1).path("id").stringValue());
                assertEquals("SUPERSEDED",history.path("items").get(1).path("state").stringValue());
            }
        }
    }

    @Test void C20_independentCampaigns() throws Exception {
        var a=open();
        var other=historicalCampaign(LocalDate.now().plusDays(10));
        var b=open(other,apply(other));
        race(()->accept(a),()->accept(b),200,200,true);
    }
}
