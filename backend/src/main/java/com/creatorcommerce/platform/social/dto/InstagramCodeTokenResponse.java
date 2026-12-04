package com.creatorcommerce.platform.social.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record InstagramCodeTokenResponse(
        @JsonProperty("data") List<TokenData> data,
        @JsonProperty("access_token") String accessToken,
        @JsonProperty("user_id") String userId,
        @JsonProperty("permissions") String permissions
) {
    @Override
    public String toString() {
        return "InstagramCodeTokenResponse[data=<redacted>, accessToken=<redacted>, userId="
                + userId + ", permissions=" + permissions + "]";
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TokenData(
            @JsonProperty("access_token") String accessToken,
            @JsonProperty("user_id") String userId,
            @JsonProperty("permissions") String permissions
    ) {
        @Override
        public String toString() {
            return "TokenData[accessToken=<redacted>, userId=" + userId
                    + ", permissions=" + permissions + "]";
        }
    }
}
