package com.example.api.dto;

import java.time.LocalDateTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

@Data
public class SentAnnouncementView {
    private String batchId;
    private String title;
    private String content;
    private String audience;
    private String senderUsername;
    private String senderName;
    private Integer recipientCount;
    private LocalDateTime createdAt;
    @JsonIgnore
    private String recipientsJson;
    private List<AnnouncementRequests.SentRecipient> recipients = List.of();
}
