package com.example.api.controller;

import java.io.IOException;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseEntity;
import com.example.api.service.KnowledgeService;
import com.example.api.utils.ResultTemplate;

// Only active published fragments are public. Coordinates and file paths are never accepted from clients.
@RestController
@RequestMapping("/ai/knowledge/documents/{id}/versions/{version}/chunks/{index}")
public class KnowledgeRegionController {
    private final KnowledgeService service;
    public KnowledgeRegionController(KnowledgeService service) { this.service = service; }

    @GetMapping("/regions")
    public ResultTemplate regions(@PathVariable long id, @PathVariable int version, @PathVariable int index) {
        return service.regionInfo(id, version, index, true);
    }

    @GetMapping("/region")
    public ResponseEntity<byte[]> region(@PathVariable long id, @PathVariable int version, @PathVariable int index,
        @RequestParam(defaultValue="0") int region) throws IOException {
        return ResponseEntity.ok().header("Cache-Control", "private, no-store")
            .header("X-Content-Type-Options", "nosniff").header("Content-Type", "image/png")
            .body(service.originalRegion(id, version, index, region, true));
    }
}
