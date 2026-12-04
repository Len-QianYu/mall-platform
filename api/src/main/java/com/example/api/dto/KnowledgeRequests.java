package com.example.api.dto;

import java.time.LocalDateTime;
import jakarta.validation.constraints.*;

public final class KnowledgeRequests {
    private KnowledgeRequests() {}
    public record TextDraft(
        @NotBlank @Size(max=200) String title,
        @NotBlank @Size(max=500) String source,
        @NotBlank @Size(max=500000) String text,
        @NotNull @Min(200) @Max(2000) Integer chunkSize,
        @NotNull @Min(0) @Max(500) Integer chunkOverlap
    ) {}
    public record Publish(@NotNull LocalDateTime effectiveAt) {}
}
