package com.example.api.controller.admin;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import com.example.api.service.ModelStatusService;
import com.example.api.utils.ResultTemplate;

@RestController
@RequestMapping("/admin/ai/models")
public class AdminModelStatusController {
    private final ModelStatusService service;
    public AdminModelStatusController(ModelStatusService service) { this.service = service; }

    @GetMapping("/status")
    public ResultTemplate status() { return new ResultTemplate().putPayload("modelStatus", service.status()); }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ResultTemplate> unavailable(ResponseStatusException error) {
        var body = new ResultTemplate(); body.setStatus(false);
        return ResponseEntity.status(error.getStatusCode()).body(body.putPayload("message", error.getReason()));
    }
}
