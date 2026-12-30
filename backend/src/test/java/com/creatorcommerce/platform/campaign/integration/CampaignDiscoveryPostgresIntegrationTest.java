package com.creatorcommerce.platform.campaign.integration;

import com.creatorcommerce.platform.campaign.dto.CampaignDiscoveryRequest;
import com.creatorcommerce.platform.campaign.dto.CreateCampaignDraftRequest;
import com.creatorcommerce.platform.campaign.service.CampaignPublicationTime;
import com.creatorcommerce.platform.campaign.support.CampaignPostgresFixture;
import com.creatorcommerce.platform.identity.entity.UserRole;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.bean.override.convention.TestBean;
import tools.jackson.databind.JsonNode;

import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class CampaignDiscoveryPostgresIntegrationTest extends CampaignPostgresFixture {
    private static final LocalDate TODAY = LocalDate.of(2030, 2, 2);
    @TestBean CampaignPublicationTime publicationTime;

    static CampaignPublicationTime publicationTime() {
        return new CampaignPublicationTime(Clock.fixed(Instant.parse("2030-02-01T18:30:00Z"), ZoneOffset.UTC));
    }

    @Override
    protected String publicationForm() {
        return form().replace("2001-01-01", TODAY.plusDays(1).toString());
    }

    @BeforeEach
    void reader() {
        prepareCreator();
    }

    @AfterEach
    void retireFixtureBusiness() {
        db.update("update users set is_active=false where id=?", owner.getId());
    }

    private void page(JsonNode result, long total, UUID... ids) {
        assertEquals(total, result.get("totalElements").longValue());
        assertEquals(ids.length, result.get("items").size());
        for (int i = 0; i < ids.length; i++) {
            assertEquals(ids[i].toString(), result.get("items").get(i).get("id").stringValue());
        }
    }

    private void hidden(UUID id) throws Exception {
        page(discover(""), 0);
        mvc.perform(get(DISCOVERY + "/" + id).header("Authorization", creatorBearer))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.message").value("Campaign not found"))
                .andExpect(jsonPath("$.data").isEmpty());
    }

    private void visible(UUID id) throws Exception {
        page(discover(""), 1, id);
        assertEquals(id.toString(), discover("/" + id).get("id").stringValue());
    }

    @Test
    void inclusiveExpiryAndImmediateFuturePublication() throws Exception {
        historical("APPROVED");
        hidden(UUID.randomUUID());
        hidden(historicalCampaign(TODAY.minusDays(1)));
        UUID today = historicalCampaign(TODAY);
        visible(today);
        UUID future = publishedDraft();
        assertEquals(TODAY.plusDays(1).toString(), discover("/" + future).get("startDate").stringValue());
        assertEquals(2, discover("").get("totalElements").intValue());
    }

    @ParameterizedTest
    @ValueSource(strings = {"DRAFT", "SUBMITTED_FOR_REVIEW", "NEEDS_CHANGES", "PAUSED", "CLOSED"})
    void otherStatusesNeverDiscoverable(String status) throws Exception {
        historical("APPROVED");
        UUID id = historicalCampaign(TODAY);
        db.update("update campaigns set status=? where id=?", status, id);
        hidden(id);
    }

    @ParameterizedTest
    @ValueSource(strings = {"published_at=null", "currency='USD'", "budget_minor=1000000001", "max_creators=101",
            "title=''", "description=''", "description=repeat('v',5001)", "title=' Launch'", "description='Video '",
            "start_date=date '0001-01-01 BC'", "end_date=date '10000-01-01'"})
    void rejectsOneHistoricalDefectAtATime(String change) throws Exception {
        historical("APPROVED");
        UUID id = historicalCampaign(TODAY);
        db.update("update campaigns set " + change + " where id=?", id);
        hidden(id);
    }

    @Test
    void exactC1EdgesInPostgresAndNoBusinessNameFallback() throws Exception {
        historical("APPROVED");
        UUID id = historicalCampaign(TODAY);
        String spaces = "\t\n\u000b\f\r\u001c\u001d\u001e\u001f \u0085\u00a0\u1680"
                + "\u2000\u2001\u2002\u2003\u2004\u2005\u2006\u2007\u2008\u2009\u200a"
                + "\u2028\u2029\u202f\u205f\u3000";
        assertEquals(spaces, CampaignDiscoveryRequest.EDGE_SPACES);
        for (String edge : spaces.split("")) {
            var c1 = new CreateCampaignDraftRequest(edge + "Launch", "Video" + edge, category, 1, "INR", 1, TODAY, TODAY);
            assertEquals("Launch", c1.title());
            assertEquals("Video", c1.description());
            db.update("update campaigns set title=? where id=?", edge + "Launch", id);
            hidden(id);
            db.update("update campaigns set title='Launch', description=? where id=?", "Video" + edge, id);
            hidden(id);
            db.update("update campaigns set description='Video' where id=?", id);
        }
        for (String name : List.of("", spaces, "\u2007\u0085")) {
            db.update("update business_profiles set business_name=? where id=?", name, profile);
            hidden(id);
        }
        db.update("update business_profiles set business_name=' Studio ' where id=?", profile);
        String accepted = "\u200bA\u2007B\ufeff";
        db.update("update campaigns set title=?, description=? where id=?", accepted, "x".repeat(5000), id);
        visible(id);
        assertEquals(accepted, discover("/" + id).get("title").stringValue());
        assertEquals(" Studio ", discover("/" + id).get("businessName").stringValue());
    }

    @ParameterizedTest
    @ValueSource(strings = {"is_active=false", "role='CREATOR'"})
    void accountChangesAfterPublication(String change) throws Exception {
        historical("APPROVED");
        UUID id = publishedDraft();
        visible(id);
        db.update("update users set " + change + " where id=?", owner.getId());
        hidden(id);
        db.update("update users set is_active=true,role='BUSINESS_OWNER' where id=?", owner.getId());
        visible(id);
    }

    @ParameterizedTest
    @ValueSource(strings = {"NONE", "PENDING", "REJECTED", "FOREIGN", "CREATOR"})
    void onlyApprovalsOfOwningBusinessQualify(String state) throws Exception {
        UUID id = historicalCampaign(TODAY);
        switch (state) {
            case "NONE" -> { }
            case "FOREIGN" -> {
                var other = user(UserRole.BUSINESS_OWNER);
                db.update("""
                        insert into verification_applications(user_id,business_profile_id,account_type,status,submitted_at)
                        values (?,?,'BUSINESS','APPROVED',now())
                        """, other.getId(), profile(other));
            }
            case "CREATOR" -> db.update("""
                    insert into verification_applications(user_id,account_type,status,submitted_at)
                    values (?,'CREATOR','APPROVED',now())
                    """, owner.getId());
            default -> historical(state);
        }
        hidden(id);
    }

    @Test
    void anyApprovalAndAuthoritativeInactiveCategory() throws Exception {
        historical("APPROVED");
        UUID id = publishedDraft();
        historical("APPROVED");
        historical("REJECTED");
        db.update("update campaigns set category='legacy-private' where id=?", id);
        page(discover("?categoryId=" + category), 1, id);
        page(discover("?categoryId=" + newCategory()), 0);
        page(discover("?categoryId=" + UUID.randomUUID()), 0);
        db.update("update categories set is_active=false where id=?", category);
        var filtered = discover("?categoryId=" + category);
        page(filtered, 1, id);
        assertFalse(filtered.get("items").get(0).get("category").get("active").booleanValue());
        var actual = discover("/" + id).get("category");
        assertEquals(category.toString(), actual.get("id").stringValue());
        assertFalse(actual.get("active").booleanValue());
        page(discover("?search=legacy-private"), 0);
    }

    private JsonNode search(String term) throws Exception {
        return data(mvc.perform(get(DISCOVERY).param("search", term).header("Authorization", creatorBearer)), 200);
    }

    @Test
    void literalTitleSearchAndCombinedFilters() throws Exception {
        historical("APPROVED");
        UUID id = historicalCampaign(TODAY);
        String title = "Big  Sale %_\\'! भारत " + Character.toString(0x1f680);
        db.update("update campaigns set title=? where id=?", title, id);
        for (String term : List.of(title, "sALe", "\u0085Big  s\u00a0", "%", "_", "\\", "'!", "भारत", "🚀")) {
            page(search(term), 1, id);
        }
        for (String term : List.of("Video", "C1", "Big Sale", "' OR 1=1 --", "%Sale%", "B_g")) {
            page(search(term), 0);
        }
        page(search(""), 1, id);
        page(search(" \u2007"), 1, id);
        UUID other = historicalCampaign(TODAY);
        db.update("update campaigns set title='Sale',category_id=? where id=?", newCategory(), other);
        historicalCampaign(TODAY);
        UUID expired = historicalCampaign(TODAY.minusDays(1));
        db.update("update campaigns set title='Sale' where id=?", expired);
        page(discover("?categoryId=" + category + "&search=sale"), 1, id);
        String limit = "🚀".repeat(200);
        db.update("update campaigns set title=? where id=?", limit, id);
        page(search(" " + limit + " "), 1, id);
    }

    @Test
    void stableOrderingAndPagination() throws Exception {
        historical("APPROVED");
        UUID newest = historicalCampaign(TODAY);
        db.update("update campaigns set created_at='2000-01-01',published_at='2025-01-02' where id=?", newest);
        List<UUID> ties = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            UUID id = historicalCampaign(TODAY);
            db.update("update campaigns set published_at='2025-01-01' where id=?", id);
            ties.add(id);
        }
        ties.sort(Comparator.comparing(UUID::toString).reversed());
        var first = discover("");
        assertEquals(20, first.get("size").intValue());
        assertEquals(0, first.get("page").intValue());
        assertEquals(2, first.get("totalPages").intValue());
        assertEquals(newest.toString(), first.get("items").get(0).get("id").stringValue());
        page(discover("?page=1"), 22, ties.get(19), ties.get(20));
        page(discover("?page=000&size=1"), 22, newest);
        var beyond = discover("?page=200&size=50");
        page(beyond, 22);
        assertEquals(200, beyond.get("page").intValue());
        assertEquals(1, beyond.get("totalPages").intValue());
        var empty = discover("?search=unmatched");
        page(empty, 0);
        assertEquals(0, empty.get("totalPages").intValue());
    }

    private List<String> snapshot(UUID id) {
        return db.queryForList("""
                select row_to_json(c)::text from campaigns c where c.id=?
                union all select row_to_json(a)::text from verification_applications a where business_profile_id=?
                union all select row_to_json(e)::text from audit_events e where entity_id=? or actor_user_id=?
                order by 1
                """, String.class, id, profile, id, creator.getId());
    }

    @Test
    void allowlistsAndFullRowNonmutation() throws Exception {
        historical("APPROVED");
        db.update("update business_profiles set location='PRIVATE-LOCATION' where id=?", profile);
        UUID id = publishedDraft();
        var before = snapshot(id);
        Set<String> fields = new HashSet<>(Set.of("id", "title", "businessName", "category", "budgetMinor",
                "currency", "maxCreators", "startDate", "endDate", "publishedAt"));
        for (String suffix : List.of("", "/" + id)) {
            var response = mvc.perform(get(DISCOVERY + suffix).header("Authorization", creatorBearer))
                    .andExpect(status().isOk()).andReturn().getResponse();
            var json = JSON.readTree(response.getContentAsByteArray());
            assertEquals(Set.of("success", "message", "data", "timestamp"), json.propertyNames());
            var data = json.get("data");
            if (suffix.isEmpty()) {
                assertEquals(Set.of("items", "page", "size", "totalElements", "totalPages"), data.propertyNames());
                data = data.get("items").get(0);
            } else {
                fields.add("description");
            }
            assertEquals(fields, data.propertyNames());
            assertEquals(Set.of("id", "name", "slug", "active"), data.get("category").propertyNames());
            assertEquals(1, data.get("budgetMinor").longValue());
            assertEquals("INR", data.get("currency").stringValue());
            assertEquals(100, data.get("maxCreators").intValue());
            assertEquals("C1", data.get("businessName").stringValue());
            for (String denied : List.of("PRIVATE-LOCATION", owner.getEmail(), owner.getId().toString(),
                    profile.toString(), creator.getId().toString(), "CAMPAIGN_PUBLISHED", "Fixture")) {
                assertFalse(json.toString().contains(denied));
            }
        }
        visible(id);
        assertEquals(before, snapshot(id));
        assertEquals(1, events(id));
    }
}
