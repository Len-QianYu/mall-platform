package com.example.api.dto;

import java.util.List;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Public operational fields only. Provider URLs, credentials and chat content are excluded. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ModelStatus(String preferredProvider, String preferredModel, String activeProvider, String activeModel,
    String lastUsedProvider, String fallbackReason, String retryAt, boolean probing, long fallbackUses, String startedAt,
    List<Provider> providers, List<Switch> recentSwitches) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Provider(String id, String label, String model, boolean configured, String state, String failureCode,
        String lastAttemptAt, String lastSuccessAt, String lastFailureAt, Double lastLatencyMs, long attempts,
        long successes, long failures) {}
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Switch(String from, String to, String reason, String at) {}
}
