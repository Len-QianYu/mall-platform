package com.example.api.controller;

import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import com.example.api.dto.SupportRequests;
import com.example.api.service.SupportTicketService;
import com.example.api.utils.*;

@RestController
@RequestMapping("/support/tickets")
public class SupportTicketController {
    private final SupportTicketService service;
    public SupportTicketController(SupportTicketService service) { this.service=service; }
    @GetMapping public ResultTemplate list(@AuthenticationPrincipal Jwt jwt,@RequestParam(defaultValue="") String status,
        @RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int pageSize) {
        return service.list(CurrentUser.id(jwt),false,status,false,page,pageSize);
    }
    @PostMapping public ResultTemplate create(@AuthenticationPrincipal Jwt jwt,@Valid @RequestBody SupportRequests.Create fields) {
        return new ResultTemplate().putPayload("ticket",service.create(CurrentUser.id(jwt),fields));
    }
    @GetMapping("/{id}") public ResultTemplate detail(@AuthenticationPrincipal Jwt jwt,@PathVariable String id,@RequestParam(required=false) Long before) {
        return service.detail(CurrentUser.id(jwt),false,id,before);
    }
    @PostMapping("/{id}/reply") public ResultTemplate reply(@AuthenticationPrincipal Jwt jwt,@PathVariable String id,@Valid @RequestBody SupportRequests.Reply fields) {
        return new ResultTemplate().putPayload("message",service.reply(CurrentUser.id(jwt),false,id,fields));
    }
    @PostMapping("/{id}/resolve") public ResultTemplate resolve(@AuthenticationPrincipal Jwt jwt,@PathVariable String id) {
        return new ResultTemplate().putPayload("ticket",service.resolve(CurrentUser.id(jwt),false,id));
    }
}
