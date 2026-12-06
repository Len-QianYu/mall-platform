package com.example.api.controller.admin;

import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import com.example.api.dto.ToolControlConfig;
import com.example.api.service.ToolControlService;
import com.example.api.utils.ResultTemplate;

@RestController
@RequestMapping("/admin/ai/tools")
public class AdminToolControlController {
    private final ToolControlService service;
    public AdminToolControlController(ToolControlService service) { this.service = service; }

    @GetMapping("/config")
    public ResultTemplate config() { return new ResultTemplate().putPayload("toolConfig", service.config()); }

    @PostMapping("/config")
    public ResultTemplate update(@Valid @RequestBody ToolControlConfig.Update changes) {
        return new ResultTemplate().putPayload("toolConfig", service.update(changes));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ResultTemplate> unavailable(ResponseStatusException error) {
        var body = new ResultTemplate(); body.setStatus(false);
        return ResponseEntity.status(error.getStatusCode()).body(body.putPayload("message", error.getReason()));
    }
}
