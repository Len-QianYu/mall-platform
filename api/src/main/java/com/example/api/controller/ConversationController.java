package com.example.api.controller;

import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import com.example.api.dto.ConversationRequests;
import com.example.api.service.ConversationService;
import com.example.api.utils.*;

@RestController
@RequestMapping("/ai/conversations")
public class ConversationController {
    private final ConversationService service;
    public ConversationController(ConversationService service) { this.service=service; }
    @GetMapping
    public ResultTemplate list(@AuthenticationPrincipal Jwt jwt,@RequestParam(defaultValue="1") int page,
        @RequestParam(defaultValue="20") int pageSize) { return service.list(CurrentUser.id(jwt),page,pageSize); }
    @PostMapping
    public ResultTemplate create(@AuthenticationPrincipal Jwt jwt,@Valid @RequestBody ConversationRequests.Create fields) {
        return new ResultTemplate().putPayload("conversation",service.create(CurrentUser.id(jwt),fields.creationId()));
    }
    @GetMapping("/{id}")
    public ResultTemplate detail(@AuthenticationPrincipal Jwt jwt,@PathVariable String id,@RequestParam(required=false) Integer before) {
        return service.detail(CurrentUser.id(jwt),id,before);
    }
    @PostMapping("/{id}/delete")
    public ResultTemplate delete(@AuthenticationPrincipal Jwt jwt,@PathVariable String id) {
        service.delete(CurrentUser.id(jwt),id); return new ResultTemplate().putPayload("message","会话已删除");
    }
}
