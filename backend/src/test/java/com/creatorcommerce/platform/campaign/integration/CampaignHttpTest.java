package com.creatorcommerce.platform.campaign.integration;

import com.creatorcommerce.platform.campaign.support.CampaignPostgresFixture;
import com.creatorcommerce.platform.identity.entity.UserRole;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "business-verification.documents.enabled=false", "spring.jpa.hibernate.ddl-auto=validate"})
@Import(CampaignHttpTest.TransportProbe.class)
class CampaignHttpTest extends CampaignPostgresFixture {
    @LocalServerPort int port;
    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build();

    @TestConfiguration(proxyBeanMethods = false)
    static class TransportProbe {
        @Bean
        FilterRegistrationBean<Filter> observeChunked() {
            // Observe framing even when security terminates an unauthenticated request.
            var probe = new FilterRegistrationBean<Filter>();
            probe.setOrder(Ordered.HIGHEST_PRECEDENCE);
            probe.setFilter((request, response, chain) -> {
                if (request.getContentLengthLong() == -1 &&
                        "chunked".equalsIgnoreCase(((HttpServletRequest) request).getHeader("Transfer-Encoding"))) {
                    ((HttpServletResponse) response).setHeader("X-Test-Chunked", "true");
                }
                chain.doFilter(request, response);
            });
            return probe;
        }
    }

    @AfterEach
    void close() {
        client.shutdownNow();
    }

    private JsonNode send(UUID id, String body, boolean chunked, String type, String token, int code) throws Exception {
        return send(id == null ? "" : "/" + id, id == null ? "POST" : "PUT", body, chunked, type, token, code);
    }

