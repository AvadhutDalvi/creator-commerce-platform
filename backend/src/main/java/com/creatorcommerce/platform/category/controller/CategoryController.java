
package com.creatorcommerce.platform.category.controller;

import com.creatorcommerce.platform.category.dto.CategoryResponse;
import com.creatorcommerce.platform.category.service.CategoryService;
import com.creatorcommerce.platform.common.response.ApiResponse;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/categories")
public class CategoryController {

    private final CategoryService categoryService;

    public CategoryController(CategoryService categoryService) {
        this.categoryService = categoryService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<CategoryResponse>>> getCategories() {

        List<CategoryResponse> categories =
                categoryService.getActiveCategories();

        return ResponseEntity.ok(
                ApiResponse.success(
                        "Categories fetched successfully",
                        categories
                )
        );
    }
}
