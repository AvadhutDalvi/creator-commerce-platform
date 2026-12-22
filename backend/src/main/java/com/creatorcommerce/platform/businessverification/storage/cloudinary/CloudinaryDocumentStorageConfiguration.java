package com.creatorcommerce.platform.businessverification.storage.cloudinary;

import com.cloudinary.Cloudinary;
import com.creatorcommerce.platform.businessverification.storage.DocumentStorageService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;

@Configuration(proxyBeanMethods = false)
public class CloudinaryDocumentStorageConfiguration {
    static final String PREFIX = "business-verification.documents";

    public CloudinaryDocumentStorageConfiguration(@Value("${business-verification.documents.enabled:false}") String flag) {
        if (!"true".equalsIgnoreCase(flag) && !"false".equalsIgnoreCase(flag)) {
            throw new IllegalStateException("Document storage enabled must be true or false");
        }
    }

    @Bean
    @ConditionalOnProperty(prefix = PREFIX, name = "enabled", havingValue = "true")
    HttpClient verificationDownloadClient() {
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Bean
    @ConditionalOnProperty(prefix = PREFIX, name = "enabled", havingValue = "true")
    DocumentStorageService documentStorageService(
            @Qualifier("verificationDownloadClient") HttpClient client,
            @Value("${business-verification.documents.cloudinary.cloud-name:}") String cloud,
            @Value("${business-verification.documents.cloudinary.api-key:}") String key,
            @Value("${business-verification.documents.cloudinary.api-secret:}") String secret,
            @Value("${business-verification.documents.download-ttl-seconds:60}") String ttl,
            @Value("${business-verification.documents.timeout-seconds:20}") String timeout) {
        if (!cloud.matches("[A-Za-z0-9_-]{1,128}") || !key.matches("[0-9]{8,32}")
                || !secret.matches("[A-Za-z0-9_-]{16,128}")) {
            throw new IllegalStateException("Private document storage requires valid Cloudinary credentials");
        }
        int seconds = bounded(timeout, 120);
        int lifetime = bounded(ttl, 300);
        var sdk = new Cloudinary(Map.of("cloud_name", cloud, "api_key", key, "api_secret", secret,
                "secure", true, "timeout", seconds));
        return new CloudinaryDocumentStorageService(sdk, client, cloud, lifetime, seconds);
    }

    private static int bounded(String text, int max) {
        if (text.matches("[1-9][0-9]{0,2}") && Integer.parseInt(text) <= max) {
            return Integer.parseInt(text);
        }
        throw new IllegalStateException("Invalid private document storage time limit");
    }
}
