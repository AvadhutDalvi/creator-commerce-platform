package com.creatorcommerce.platform.campaign.support;

import com.creatorcommerce.platform.identity.entity.User;
import com.creatorcommerce.platform.identity.entity.UserRole;
import com.creatorcommerce.platform.identity.repository.UserRepository;
import com.creatorcommerce.platform.identity.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import com.creatorcommerce.platform.businessverification.validation.PdfFixture;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"business-verification.documents.enabled=false", "spring.jpa.hibernate.ddl-auto=validate"})
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext
public abstract class CampaignPostgresFixture {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withPassword(UUID.randomUUID().toString());

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("jwt.secret", () -> Base64.getEncoder().encodeToString(new byte[32]));
        registry.add("jwt.expiration-ms", () -> 600000L);
        registry.add("social.token-encryption-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
    }

    protected static final String ROOT = "/api/business/campaigns";
    protected static final JsonMapper JSON = JsonMapper.builder().build();
    @Autowired protected MockMvc mvc;
    @Autowired protected JdbcTemplate db;
    @Autowired protected TransactionTemplate tx;
    @Autowired protected UserRepository users;
    @Autowired protected JwtService jwt;
    protected User owner;
    protected UUID profile, category;
    protected String bearer;

    @BeforeEach
    protected void prepare() throws Exception {
        try (var connection = db.getDataSource().getConnection()) {
            assertEquals(POSTGRES.getJdbcUrl(), connection.getMetaData().getURL());
            assertEquals(17, connection.getMetaData().getDatabaseMajorVersion());
        }
        owner = user(UserRole.BUSINESS_OWNER);
        profile = profile(owner);
        bearer = auth(owner);
        category = newCategory();
    }

    protected UUID newCategory() {
        String slug = "test-" + UUID.randomUUID();
        return db.queryForObject("insert into categories(name,slug) values (?,?) returning id", UUID.class, slug, slug);
    }

    protected User user(UserRole role) {
        return users.saveAndFlush(new User("Fixture", UUID.randomUUID() + "@example.test", "unused", role));
    }

    protected UUID profile(User user) {
        return db.queryForObject("insert into business_profiles(user_id,business_name) values (?,'C1') returning id",
                UUID.class, user.getId());
    }

    protected String auth(User user) {
        return "Bearer " + jwt.generateToken(user);
    }

    protected String form() {
        return """
                {"title":" Launch ","description":" Video ","categoryId":"%s","budgetMinor":1,
                 "currency":"INR","maxCreators":100,"startDate":"2001-01-01","endDate":"2001-01-01"}
                """.formatted(category).strip();
    }

    protected String edit(String title, long version) {
        return form().replace("Launch", title).replace("}", ",\"version\":" + version + "}");
    }

    protected ResultActions create(String json) throws Exception {
        return mvc.perform(post(ROOT).header("Authorization", bearer).contentType("application/json").content(json));
    }

    protected ResultActions update(UUID id, String json) throws Exception {
        return mvc.perform(put(ROOT + "/" + id).header("Authorization", bearer)
                .contentType("application/json").content(json));
    }

    protected JsonNode data(ResultActions result, int code) throws Exception {
        return JSON.readTree(result.andExpect(status().is(code)).andReturn().getResponse().getContentAsByteArray())
                .path("data");
    }

    protected JsonNode read(String path) throws Exception {
        return data(mvc.perform(get(ROOT + path).header("Authorization", bearer)), 200);
    }

    protected String publicationForm() {
        return form().replace("2001-01-01", LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(1).toString());
    }

    protected UUID readyDraft() throws Exception {
        return UUID.fromString(data(create(publicationForm()), 201).get("id").stringValue());
    }

    protected ResultActions publish(UUID id, long version) throws Exception {
        return mvc.perform(post(ROOT + "/" + id + "/publish").header("Authorization", bearer)
                .contentType("application/json").content("{\"version\":" + version + "}"));
    }

    protected int events(UUID id) {
        return db.queryForObject("""
                select count(*) from audit_events where action='CAMPAIGN_PUBLISHED' and entity_id=?
                """, Integer.class, id);
    }

    protected void historical(String state) {
        db.update("""
                insert into verification_applications(user_id,business_profile_id,account_type,status,submitted_at,reviewed_at)
                values (?,?,'BUSINESS',?,case when ?='DRAFT' then null else now() end,
                        case when ? in ('APPROVED','REJECTED','NEEDS_CHANGES') then now() end)
                """, owner.getId(), profile, state, state, state);
    }

    // Use real B7.1 submission and B7.3 decision endpoints with synthetic local evidence metadata.
    protected String pendingDecisionPath() throws Exception {
        UUID app = db.queryForObject("""
                insert into verification_applications(user_id,business_profile_id,account_type,status,checklist_version_id)
                select ?,?,'BUSINESS','DRAFT',id from verification_checklist_versions where status='ACTIVE' returning id
                """, UUID.class, owner.getId(), profile);
        byte[] pdf = PdfFixture.synthetic(null);
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(pdf));
        for (String type : new String[]{"BUSINESS_CERTIFICATE", "GST_CERTIFICATE"}) {
            db.update("""
                    insert into verification_documents(verification_application_id,document_type,file_name,object_key,
                        content_type,size_bytes,document_status,storage_provider,provider_asset_id,resource_type,
                        delivery_type,content_sha256)
                    values (?,?,'fixture.pdf',?,'application/pdf',?,'ACTIVE','CLOUDINARY',?,'image','authenticated',?)
                    """, app, type, "private_" + UUID.randomUUID(), pdf.length, "asset_" + UUID.randomUUID(), digest);
        }
        mvc.perform(post("/api/business/verification/applications/" + app + "/submit").header("Authorization", bearer))
                .andExpect(status().isOk());
        UUID submission = db.queryForObject("select id from verification_submissions where verification_application_id=?",
                UUID.class, app);
        return "/api/admin/business-verification/applications/" + app + "/submissions/" + submission + "/decisions";
    }

    protected void approve(String path, String admin) throws Exception {
        mvc.perform(post(path).header("Authorization", admin).contentType("application/json")
                .content("{\"decision\":\"APPROVED\"}")).andExpect(status().isCreated());
    }

    protected static final String DISCOVERY = "/api/creator/campaigns";
    protected User creator;
    protected String creatorBearer;

    protected void prepareCreator() {
        creator = user(UserRole.CREATOR);
        db.update("insert into creator_profiles(user_id,username) values (?,?)",
                creator.getId(), "creator" + UUID.randomUUID().toString().replace("-", ""));
        creatorBearer = auth(creator);
    }

    protected JsonNode discover(String suffix) throws Exception {
        return data(mvc.perform(get(DISCOVERY + suffix).header("Authorization", creatorBearer)), 200);
    }

    protected UUID publishedDraft() throws Exception {
        UUID id = readyDraft();
        publish(id, 0).andExpect(status().isOk());
        return id;
    }

    protected UUID historicalCampaign(LocalDate end) {
        return db.queryForObject("""
                insert into campaigns(business_profile_id, category_id, category, title, description,
                    budget_minor, currency, max_creators, start_date, end_date, status, published_at)
                values (?, ?, 'private-legacy', 'Launch', 'Video', 5000000, 'INR', 5, ?, ?, 'PUBLISHED', now())
                returning id
                """, UUID.class, profile, category, end.minusDays(7), end);
    }

    protected UUID draft() throws Exception {
        return UUID.fromString(data(create(form()), 201).path("id").stringValue());
    }
}
