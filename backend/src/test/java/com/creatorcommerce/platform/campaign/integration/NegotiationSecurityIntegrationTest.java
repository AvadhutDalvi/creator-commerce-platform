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

class NegotiationSecurityIntegrationTest extends NegotiationPostgresFixture {
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    com.creatorcommerce.platform.campaign.service.NegotiationService writes;

    @ParameterizedTest @ValueSource(booleans={true,false})
    void inheritedSecurity(boolean business) throws Exception {
        var d=open();
        var caller=business?owner:creator;
        var correct=business?bearer:creatorBearer;
        var wrong=business?creatorBearer:bearer;
        var stranger=user(UserRole.BUSINESS_OWNER);
        profile(stranger);
        var foreign=business?auth(stranger):applyAndGetBearer();
        var paths=new LinkedHashMap<String,String>();
        if(business) paths.put(start,FORM);
        for(String op:List.of("offers","accept","decline"))
            paths.put(d.url(business,"/"+op),op.equals("offers")?d.counter():d.action());
        var before=snapshot();
        org.mockito.Mockito.clearInvocations(writes);
        for(var path:paths.keySet()) {
            for(String body:List.of(paths.get(path),"{","x".repeat(65537))) {
                mvc.perform(post(path).contentType("application/json").content(body))
                        .andExpect(status().isUnauthorized());
                assertEquals(403,code(path,wrong,body));
            }
        }
        org.mockito.Mockito.verifyNoInteractions(writes);
        assertEquals(before,snapshot());
        for(var entry:paths.entrySet()) rejected(entry.getKey(),foreign,entry.getValue(),404);
        db.update("update users set is_active=false where id=?",caller.getId());
        for(var entry:paths.entrySet()) rejected(entry.getKey(),correct,entry.getValue(),403);
        db.update("update users set is_active=true,role='ADMIN' where id=?",caller.getId());
        for(var entry:paths.entrySet()) rejected(entry.getKey(),correct,entry.getValue(),403);
    }

    private String applyAndGetBearer() {
        prepareCreator();
        return creatorBearer;
    }

    @Test void lateNonPendingAndUnrelatedApplicants() throws Exception {
        rejected(route(campaign,UUID.randomUUID()),bearer,FORM,404);
        rejected(route(UUID.randomUUID(),app),bearer,FORM,404);
        rejected(start,auth(user(UserRole.BUSINESS_OWNER)),FORM,404);
        db.update("update applications set status='WITHDRAWN' where id=?",app);
        rejected(start,bearer,FORM,409);
        mvc.perform(post(start).header("Authorization",bearer).contentType("text/plain").content(FORM))
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test void reassignedHistoricalCreatorCannotReadOrAccept() throws Exception {
        var d=open();
        var replacement=user(UserRole.CREATOR);
        db.update("update creator_profiles set user_id=? where user_id=?",replacement.getId(),creator.getId());
        fetch(C,creatorBearer,404);
        assertEquals(0,fetch(C,auth(replacement),200).path("totalElements").intValue());
        fetch(d.url(false,""),auth(replacement),404);
        rejected(d.url(false,"/accept"),auth(replacement),d.action(),404);
    }

    @Test void authorization() throws Exception {
        mvc.perform(get(B)).andExpect(status().isUnauthorized());
        mvc.perform(get(C).header("Authorization","Bearer invalid")).andExpect(status().isUnauthorized());
        rejected(start,creatorBearer,FORM,403);
        rejected(start,auth(user(UserRole.ADMIN)),FORM,403);
        var stranger=user(UserRole.BUSINESS_OWNER);
        rejected(start,auth(stranger),FORM,404);
        profile(stranger);
        rejected(start,auth(stranger),FORM,404);
        var d=open();
        fetch(d.url(true,""),creatorBearer,403);
        fetch(d.url(false,""),bearer,403);
        fetch(d.url(true,""),auth(stranger),404);
        var another=open(campaign,apply(campaign));
        fetch(d.url(false,"/offers"),another.applicant(),404);
        rejected(d.url(false,"/accept"),another.applicant(),d.action(),404);
        rejected(d.url(false,"/accept"),d.applicant(),another.action(),404);
        var page=fetch(C+"?page=00&size=050",another.applicant(),200);
        assertEquals(1,page.path("totalElements").intValue());
        assertFalse(page.toString().contains(d.id().toString()));
        var detail=fetch(d.url(true,""),bearer,200);
        assertEquals(9,detail.size());
        assertEquals(12,detail.path("currentOffer").size());
        assertFalse(detail.toString().contains(owner.getId().toString()));
        assertFalse(detail.toString().contains("userId"));
        assertFalse(detail.toString().contains("email"));
        db.update("update users set role='ADMIN' where id=?",creator.getId());
        fetch(C,creatorBearer,403);
        rejected(another.url(false,"/accept"),creatorBearer,another.action(),403);
        fetch(another.url(true,""),bearer,200);
        send(another.url(true,"/decline"),bearer,another.action(),200);
    }

    @Test void historicalScopeAndVisibility() throws Exception {
        db.update("update categories set is_active=false where id=?",category);
        var d=open();
        db.update("delete from verification_applications where business_profile_id=?",profile);
        rejected(d.url(false,"/accept"),creatorBearer,d.action(),409);
        rejected(d.url(false,"/offers"),creatorBearer,d.counter(),409);
        fetch(d.url(true,"/offers"),bearer,200);
        db.update("update users set is_active=false where id=?",owner.getId());
        fetch(B,bearer,403);
        fetch(d.url(false,""),creatorBearer,200);
        send(d.url(false,"/decline"),creatorBearer,d.action(),200);
    }

    @Test void contradictoryBindingHiddenEverywhere() throws Exception {
        var d=open();
        db.update("insert into offer_acceptances(offer_version_id,user_id) values(?,?)",d.offer(),user(UserRole.ADMIN).getId());
        for(boolean business:List.of(true,false)) {
            var token=business?bearer:creatorBearer;
            var list=fetch(business?B:C,token,200);
            assertEquals(0,list.path("totalElements").intValue());
            assertTrue(list.path("items").isEmpty());
            fetch(d.url(business,""),token,404);
            fetch(d.url(business,"/offers"),token,404);
            rejected(d.url(business,"/decline"),token,d.action(),404);
        }
    }

    @Test void visibilityParity() throws Exception {
        db.update("update campaigns set title=' bad' where id=?",campaign);
        rejected(start,bearer,FORM,404);
        db.update("update campaigns set title='Good', start_date=current_date+2,end_date=current_date+3 where id=?",campaign);
        var d=open();
        db.update("update campaigns set start_date=current_date-3,end_date=current_date-2 where id=?",campaign);
        rejected(d.url(false,"/accept"),creatorBearer,d.action(),409);
        fetch(d.url(false,"/offers"),creatorBearer,200);
    }
}
