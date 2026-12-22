package com.gamagerecruiters.marketplace.modules.finance.ports.adapter;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.catalog.dto.CategoryTreeResponse;
import com.gamagerecruiters.marketplace.modules.catalog.service.CategoryService;
import com.gamagerecruiters.marketplace.modules.finance.ports.CategoryDisplayPort;

/**
 * Real adapter for WP03 Category names using {@link CategoryService}.
 */
@Component
public class Wp03CategoryAdapter implements CategoryDisplayPort {

    private final CategoryService categoryService;

    public Wp03CategoryAdapter(CategoryService categoryService) {
        this.categoryService = Objects.requireNonNull(categoryService, "categoryService must not be null");
    }

    @Override
    public Map<String, String> getCategoryNames() {
        try {
            List<CategoryTreeResponse> trees = categoryService.getAllCategoriesForAdmin();
            if (trees == null || trees.isEmpty()) {
                return Collections.emptyMap();
            }
            Map<String, String> map = new HashMap<>();
            for (CategoryTreeResponse tree : trees) {
                if (tree.id() != null) {
                    map.put(tree.id(), tree.name());
                }
                if (tree.subcategories() != null) {
                    for (var sub : tree.subcategories()) {
                        map.put(sub.id(), sub.name());
                    }
                }
            }
            return map;
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }

    @Override
    public String getCategoryName(String categoryId) {
        if (categoryId == null || categoryId.isBlank()) {
            return "All Categories";
        }
        try {
            var cat = categoryService.getCategoryById(categoryId);
            return cat != null ? cat.name() : categoryId;
        } catch (Exception e) {
            return categoryId;
        }
    }
}
