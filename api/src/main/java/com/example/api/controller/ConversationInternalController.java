package com.example.api.controller;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import com.example.api.dto.ConversationRequests;
import com.example.api.service.ConversationService;
import com.example.api.utils.*;

@RestController
@RequestMapping("/internal/ai/conversations")
public class ConversationInternalController {
    private final ConversationService service;
    private final String token;
    public ConversationInternalController(ConversationService service,@Value("${ai.memory.service-token:}") String token) {
        this.service=service; this.token=token;
    }
    private void authorize(String supplied) {
        if (token.isBlank()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"会话服务尚未配置");
        if (supplied==null || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),supplied.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"无权写入会话记录");
    }
    @PostMapping("/start")
    public ResultTemplate start(@AuthenticationPrincipal Jwt jwt,@RequestHeader(value="X-Memory-Token",required=false) String key,
        @Valid @RequestBody ConversationRequests.Start fields) { authorize(key); return service.start(CurrentUser.id(jwt),fields); }
    @PostMapping("/{id}/turns/{requestId}/progress")
    public ResultTemplate progress(@AuthenticationPrincipal Jwt jwt,@RequestHeader(value="X-Memory-Token",required=false) String key,
        @PathVariable String id,@PathVariable String requestId,@Valid @RequestBody ConversationRequests.Update fields) {
        authorize(key); service.update(CurrentUser.id(jwt),id,requestId,fields,false); return new ResultTemplate();
    }
    @PostMapping("/{id}/turns/{requestId}/finish")
    public ResultTemplate finish(@AuthenticationPrincipal Jwt jwt,@RequestHeader(value="X-Memory-Token",required=false) String key,
        @PathVariable String id,@PathVariable String requestId,@Valid @RequestBody ConversationRequests.Update fields) {
        authorize(key); service.update(CurrentUser.id(jwt),id,requestId,fields,true); return new ResultTemplate();
    }
    @PostMapping("/{id}/turns/{requestId}/summary")
    public ResultTemplate summary(@AuthenticationPrincipal Jwt jwt,@RequestHeader(value="X-Memory-Token",required=false) String key,
        @PathVariable String id,@PathVariable String requestId,@Valid @RequestBody ConversationRequests.Summary fields) {
        authorize(key); service.summary(CurrentUser.id(jwt),id,requestId,fields); return new ResultTemplate();
    }
    @PostMapping("/{id}/turns/{requestId}/refund/prepare")
    public ResultTemplate prepareRefund(@AuthenticationPrincipal Jwt jwt,@RequestHeader(value="X-Memory-Token",required=false) String key,
        @PathVariable String id,@PathVariable String requestId,@Valid @RequestBody ConversationRequests.RefundPrepare fields) {
        authorize(key); return service.prepareRefund(CurrentUser.id(jwt),id,requestId,fields);
    }
    @PostMapping("/{id}/turns/{requestId}/refund/respond")
    public ResultTemplate respondRefund(@AuthenticationPrincipal Jwt jwt,@RequestHeader(value="X-Memory-Token",required=false) String key,
        @PathVariable String id,@PathVariable String requestId,@Valid @RequestBody ConversationRequests.RefundRespond fields) {
        authorize(key); return service.respondRefund(CurrentUser.id(jwt),id,requestId,fields);
    }
}