    private JsonNode send(String path, String method, String body, boolean chunked, String type, String token,
                          int code) throws Exception {
        byte[] bytes = body.getBytes(UTF_8);
        var publisher = chunked ? HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(bytes))
                : HttpRequest.BodyPublishers.ofByteArray(bytes);
        var url = URI.create("http://127.0.0.1:" + port + ROOT + path);
        var request = HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(15))
                .header("Content-Type", type).method(method, publisher);
        if (token != null) request.header("Authorization", token);
        var response = client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(code, response.statusCode());
        if (chunked) assertEquals("true", response.headers().firstValue("X-Test-Chunked").orElseThrow());
        var envelope = JSON.readTree(response.body());
        assertEquals(code < 400, envelope.get("success").booleanValue());
        if (code >= 400) assertTrue(envelope.get("data").isNull());
        if (code == 413) assertEquals("Campaign request exceeds 65536 bytes", envelope.get("message").stringValue());
        return envelope.get("data");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void publicationTransport(boolean chunked) throws Exception {
        historical("APPROVED");
        String json = "{\"version\":0}";
        String type = "application/json";
        UUID id = readyDraft();
        String path = "/" + id + "/publish";
        var before = read("/" + id);
        for (int length : new int[]{65537, 512 * 1024}) {
            send(path, "POST", padded(json, length), chunked, type, bearer, 413);
        }
        if (!chunked) {
            for (String bad : new String[]{"", "{"}) send(path, "POST", bad, false, type, bearer, 400);
            send(path, "POST", json, false, "text/plain", bearer, 415);
            send(path, "POST", padded(json, 65537), false, type, null, 401);
            send(path, "POST", padded(json, 65537), false, type, auth(user(UserRole.CREATOR)), 403);
        }
        assertEquals(before, read("/" + id));
        assertEquals(0, events(id));
        assertEquals("PUBLISHED", send(path, "POST", padded(json, 65536), chunked, type, bearer, 200)
                .get("status").stringValue());
        assertEquals(1, events(id));
        UUID ordinary = readyDraft();
        send("/" + ordinary + "/publish", "POST", json, chunked, type, bearer, 200);
        assertEquals(1, events(ordinary));
    }

    private JsonNode discoveryGet(String suffix, String token, int status) throws Exception {
        var uri = URI.create("http://127.0.0.1:" + port + DISCOVERY + suffix);
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).GET();
        if (token != null) request.header("Authorization", token);
        var response = client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(status, response.statusCode(), suffix);
        String cache = response.headers().firstValue("Cache-Control").orElseThrow();
        if (status == 200) assertEquals("private, no-store, max-age=0", cache);
        else assertTrue(cache.contains("no-store"));
        var envelope = JSON.readTree(response.body());
        assertEquals(status == 200, envelope.get("success").booleanValue());
        return envelope.get("data");
    }

    @Test
    void discoveryDecodingAndSecurityHeaders() throws Exception {
        prepareCreator();
        historical("APPROVED");
        var draft = data(create(publicationForm().replace("Launch", "Deal%_\\\\界")), 201);
        UUID id = UUID.fromString(draft.get("id").stringValue());
        publish(id, 0).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        var page = discoveryGet("?search=%25%5F%5C%E7%95%8C", creatorBearer, 200);
        assertEquals(1, page.get("totalElements").intValue());
        assertEquals(id.toString(), page.get("items").get(0).get("id").stringValue());
        assertEquals("Deal%_\\界", discoveryGet("/" + id, creatorBearer, 200).get("title").stringValue());
        for (String suffix : new String[]{"?search=a&search=a", "?sort=id", "?size=%2B1", "?categoryId=",
                "?page=1e2", "?search=a%00b", "/" + id + "?page=0", "/not-a-uuid"}) {
            discoveryGet(suffix, creatorBearer, 400);
        }
        discoveryGet("", null, 401);
        discoveryGet("?size=bad", bearer, 403);
        discoveryGet("/" + id, bearer, 403);
        discoveryGet("/" + UUID.randomUUID(), creatorBearer, 404);
    }

    private static String padded(String body, int length) {
        return body + " ".repeat(length - body.getBytes(UTF_8).length);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void acceptsLegalFormsAndExactLimit(boolean creating) throws Exception {
        UUID id = creating ? null : draft();
        long version = 0;
        for (String value : new String[]{"ordinary", "x", "界", "\\u754c"}) {
            String body = creating ? form() : edit("Launch", version);
            String title = value.equals("ordinary") ? value : value.repeat(200);
            String description = value.equals("ordinary") ? "Video" : value.repeat(5000);
            body = body.replace("Launch", title).replace("Video", description);
            var row = send(id, body, false, "application/json", bearer, creating ? 201 : 200);
            assertEquals(title.replace("\\u754c", "界"), row.get("title").stringValue());
            assertEquals(description.replace("\\u754c", "界"), row.get("description").stringValue());
            version = row.get("version").longValue();
        }
        for (boolean chunked : new boolean[]{false, true}) {
            String body = creating ? form() : edit("Exact", version);
            var row = send(id, padded(body, 65536), chunked, "application/json", bearer, creating ? 201 : 200);
            version = row.get("version").longValue();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void rejectsOversizeAndInvalidBodiesWithoutMutation(boolean creating) throws Exception {
        UUID id = creating ? null : draft();
        var before = read("");
        var detail = creating ? null : read("/" + id);
        String body = creating ? form() : edit("Changed", 0);
        for (boolean chunked : new boolean[]{false, true}) {
            for (int length : new int[]{65537, 512 * 1024}) {
                send(id, padded(body, length), chunked, "application/json", bearer, 413);
            }
        }
        for (String bad : new String[]{"", "{"}) send(id, bad, false, "application/json", bearer, 400);
        send(id, body, false, "text/plain", bearer, 415);
        String large = padded(body, 65537);
        send(id, large, false, "application/json", null, 401);
        send(id, large, false, "application/json", auth(user(UserRole.CREATOR)), 403);
        assertEquals(before, read(""));
        if (!creating) assertEquals(detail, read("/" + id));
    }

    private JsonNode applicationHttp(String path, String token, String body, boolean chunked, String type,
                                     int expected) throws Exception {
        return applicationBytes(path, token, body == null ? null : body.getBytes(UTF_8), chunked, type, expected);
    }

    private JsonNode applicationBytes(String path, String token, byte[] bytes, boolean chunked, String type,
                                      int expected) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(15));
        if (token != null) builder.header("Authorization", token);
        if (bytes != null) {
            builder.header("Content-Type", type).POST(chunked
                    ? HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(bytes))
                    : HttpRequest.BodyPublishers.ofByteArray(bytes));
        }
        var response = client.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(expected, response.statusCode());
        if (chunked) assertEquals("true", response.headers().firstValue("X-Test-Chunked").orElseThrow());
        var json = JSON.readTree(response.body());
        assertEquals(expected < 400, json.get("success").booleanValue());
        if (expected < 400) {
            assertEquals("private, no-store, max-age=0", response.headers().firstValue("Cache-Control").orElseThrow());
            if (expected == 201) assertEquals("/api/creator/applications/" + json.get("data").get("id").stringValue(),
                    response.headers().firstValue("Location").orElseThrow());
        } else {
            assertTrue(json.get("data").isNull());
        }
        return json;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void applicationBodyAndHistory(boolean chunked) throws Exception {
        prepareCreator();
        historical("APPROVED");
        UUID campaign = publishedDraft();
        String path = DISCOVERY + "/" + campaign + "/applications";
        String type = "application/json";
        String overflow = padded("{}", 65537);
        applicationHttp(path, bearer, overflow, chunked, type, 403);
        applicationHttp(path, creatorBearer, overflow, chunked, type, 413);
        for (String bad : new String[]{"", "{", "{\"message\":null,\"message\":null}"}) {
            applicationHttp(path, creatorBearer, bad, chunked, type, 400);
        }
        applicationHttp(path, creatorBearer, "{}", chunked, "text/plain", 415);
        var result = applicationHttp(path, creatorBearer, padded("{\"message\":\"hello\"}", 65536),
                chunked, type, 201).get("data");
        assertEquals(5, result.size());
        String id = result.get("id").stringValue();
        String mine = "/api/creator/applications";
        String business = ROOT + "/" + campaign + "/applications";
        for (String root : new String[]{mine, business}) {
            String token = root.equals(mine) ? creatorBearer : bearer;
            var list = applicationHttp(root + "?size=%31", token, null, false, type, 200).get("data");
            assertEquals(1, list.get("size").intValue());
            assertEquals(id, list.get("items").get(0).get("id").stringValue());
            for (String query : new String[]{"?size=%2B1", "?%70age=0&page=0", "?size=%D9%A1"}) {
                applicationHttp(root + query, token, null, false, type, 400);
            }
            assertEquals("hello", applicationHttp(root + "/" + id, token, null, false, type, 200)
                    .get("data").get("message").stringValue());
        }
        prepareCreator();
        var foreign = applicationHttp(mine + "/" + id, creatorBearer, null, false, type, 404);
        var missing = applicationHttp(mine + "/" + UUID.randomUUID(), creatorBearer, null, false, type, 404);
        assertEquals(missing.get("message"), foreign.get("message"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void strictApplicationEncoding(boolean chunked) throws Exception {
        prepareCreator();
        historical("APPROVED");
        UUID campaign = publishedDraft();
        String path = DISCOVERY + "/" + campaign + "/applications";
        String type = "application/json";
        var before = submissionState(campaign);
        assertNoSubmission(campaign, before);

        // {"message":"A"} with A overlong-encoded, then a truncated three-byte character.
        var hex = HexFormat.of();
        byte[] overlong = hex.parseHex("7b226d657373616765223a22c181227d");
        byte[] truncated = hex.parseHex("7b226d657373616765223a22e282227d");
        for (byte[] body : new byte[][]{overlong, truncated, hex.parseHex("7b007d00")}) {
            var error = applicationBytes(path, creatorBearer, body, chunked, type, 400);
            assertEquals("Invalid campaign application request", error.get("message").stringValue());
            assertNoSubmission(campaign, before);
        }

        byte[] overflow = Arrays.copyOf(overlong, 65537);
        Arrays.fill(overflow, overlong.length, overflow.length, (byte) ' ');
        applicationBytes(path, null, overlong, chunked, type, 401);
        applicationBytes(path, bearer, overlong, chunked, type, 403);
        applicationBytes(path, creatorBearer, overlong, chunked, "text/plain", 415);
        applicationBytes(path, creatorBearer, overflow, chunked, type, 413);
        assertNoSubmission(campaign, before);

        var valid = applicationBytes(path, creatorBearer, hex.parseHex("7b226d657373616765223a2241227d"),
                chunked, type, 201);
        assertEquals("A", valid.get("data").get("message").stringValue());

        prepareCreator();
        byte[] exact = padded("{\"message\":\"é界🚀\"}", 65536).getBytes(UTF_8);
        assertEquals(65536, exact.length);
        var result = applicationBytes(path, creatorBearer, exact, chunked, type, 201);
        assertEquals("é界🚀", result.get("data").get("message").stringValue());
    }

    private java.util.List<String> submissionState(UUID campaign) {
        return db.queryForList("""
                select row_to_json(c)::text from campaigns c where id=?
                union all select row_to_json(b)::text from collaborations b
                union all select row_to_json(v)::text from offer_versions v
                union all select row_to_json(a)::text from offer_acceptances a order by 1
                """, String.class, campaign);
    }

    private void assertNoSubmission(UUID campaign, java.util.List<String> before) {
        assertEquals(0, db.queryForObject("select count(*) from applications where campaign_id=?", Integer.class, campaign));
        assertEquals(0, db.queryForObject("""
                select count(*) from audit_events where action='CAMPAIGN_APPLICATION_SUBMITTED'
                and (actor_user_id=? or metadata->>'campaignId'=?)
                """, Integer.class, creator.getId(), campaign.toString()));
        assertEquals(before, submissionState(campaign));
    }
}
