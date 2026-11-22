
package com.creatorcommerce.platform.creator.dto;

import java.util.List;
import java.util.UUID;

public record CreatorProfileResponse(

        UUID id,
        String username,
        String bio,
        String profileImageUrl,
        String location,
        List<CategoryInfo> categories

) {

    public record CategoryInfo(
            UUID id,
            String name,
            String slug
    ) {}

}
