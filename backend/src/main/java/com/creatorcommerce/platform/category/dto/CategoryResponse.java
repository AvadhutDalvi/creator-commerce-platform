
package com.creatorcommerce.platform.category.dto;

import java.util.UUID;

public record CategoryResponse(
        UUID id,
        String name,
        String slug
) {
}
