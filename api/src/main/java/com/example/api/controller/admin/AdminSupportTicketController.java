package com.example.api.controller.admin;

import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import com.example.api.dto.SupportRequests;
import com.example.api.service.SupportTicketService;
import com.example.api.utils.*;

@RestController
@RequestMapping("/admin/support/tickets")
public class AdminSupportTicketController {
    private final SupportTicketService service;
    public AdminSupportTicketController(SupportTicketService service) { this.service=service; }
    @GetMapping public ResultTemplate list(@AuthenticationPrincipal Jwt jwt,@RequestParam(defaultValue="") String status,
        @RequestParam(defaultValue="false") boolean mine,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int pageSize) {
        return service.list(CurrentUser.id(jwt),true,status,mine,page,pageSize);
    }
    @GetMapping("/{id}") public ResultTemplate detail(@AuthenticationPrincipal Jwt jwt,@PathVariable String id,@RequestParam(required=false) Long before) {
        return service.detail(CurrentUser.id(jwt),true,id,before);
    }
    @PostMapping("/{id}/claim") public ResultTemplate claim(@AuthenticationPrincipal Jwt jwt,@PathVariable String id) {
        return new ResultTemplate().putPayload("ticket",service.claim(CurrentUser.id(jwt),id));
    }
    @PostMapping("/{id}/reply") public ResultTemplate reply(@AuthenticationPrincipal Jwt jwt,@PathVariable String id,@Valid @RequestBody SupportRequests.Reply fields) {
        return new ResultTemplate().putPayload("message",service.reply(CurrentUser.id(jwt),true,id,fields));
    }
    @PostMapping("/{id}/resolve") public ResultTemplate resolve(@AuthenticationPrincipal Jwt jwt,@PathVariable String id) {
        return new ResultTemplate().putPayload("ticket",service.resolve(CurrentUser.id(jwt),true,id));
    }
    @PostMapping("/{id}/delete") public ResultTemplate delete(@AuthenticationPrincipal Jwt jwt,@PathVariable String id) {
        service.deleteResolved(CurrentUser.id(jwt),id);
        return new ResultTemplate();
    }
}
