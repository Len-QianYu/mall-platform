package com.example.api.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.AssertTrue;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ObservabilityConfig(boolean tracingEnabled, boolean prechangeEvaluationEnabled) {
    public record Update(Boolean tracingEnabled, Boolean prechangeEvaluationEnabled) {
        @AssertTrue(message = "请选择要修改的可观测性开关")
        @JsonIgnore
        public boolean isValid() { return tracingEnabled != null || prechangeEvaluationEnabled != null; }
    }
}
