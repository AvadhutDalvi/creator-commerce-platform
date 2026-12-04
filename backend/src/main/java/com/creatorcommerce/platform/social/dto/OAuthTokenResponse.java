package com.creatorcommerce.platform.social.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record OAuthTokenResponse(
        @JsonProperty("access_token") String accessToken,
        @JsonProperty("refresh_token") String refreshToken,
        @JsonProperty("expires_in") Long expiresIn,
        @JsonProperty("scope") String scope,
        @JsonProperty("token_type") String tokenType,
        @JsonProperty("user_id") Long userId
) {
    @Override
    public String toString() {
        return "OAuthTokenResponse[accessToken=<redacted>, refreshToken=<redacted>, "
                + "expiresIn=" + expiresIn + ", scope=" + scope
                + ", tokenType=" + tokenType + ", userId=" + userId + "]";
    }
}
