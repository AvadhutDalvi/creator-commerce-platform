package com.creatorcommerce.platform.campaign.support;

import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

public abstract class NegotiationPostgresFixture extends CampaignPostgresFixture {
    protected static final String B="/api/business/negotiations", C="/api/creator/negotiations";
    protected static final String FORM="""
            {"amountMinor":100,"revisionLimit":1,"deliverables":[{"title":"Video","description":"Demo"}],"note":"Offer"}
            """.strip();
    protected UUID campaign, app;
    protected String start;

    @BeforeEach
    void applicant() throws Exception {
        historical("APPROVED");
        campaign=historicalCampaign(LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(30));
        app=apply(campaign);
        start=route(campaign,app);
        assertEquals(18,db.queryForObject("select count(*) from flyway_schema_history where success and version is not null",Integer.class));
    }

    protected UUID apply(UUID id) throws Exception {
        prepareCreator();
        return UUID.fromString(send(DISCOVERY+"/"+id+"/applications",creatorBearer,"{}",201).path("id").stringValue());
    }

    protected String route(UUID id,UUID application) {
        return ROOT+"/"+id+"/applications/"+application+"/negotiations";
    }

    protected int code(String path,String who,String body) throws Exception {
        return mvc.perform(post(path).header("Authorization",who).contentType("application/json").content(body))
                .andReturn().getResponse().getStatus();
    }

    protected JsonNode send(String path,String who,String body,int expected) throws Exception {
        var result=mvc.perform(post(path).header("Authorization",who).contentType("application/json").content(body));
        if (expected<300) result.andExpect(header().string("Cache-Control","private, no-store, max-age=0"));
        return data(result,expected);
    }

    protected JsonNode fetch(String path,String who,int expected) throws Exception {
        var result=mvc.perform(get(path).header("Authorization",who));
        if (expected==200) result.andExpect(header().string("Cache-Control","private, no-store, max-age=0"));
        return data(result,expected);
    }

    protected record Deal(UUID id, UUID application, UUID offer, String applicant) {
        public String url(boolean business,String suffix) { return (business?B:C)+"/"+id+suffix; }
        public String action() { return "{\"expectedCurrentOfferId\":\""+offer+"\"}"; }
        public String counter() { return action().replace("}",",")+FORM.substring(1); }
    }

    protected Deal open(UUID id, UUID application) throws Exception {
        var result=send(route(id,application),bearer,FORM,201);
        assertEquals("PENDING",result.path("applicationStatus").stringValue());
        assertEquals("NEGOTIATING",result.path("status").stringValue());
        return new Deal(UUID.fromString(result.path("id").stringValue()),application,
                UUID.fromString(result.path("currentOffer").path("id").stringValue()),creatorBearer);
    }

    protected Deal open() throws Exception { return open(campaign,app); }

    protected void pending(Deal d) {
        assertEquals(1,db.queryForObject("""
            select count(*) from collaborations n join applications a on n.application_id=a.id
            join offer_versions v on n.current_offer_version_id=v.id
            where n.id=? and a.id=? and n.status='NEGOTIATING' and n.confirmed_at is null
            and a.status='PENDING' and v.id=? and (select count(*) from offer_acceptances where offer_version_id=v.id)=1
            and exists(select from offer_acceptances where offer_version_id=v.id and user_id=v.created_by_user_id)
            and not exists(select from audit_events where entity_id=n.id and action='COLLABORATION_CONFIRMED')
            """,Integer.class,d.id(),d.application(),d.offer()));
    }

    protected List<String> snapshot() {
        return db.queryForList("""
            select row_to_json(c)::text from campaigns c
            union all select row_to_json(a)::text from applications a
            union all select row_to_json(n)::text from collaborations n
            union all select row_to_json(v)::text from offer_versions v
            union all select row_to_json(s)::text from offer_acceptances s
            union all select row_to_json(e)::text from audit_events e
            union all select row_to_json(d)::text from deliverables d
            union all select row_to_json(p)::text from payment_obligations p order by 1
            """,String.class);
    }

    protected void rejected(String path,String who,String body,int expected) throws Exception {
        var before=snapshot();
        assertEquals(expected,code(path,who,body));
        assertEquals(before,snapshot());
    }
}
