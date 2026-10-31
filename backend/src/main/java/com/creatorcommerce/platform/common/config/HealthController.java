
package com.creatorcommerce.platform.common.config;

import com.creatorcommerce.platform.common.response.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class HealthController {

    @GetMapping("/health")
    public ApiResponse<Map<String, String>> health() {

        Map<String, String> data = Map.of(
                "application", "Creator Commerce API",
                "status", "UP"
        );

        return ApiResponse.success(
                "Application is running",
                data
        );
    }
}
