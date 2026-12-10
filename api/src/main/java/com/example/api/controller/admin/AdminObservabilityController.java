package com.example.api.controller.admin;

import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import com.example.api.dto.ObservabilityConfig;
import com.example.api.service.ObservabilityService;
import com.example.api.utils.ResultTemplate;

@RestController
@RequestMapping("/admin/ai/observability")
public class AdminObservabilityController {
    private final ObservabilityService service;
    public AdminObservabilityController(ObservabilityService service) { this.service = service; }

    @GetMapping("/config")
    public ResultTemplate config() { return new ResultTemplate().putPayload("observabilityConfig", service.config()); }

    @PostMapping("/config")
    public ResultTemplate update(@Valid @RequestBody ObservabilityConfig.Update changes) {
        return new ResultTemplate().putPayload("observabilityConfig", service.update(changes));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ResultTemplate> unavailable(ResponseStatusException error) {
        var body = new ResultTemplate(); body.setStatus(false);
        return ResponseEntity.status(error.getStatusCode()).body(body.putPayload("message", error.getReason()));
    }
}
