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

import jakarta.servlet.Filter;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import java.io.*;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import static java.nio.charset.StandardCharsets.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
        "server.address=127.0.0.1","business-verification.documents.enabled=false","spring.jpa.hibernate.ddl-auto=validate"})
@Import(NegotiationHttpTest.Probe.class)
class NegotiationHttpTest extends NegotiationPostgresFixture {
    @LocalServerPort int port;

    @TestConfiguration(proxyBeanMethods=false)
    static class Probe {
        @Bean FilterRegistrationBean<Filter> observeC5() {
            var bean=new FilterRegistrationBean<Filter>();
            bean.setOrder(Ordered.HIGHEST_PRECEDENCE);
            bean.setFilter((request,response,chain)->{
                var http=(HttpServletRequest)request;
                var out=(HttpServletResponse)response;
                if (request.getContentLengthLong()==-1 && "chunked".equalsIgnoreCase(http.getHeader("Transfer-Encoding")))
                    out.setHeader("X-Chunked","yes");
                chain.doFilter(new HttpServletRequestWrapper(http) {
                    @Override public ServletInputStream getInputStream() throws IOException {
                        out.setHeader("X-Stream","opened");
                        return super.getInputStream();
                    }
                },response);
            });
            return bean;
        }
    }

    private HttpResponse<byte[]> postBytes(HttpClient client,byte[] bytes,boolean chunked,boolean auth,int expected)
            throws Exception {
        var before=snapshot();
        var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+start)).timeout(Duration.ofSeconds(15))
                .header("Content-Type","application/json").POST(chunked?
                        HttpRequest.BodyPublishers.ofInputStream(()->new ByteArrayInputStream(bytes)):
                        HttpRequest.BodyPublishers.ofByteArray(bytes));
        if (auth) request.header("Authorization",bearer);
        var response=client.send(request.build(),HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(expected,response.statusCode());
        assertEquals(chunked,response.headers().firstValue("X-Chunked").isPresent());
        assertEquals(auth && (chunked || bytes.length<=65536),response.headers().firstValue("X-Stream").isPresent());
        if (expected>=400) assertEquals(before,snapshot());
        if (expected==400) assertEquals("Invalid negotiation request",JSON.readTree(response.body()).path("message").stringValue());
        return response;
    }

    @ParameterizedTest @ValueSource(booleans={false,true})
    void strictTransport(boolean chunked) throws Exception {
        try(var client=HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            postBytes(client,FORM.getBytes(UTF_8),chunked,false,401);
            for(var charset:List.of(UTF_16LE,UTF_16BE,UTF_32LE,UTF_32BE))
                postBytes(client,FORM.getBytes(charset),chunked,true,400);
            for(String hex:List.of("c0af","e282","e228a1","eda080","00","ff","f08080af")) {
                var bytes=new ByteArrayOutputStream();
                var parts=FORM.split("Offer");
                bytes.write(parts[0].getBytes(UTF_8));
                bytes.write(HexFormat.of().parseHex(hex));
                bytes.write(parts[1].getBytes(UTF_8));
                postBytes(client,bytes.toByteArray(),chunked,true,400);
            }
            var valid=("\ufeff"+FORM.replace("Offer","🙂 नमस्ते")).getBytes(UTF_8);
            byte[] exact=Arrays.copyOf(valid,65536);
            Arrays.fill(exact,valid.length,exact.length,(byte)' ');
            postBytes(client,Arrays.copyOf(exact,65537),chunked,true,413);
            var response=postBytes(client,exact,chunked,true,201);
            var result=JSON.readTree(response.body()).path("data");
            assertEquals("🙂 नमस्ते",result.path("currentOffer").path("note").stringValue());
            assertEquals(B+"/"+result.path("id").stringValue(),response.headers().firstValue("Location").orElseThrow());
            assertEquals("private, no-store, max-age=0",response.headers().firstValue("Cache-Control").orElseThrow());
            System.out.println("C5 HTTP verified chunked="+chunked+" exact=65536 overflow=65537");
        }
    }
}
