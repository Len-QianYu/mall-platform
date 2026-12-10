package com.example.api.dto;

import jakarta.validation.constraints.*;

public final class SupportRequests {
    private SupportRequests() {}
    public record Create(
        @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{16,64}") String requestId,
        @NotBlank @Size(max = 120) String subject,
        @NotBlank @Size(max = 4000) String content,
        @Positive Long orderId,
        @Pattern(regexp = "[0-9a-fA-F-]{36}") String conversationId) {
        @Override public String toString() { return "SupportCreate[content hidden]"; }
    }
    public record Reply(
        @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{16,64}") String requestId,
        @NotBlank @Size(max = 4000) String content) {
        @Override public String toString() { return "SupportReply[content hidden]"; }
    }
}
