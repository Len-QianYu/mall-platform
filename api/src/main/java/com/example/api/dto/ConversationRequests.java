package com.example.api.dto;

import java.util.List;
import java.util.Map;
import jakarta.validation.constraints.*;
import jakarta.validation.Valid;
import com.example.api.enums.RefundReason;

public final class ConversationRequests {
    private ConversationRequests() {}
    public record Create(@NotBlank @Pattern(regexp="[A-Za-z0-9_-]{16,64}") String creationId) {}
    public record Start(
        @Pattern(regexp="[0-9a-fA-F-]{36}") String conversationId,
        @NotBlank @Pattern(regexp="[A-Za-z0-9_-]{16,64}") String requestId,
        @NotBlank @Size(max=4000) String message,
        @Valid RefundAction actionResponse
    ) {
        public Start(String conversationId, String requestId, String message) {
            this(conversationId, requestId, message, null);
        }
    }
    public record RefundAction(
        @NotBlank @Pattern(regexp="[0-9a-fA-F-]{36}") String confirmationId,
        @NotBlank @Pattern(regexp="confirm|cancel") String decision) {}
    public record RefundPrepare(
        @NotBlank @Pattern(regexp="[0-9a-fA-F-]{36}") String leaseToken,
        @NotNull @Min(1) Long orderId, @NotNull RefundReason reason) {}
    public record RefundRespond(
        @NotBlank @Pattern(regexp="[0-9a-fA-F-]{36}") String leaseToken,
        @NotBlank @Pattern(regexp="[0-9a-fA-F-]{36}") String confirmationId,
        @NotBlank @Pattern(regexp="confirm|cancel") String decision) {}
    public record Update(@NotBlank @Pattern(regexp="[0-9a-fA-F-]{36}") String leaseToken,
        @NotNull @Size(max=16000) String content,
        @NotNull @Size(max=3) List<Map<String,Object>> sources,
        @Pattern(regexp="COMPLETED|FAILED|STOPPED") String status) {}
    public record Summary(@NotBlank @Pattern(regexp="[0-9a-fA-F-]{36}") String leaseToken,
        @NotNull @Min(0) Integer expectedThroughTurn, @NotNull @Min(1) Integer throughTurn,
        @NotBlank @Size(max=2000) String summary) {}
}
