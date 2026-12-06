package com.example.api.dto;

import java.util.List;
import java.util.Map;
import java.util.Set;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.AssertTrue;

/** Only registered tool switches are exposed; service credentials stay in the backend. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ToolControlConfig(boolean enabled, List<Tool> tools) {
    public static final Set<String> TOOL_NAMES = Set.of("search_products", "get_product_detail", "list_product_categories",
        "list_my_orders", "get_my_order_detail", "search_knowledge", "prepare_refund_request");

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Tool(String name, String label, String description, boolean enabled, boolean effectiveEnabled) {}

    public record Update(Boolean enabled, Map<String, Boolean> tools) {
        @AssertTrue(message = "请选择有效的工具开关")
        @JsonIgnore
        public boolean isValid() {
            return (enabled != null || tools != null && !tools.isEmpty())
                && (tools == null || tools.entrySet().stream()
                    .allMatch(item -> TOOL_NAMES.contains(item.getKey()) && item.getValue() != null));
        }
    }
}
