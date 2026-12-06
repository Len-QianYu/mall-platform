package com.example.api.dto;

import java.util.List;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class AnnouncementRequests {
    private AnnouncementRequests() { }

    public record Publish(@NotBlank @Size(max = 100) String title,
        @NotBlank @Size(max = 2000) String content,
        @Pattern(regexp = "GROUP|INDIVIDUAL") String audience,
        @Min(1) Integer recipientId,
        @Size(max = 100) List<@NotNull @Min(1) Integer> recipientIds) {
        public Publish(String title, String content, String audience, Integer recipientId) {
            this(title, content, audience, recipientId, null);
        }
    }

    public record Recipient(Integer id, String username, String name, String role) { }
    public record SentRecipient(Integer id, String username, String name) { }
}
