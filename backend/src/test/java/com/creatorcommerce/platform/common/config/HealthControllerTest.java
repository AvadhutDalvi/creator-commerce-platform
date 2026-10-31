
package com.creatorcommerce.platform.common.config;

import com.creatorcommerce.platform.common.response.ApiResponse;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HealthControllerTest {

    private final HealthController controller = new HealthController();

    @Test
    void healthShouldReturnSuccessfulResponse() {

        ApiResponse<Map<String, String>> response = controller.health();

        assertTrue(response.success());
        assertEquals("Application is running", response.message());
        assertEquals("UP", response.data().get("status"));
        assertEquals("Creator Commerce API",
                response.data().get("application"));
        assertNotNull(response.timestamp());
    }
}
