package com.example.api.controller.admin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import com.example.api.dto.KnowledgeRequests;
import com.example.api.entity.KnowledgeVersionEntity;
import com.example.api.service.*;
import com.example.api.utils.*;

@RestController
@RequestMapping("/admin/ai/knowledge")
public class AdminKnowledgeController {
    private final KnowledgeService service;
    public AdminKnowledgeController(KnowledgeService service) { this.service = service; }

    @GetMapping("/documents")
    public ResultTemplate list(@AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue="false") boolean mine,
        @RequestParam(required=false) String keyword, @RequestParam(required=false) String type,
        @RequestParam(required=false) String status, @RequestParam(required=false) String parseStatus,
        @RequestParam(required=false) String indexStatus, @RequestParam(defaultValue="1") int page,
        @RequestParam(defaultValue="10") int pageSize) {
        return service.list(mine ? CurrentUser.id(jwt) : null, keyword, type, status, parseStatus, indexStatus, page, pageSize);
    }

    @PostMapping("/documents")
    public ResultTemplate create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody KnowledgeRequests.TextDraft fields) {
        return saved(service.saveText(null, CurrentUser.id(jwt), fields));
    }
    @PostMapping("/documents/{id}/versions")
    public ResultTemplate edit(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
        @Valid @RequestBody KnowledgeRequests.TextDraft fields) {
        return saved(service.saveText(id, CurrentUser.id(jwt), fields));
    }
    @PostMapping(value="/import", consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResultTemplate importFile(@AuthenticationPrincipal Jwt jwt, @RequestParam MultipartFile file,
        @RequestParam String title, @RequestParam String source, @RequestParam(required=false) Long documentId,
        @RequestParam(defaultValue="800") int chunkSize, @RequestParam(defaultValue="120") int chunkOverlap) throws IOException {
        // readNBytes 在 multipart 上限之外仍提供内存使用上限。
        byte[] content;
        try (var input = file.getInputStream()) { content = input.readNBytes(10 * 1024 * 1024 + 1); }
        return saved(service.importFile(documentId, CurrentUser.id(jwt), title, source, chunkSize, chunkOverlap,
            file.getOriginalFilename(), content));
    }
    @GetMapping("/documents/{id}/versions/{version}")
    public ResultTemplate detail(@PathVariable long id, @PathVariable int version) { return service.detail(id, version); }
    @GetMapping("/documents/{id}/versions/{version}/chunks")
    public ResultTemplate chunks(@PathVariable long id, @PathVariable int version,
        @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="10") int pageSize) {
        return service.chunkPage(id, version, page, pageSize);
    }
    @PostMapping("/documents/{id}/versions/{version}/parse")
    public ResultTemplate parse(@PathVariable long id, @PathVariable int version) {
        return new ResultTemplate().putPayload("version", service.parse(id, version));
    }
    @PostMapping("/documents/{id}/versions/{version}/publish")
    public ResultTemplate publish(@PathVariable long id, @PathVariable int version,
        @Valid @RequestBody KnowledgeRequests.Publish fields) {
        return new ResultTemplate().putPayload("version", service.publish(id, version, fields.effectiveAt()));
    }
    @PostMapping("/documents/{id}/disable")
    public ResultTemplate disable(@PathVariable long id) {
        service.disable(id); return new ResultTemplate().putPayload("message", "知识已停用，历史版本与原文件已保留");
    }
    @PostMapping("/documents/{id}/delete")
    public ResultTemplate delete(@PathVariable long id) throws IOException {
        if (id < 1) throw new com.example.api.exception.ValidateFailedException("知识文档 ID 不正确");
        service.delete(id);
        return new ResultTemplate().putPayload("message", "知识已删除");
    }
    @GetMapping("/documents/{id}/versions/{version}/file")
    public void original(@PathVariable long id, @PathVariable int version,
        @RequestParam(defaultValue="false") boolean download, HttpServletResponse response) throws IOException {
        KnowledgeVersionEntity v = service.require(id, version);
        try (FileStorageService.StoredFile file = service.original(id, version)) {
            response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, (download ? ContentDisposition.attachment() : ContentDisposition.inline())
                .filename(v.getFileName(), StandardCharsets.UTF_8).build().toString());
            response.setContentType("PDF".equals(v.getFileType()) ? "application/pdf" : "text/plain; charset=utf-8");
            response.setContentLengthLong(file.contentLength()); file.content().transferTo(response.getOutputStream());
        }
    }
    private ResultTemplate saved(KnowledgeService.Saved saved) {
        return new ResultTemplate().putPayload("version", saved.version()).putPayload("reused", saved.reused())
            .putPayload("message", saved.reused() ? "相同内容已存在，已复用已有版本" : "草稿已保存，请核对原文与切片后发布");
    }

    @GetMapping("/documents/{id}/versions/{version}/chunks/{index}/regions")
    public ResultTemplate regions(@PathVariable long id, @PathVariable int version, @PathVariable int index) {
        return service.regionInfo(id, version, index, false);
    }

    @GetMapping("/documents/{id}/versions/{version}/chunks/{index}/region")
    public void region(@PathVariable long id, @PathVariable int version, @PathVariable int index,
        @RequestParam(defaultValue="0") int region, HttpServletResponse response) throws IOException {
        byte[] image = service.originalRegion(id, version, index, region, false);
        response.setContentType("image/png"); response.setContentLength(image.length);
        response.setHeader("Cache-Control", "private, no-store"); response.setHeader("X-Content-Type-Options", "nosniff");
        response.getOutputStream().write(image);
    }
}
