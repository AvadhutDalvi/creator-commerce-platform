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

    protected UUID draft() throws Exception {
        return UUID.fromString(data(create(form()), 201).path("id").stringValue());
    }
}
