package com.example.api.service;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.example.api.dto.KnowledgeRequests;
import com.example.api.entity.*;
import com.example.api.mapper.*;
import com.example.api.exception.*;
import com.example.api.utils.*;
import tools.jackson.databind.json.JsonMapper;

@Service
public class KnowledgeService {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final KnowledgeDocumentMapper documents;
    private final KnowledgeVersionMapper versions;
    private final KnowledgeChunkMapper chunks;
    private final FileStorageService files;
    private final KnowledgeProcessor processor;
    private final TransactionTemplate tx;
    private final long txtMax;
    private final long pdfMax;

    public KnowledgeService(KnowledgeDocumentMapper documents, KnowledgeVersionMapper versions,
        KnowledgeChunkMapper chunks, FileStorageService files, KnowledgeProcessor processor,
        PlatformTransactionManager manager, @Value("${ai.knowledge.txt-max-bytes:5242880}") long txtMax,
        @Value("${ai.knowledge.pdf-max-bytes:10485760}") long pdfMax) {
        this.documents = documents; this.versions = versions; this.chunks = chunks; this.files = files;
        this.processor = processor; this.tx = new TransactionTemplate(manager); this.txtMax = txtMax; this.pdfMax = pdfMax;
    }

    public record Saved(KnowledgeVersionEntity version, boolean reused) {}
    public record VersionSummary(int version, String title, String fileType, String status, String parseStatus,
        String indexStatus, Integer createdBy, LocalDateTime createdAt) {}

    public ResultTemplate publishedManifest() {
        var active = versions.activeManifest();
        return new ResultTemplate().putPayload("versions", active.size() > 2000 ? active.subList(0, 2000) : active)
            .putPayload("truncated", active.size() > 2000);
    }

    public ResultTemplate list(Integer owner, String keyword, String type, String status, String parse, String index,
        int page, int pageSize) {
        keyword = clean(keyword);
        type = choice(type, Set.of("TEXT", "TXT", "PDF"));
        status = choice(status, Set.of("DRAFT", "PUBLISHED", "SUPERSEDED", "DISABLED"));
        parse = choice(parse, Set.of("PENDING", "PROCESSING", "READY", "FAILED"));
        index = choice(index, Set.of("NOT_INDEXED", "PROCESSING", "READY", "FAILED"));
        int count = versions.countDocuments(owner, keyword, type, status, parse, index);
        Pagination p = Pagination.paginate(count, Math.min(Math.max(pageSize, 1), 100), page);
        return new ResultTemplate().putPayload("documents", versions.listDocuments(owner, keyword, type, status, parse, index,
            p.getLimit(), p.getOffset())).putPayload("pagination", p);
    }

    public ResultTemplate detail(long id, int version) {
        KnowledgeDocumentEntity doc = documents.selectById(id);
        if (doc == null) throw missing();
        List<VersionSummary> history = versions.selectList(new QueryWrapper<KnowledgeVersionEntity>()
            .eq("document_id", id).orderByDesc("version")).stream().map(v -> new VersionSummary(v.getVersion(),
                v.getTitle(), v.getFileType(), v.getStatus(), v.getParseStatus(), v.getIndexStatus(), v.getCreatedBy(), v.getCreatedAt())).toList();
        Integer active = versions.selectList(new QueryWrapper<KnowledgeVersionEntity>().eq("document_id", id)
            .eq("status", "PUBLISHED").le("effective_at", now()).orderByDesc("version").last("LIMIT 1"))
            .stream().map(KnowledgeVersionEntity::getVersion).findFirst().orElse(null);
        return new ResultTemplate().putPayload("document", doc).putPayload("activeVersion", active).putPayload("version", require(id, version))
            .putPayload("versions", history);
    }

    public ResultTemplate chunkPage(long id, int version, int page, int pageSize) {
        KnowledgeVersionEntity v = require(id, version);
        Pagination p = Pagination.paginate(v.getChunkCount(), Math.min(Math.max(pageSize, 1), 100), page);
        return new ResultTemplate().putPayload("chunks", chunks.selectList(new QueryWrapper<KnowledgeChunkEntity>()
            .eq("document_id", id).eq("version", version).orderByAsc("chunk_index")
            .last("LIMIT " + p.getLimit() + " OFFSET " + p.getOffset()))).putPayload("pagination", p);
    }

    public Saved saveText(Long documentId, int owner, KnowledgeRequests.TextDraft fields) {
        validateMetadata(fields.title(), fields.source(), fields.chunkSize(), fields.chunkOverlap());
        KnowledgeFiles.validateText(fields.text());
        byte[] bytes = fields.text().getBytes(StandardCharsets.UTF_8);
        String hash = KnowledgeFiles.hash(bytes);
        Saved saved = tx.execute(ignored -> {
            versions.lockOwner(owner);
            KnowledgeDocumentEntity doc = documentId == null ? null : lock(documentId);
            if (doc != null) ensureIdle(doc.getId());
            if (doc != null) {
                KnowledgeVersionEntity latest = require(doc.getId(), doc.getLatestVersion());
                if (latest.getContentHash().equals(hash) && latest.getTitle().equals(fields.title().strip())
                    && latest.getSource().equals(fields.source().strip()) && latest.getChunkSize().equals(fields.chunkSize())
                    && latest.getChunkOverlap().equals(fields.chunkOverlap())) return new Saved(latest, true);
            }
            if (doc == null) doc = newDocument(owner);
            else { doc.setLatestVersion(doc.getLatestVersion() + 1); documents.updateById(doc); }
            KnowledgeVersionEntity v = draft(doc, owner, fields.title(), fields.source(), fields.chunkSize(), fields.chunkOverlap());
            v.setFileType("TEXT"); v.setFileName(fields.title().strip() + ".txt"); v.setFileSize((long) bytes.length);
            v.setContentHash(hash); v.setOriginalText(fields.text());
            versions.insert(v);
            return new Saved(v, false);
        });
        if (!saved.reused()) parse(saved.version().getDocumentId(), saved.version().getVersion());
        return new Saved(require(saved.version().getDocumentId(), saved.version().getVersion()), saved.reused());
    }

    public Saved importFile(Long documentId, int owner, String title, String source, int size, int overlap,
        String filename, byte[] content) throws IOException {
        validateMetadata(title, source, size, overlap);
        KnowledgeFiles.ValidatedFile file = KnowledgeFiles.validate(filename, content, txtMax, pdfMax);
        // 先查重，不重复上传原文件；事务中再次核对，处理并发导入。
        KnowledgeVersionEntity duplicate = versions.duplicate(owner, file.hash(), file.type());
        if (documentId == null && duplicate != null) return new Saved(duplicate, true);
        String path = files.storeKnowledge(file.bytes(), file.type().toLowerCase(Locale.ROOT));
        Saved saved;
        try { saved = tx.execute(ignored -> {
            versions.lockOwner(owner);
            KnowledgeVersionEntity existing = versions.duplicate(owner, file.hash(), file.type());
            if (documentId == null && existing != null) return new Saved(existing, true);
            KnowledgeDocumentEntity doc = documentId == null ? newDocument(owner) : lock(documentId);
            if (documentId != null) {
                ensureIdle(doc.getId());
                KnowledgeVersionEntity latest = require(doc.getId(), doc.getLatestVersion());
                if (latest.getContentHash().equals(file.hash()) && latest.getTitle().equals(title.strip())
                    && latest.getSource().equals(source.strip()) && latest.getChunkSize() == size && latest.getChunkOverlap() == overlap)
                    return new Saved(latest, true);
                doc.setLatestVersion(doc.getLatestVersion() + 1); documents.updateById(doc);
            }
            KnowledgeVersionEntity v = draft(doc, owner, title, source, size, overlap);
            v.setFileName(file.filename()); v.setFileType(file.type()); v.setFileSize((long) file.bytes().length);
            v.setObjectPath(path); v.setContentHash(file.hash()); v.setOriginalText(file.text());
            versions.insert(v);
            return new Saved(v, false);
        }); } catch (RuntimeException error) { discard(path); throw error; }
        if (saved.reused()) discard(path);
        if (!saved.reused()) parse(saved.version().getDocumentId(), saved.version().getVersion());
        return new Saved(require(saved.version().getDocumentId(), saved.version().getVersion()), saved.reused());
    }

    public KnowledgeVersionEntity parse(long id, int version) {
        KnowledgeVersionEntity input = begin(id, version);
        if (input.getOperationToken() == null) return input;
        try {
            byte[] content;
            if (input.getObjectPath() != null) {
                try (FileStorageService.StoredFile file = files.loadKnowledge(input.getObjectPath()).orElseThrow(
                    () -> new TradeFailedException("知识原文件不存在，请重新导入"))) {
                    content = file.content().readAllBytes();
                }
            } else content = input.getOriginalText().getBytes(StandardCharsets.UTF_8);
            KnowledgeProcessor.Parsed parsed = processor.parse(input, content);
            validateParsed(input, parsed);
            tx.executeWithoutResult(ignored -> {
                lock(id);
                KnowledgeVersionEntity v = require(id, version);
                if (!Objects.equals(v.getOperationToken(), input.getOperationToken())) return;
                chunks.delete(new QueryWrapper<KnowledgeChunkEntity>().eq("document_id", id).eq("version", version));
                for (KnowledgeChunkEntity chunk : parsed.chunks()) chunks.insert(chunk);
                v.setOriginalText(parsed.text()); v.setPageCount(parsed.pageCount()); v.setChunkCount(parsed.chunks().size());
                v.setAnalysisJson(parsed.analysisJson());
                v.setParseStatus("READY"); finish(v); versions.updateById(v);
            });
        } catch (Exception error) { fail(input, false, error); }
        return require(id, version);
    }

    public KnowledgeVersionEntity publish(long id, int version, LocalDateTime effectiveAt) {
        KnowledgeVersionEntity input = tx.execute(ignored -> {
            KnowledgeDocumentEntity doc = lock(id); ensureIdle(id);
            KnowledgeVersionEntity v = require(id, version);
            if ("PUBLISHED".equals(v.getStatus())) return v;
            if (doc.getPublishedVersion() != null && version <= doc.getPublishedVersion())
                throw new TradeFailedException("已有更新版本发布，请基于最新内容创建新版本");
            if (!"DRAFT".equals(v.getStatus())) throw new TradeFailedException("仅草稿版本可发布，请创建新版本");
            if (!"READY".equals(v.getParseStatus()) || v.getChunkCount() < 1) throw new TradeFailedException("请先完成解析并核对切片");
            v.setEffectiveAt(effectiveAt); v.setIndexStatus("PROCESSING"); start(v); versions.updateById(v); return v;
        });
        if (input.getOperationToken() == null) return input;
        try {
            List<KnowledgeChunkEntity> all = chunks.selectList(new QueryWrapper<KnowledgeChunkEntity>()
                .eq("document_id", id).eq("version", version).orderByAsc("chunk_index"));
            processor.index(input, all);
            tx.executeWithoutResult(ignored -> {
                KnowledgeDocumentEntity doc = lock(id);
                KnowledgeVersionEntity v = require(id, version);
                if (!Objects.equals(v.getOperationToken(), input.getOperationToken())) return;
                // 定时生效的版本也保持旧版本可用，检索方按 effective_at 选择。
                v.setStatus("PUBLISHED"); v.setIndexStatus("READY"); v.setPublishedAt(now());
                finish(v); versions.updateById(v);
                doc.setPublishedVersion(version); documents.updateById(doc);
            });
        } catch (Exception error) { fail(input, true, error); }
        return require(id, version);
    }

    public void disable(long id) {
        tx.executeWithoutResult(ignored -> {
            KnowledgeDocumentEntity doc = lock(id); ensureIdle(id);
            for (KnowledgeVersionEntity v : versions.selectList(new QueryWrapper<KnowledgeVersionEntity>()
                .eq("document_id", id).eq("status", "PUBLISHED"))) {
                v.setStatus("DISABLED"); versions.updateById(v);
            }
            doc.setPublishedVersion(null); documents.updateById(doc);
        });
    }

    private record Deletion(KnowledgeVersionEntity version, List<String> paths, boolean indexed) {}

    public void delete(long id) throws IOException {
        if (id < 1) throw missing();
        Deletion input = tx.execute(ignored -> {
            KnowledgeDocumentEntity doc = documents.lock(id);
            if (doc == null) return null; // 同号重试也可确认删除成功。
            KnowledgeVersionEntity latest = require(id, doc.getLatestVersion());
            if (deleting(latest)) {
                if (latest.getProcessingStartedAt() != null && latest.getProcessingStartedAt().isAfter(now().minusMinutes(5)))
                    throw new TradeFailedException("知识正在删除中，请稍后刷新；处理中断后 5 分钟可重试");
            } else ensureIdle(id);
            List<KnowledgeVersionEntity> history = versions.selectList(new QueryWrapper<KnowledgeVersionEntity>()
                .eq("document_id", id).orderByAsc("version"));
            boolean indexed = history.stream().anyMatch(v -> !"NOT_INDEXED".equals(v.getIndexStatus()));
            List<String> paths = history.stream().map(KnowledgeVersionEntity::getObjectPath)
                .filter(Objects::nonNull).distinct().toList();
            // 先退出有效清单，再清理外部资源。操作标识保留到全部完成，失败后只能重试删除。
            doc.setPublishedVersion(null); documents.updateById(doc);
            latest.setStatus("DISABLED"); start(latest); versions.updateById(latest);
            return new Deletion(latest, paths, indexed);
        });
        if (input == null) return;
        try {
            // 不跨 Python / RustFS 调用持数据库行锁；从未建立索引的草稿可直接删除。
            if (input.indexed()) processor.delete(id);
            for (String path : input.paths()) {
                if (versions.selectCount(new QueryWrapper<KnowledgeVersionEntity>().eq("object_path", path)
                    .ne("document_id", id)) == 0) files.deleteKnowledge(path);
            }
            tx.executeWithoutResult(ignored -> {
                KnowledgeDocumentEntity doc = documents.lock(id);
                if (doc == null) return;
                KnowledgeVersionEntity latest = require(id, doc.getLatestVersion());
                if (!Objects.equals(latest.getOperationToken(), input.version().getOperationToken()))
                    throw new TradeFailedException("知识删除操作已失效，请刷新后重试");
                chunks.delete(new QueryWrapper<KnowledgeChunkEntity>().eq("document_id", id));
                versions.delete(new QueryWrapper<KnowledgeVersionEntity>().eq("document_id", id));
                documents.deleteById(id);
            });
        } catch (IOException | RuntimeException error) {
            tx.executeWithoutResult(ignored -> {
                KnowledgeDocumentEntity doc = documents.lock(id);
                if (doc == null) return;
                KnowledgeVersionEntity latest = require(id, doc.getLatestVersion());
                if (!Objects.equals(latest.getOperationToken(), input.version().getOperationToken())) return;
                latest.setProcessingStartedAt(null);
                latest.setErrorMessage("知识删除未完成，请重试删除"); versions.updateById(latest);
            });
            throw error;
        }
    }

    private static boolean deleting(KnowledgeVersionEntity version) {
        return "DISABLED".equals(version.getStatus()) && version.getOperationToken() != null;
    }

    public FileStorageService.StoredFile original(long id, int version) throws IOException {
        KnowledgeVersionEntity v = require(id, version);
        if (v.getObjectPath() != null) return files.loadKnowledge(v.getObjectPath())
            .orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND));
        byte[] content = v.getOriginalText().getBytes(StandardCharsets.UTF_8);
        return new FileStorageService.StoredFile(new ByteArrayInputStream(content), "text/plain; charset=utf-8", content.length,
            v.getContentHash(), java.time.Instant.EPOCH);
    }

    public KnowledgeVersionEntity require(long id, int version) {
        if (id < 1 || version < 1) throw missing();
        KnowledgeVersionEntity v = versions.find(id, version);
        if (v == null) throw missing();
        return v;
    }

    private void requirePublicVersion(long id, int version) {
        if (versions.activeManifest().stream().noneMatch(v -> v.documentId() == id && v.version() == version))
            throw missing();
    }

    private KnowledgeChunkEntity requireChunk(long id, int version, int index, boolean publishedOnly) {
        if (index < 1 || index > 5000) throw missing();
        if (publishedOnly) requirePublicVersion(id, version);
        require(id, version);
        KnowledgeChunkEntity c = chunks.selectById("doc-" + id + "-v" + version + "-c" + index);
        if (c == null || !Objects.equals(c.getDocumentId(), id) || !Objects.equals(c.getVersion(), version)) throw missing();
        return c;
    }

    public ResultTemplate regionInfo(long id, int version, int index, boolean publishedOnly) {
        KnowledgeChunkEntity c = requireChunk(id, version, index, publishedOnly);
        Object metadata = c.getMetadataJson() == null ? Map.of("regions", List.of())
            : JSON.readValue(c.getMetadataJson(), Map.class);
        return new ResultTemplate().putPayload("metadata", metadata);
    }

    public byte[] originalRegion(long id, int version, int index, int regionIndex, boolean publishedOnly) throws IOException {
        KnowledgeChunkEntity c = requireChunk(id, version, index, publishedOnly);
        if (c.getMetadataJson() == null || regionIndex < 0 || regionIndex >= 32) throw missing();
        var metadata = JSON.readTree(c.getMetadataJson());
        var regions = metadata.path("regions");
        if (!regions.isArray() || regionIndex >= regions.size()) throw missing();
        var selected = regions.get(regionIndex);
        var coordinates = selected.path("bbox");
        if (!coordinates.isArray() || coordinates.size() != 4 || !selected.path("page").isIntegralNumber()) throw missing();
        List<Double> bbox = new ArrayList<>();
        for (var coordinate : coordinates) {
            if (!coordinate.isNumber() || !Double.isFinite(coordinate.asDouble())
                || coordinate.asDouble() < 0 || coordinate.asDouble() > 1) throw missing();
            bbox.add(coordinate.asDouble());
        }
        KnowledgeVersionEntity v = require(id, version);
        if (!"PDF".equals(v.getFileType()) || bbox.get(0) >= bbox.get(2) || bbox.get(1) >= bbox.get(3)) throw missing();
        byte[] content;
        try (FileStorageService.StoredFile file = original(id, version)) {
            content = file.content().readNBytes((int)pdfMax + 1);
        }
        if (content.length > pdfMax) throw new TradeFailedException("原文件超过大小限制");
        byte[] result = processor.renderRegion(content, selected.path("page").asInt(), bbox);
        if (publishedOnly) requirePublicVersion(id, version);
        return result;
    }
    private KnowledgeDocumentEntity lock(long id) {
        KnowledgeDocumentEntity doc = documents.lock(id);
        if (doc == null) throw missing(); return doc;
    }
    private KnowledgeDocumentEntity newDocument(int owner) {
        KnowledgeDocumentEntity doc = new KnowledgeDocumentEntity();
        doc.setLatestVersion(1); doc.setCreatedBy(owner); documents.insert(doc); return doc;
    }
    private KnowledgeVersionEntity draft(KnowledgeDocumentEntity doc, int owner, String title, String source, int size, int overlap) {
        KnowledgeVersionEntity v = new KnowledgeVersionEntity();
        v.setDocumentId(doc.getId()); v.setVersion(doc.getLatestVersion()); v.setCreatedBy(owner);
        v.setTitle(title.strip()); v.setSource(source.strip()); v.setChunkSize(size); v.setChunkOverlap(overlap);
        v.setChunkCount(0); v.setParseStatus("PENDING"); v.setIndexStatus("NOT_INDEXED"); v.setStatus("DRAFT"); return v;
    }
    private KnowledgeVersionEntity begin(long id, int version) {
        return tx.execute(ignored -> {
            lock(id); ensureIdle(id);
            KnowledgeVersionEntity v = require(id, version);
            if ("READY".equals(v.getParseStatus())) return v;
            if (!"DRAFT".equals(v.getStatus())) throw new TradeFailedException("已发布版本不能重新解析，请创建新版本");
            v.setParseStatus("PROCESSING"); start(v); versions.updateById(v); return v;
        });
    }
    private void ensureIdle(long id) {
        for (KnowledgeVersionEntity v : versions.selectList(new QueryWrapper<KnowledgeVersionEntity>()
            .eq("document_id", id).isNotNull("operation_token"))) {
            if (deleting(v)) throw new TradeFailedException("知识删除未完成，请重试删除");
            if (v.getProcessingStartedAt() != null && v.getProcessingStartedAt().isAfter(now().minusMinutes(5)))
                throw new TradeFailedException("文档正在处理中，请稍后刷新；处理中断后 5 分钟可重试");
            if ("PROCESSING".equals(v.getParseStatus())) v.setParseStatus("FAILED");
            if ("PROCESSING".equals(v.getIndexStatus())) v.setIndexStatus("FAILED");
            v.setErrorMessage("上次处理已中断，请重试"); v.setOperationToken(null); v.setProcessingStartedAt(null); versions.updateById(v);
        }
    }
    private void start(KnowledgeVersionEntity v) {
        v.setOperationToken(UUID.randomUUID().toString()); v.setProcessingStartedAt(now()); v.setErrorMessage(null);
    }
    private void finish(KnowledgeVersionEntity v) {
        v.setOperationToken(null); v.setProcessingStartedAt(null); v.setErrorMessage(null);
    }
    private void fail(KnowledgeVersionEntity input, boolean index, Exception error) {
        tx.executeWithoutResult(ignored -> {
            lock(input.getDocumentId());
            KnowledgeVersionEntity v = require(input.getDocumentId(), input.getVersion());
            if (!Objects.equals(v.getOperationToken(), input.getOperationToken())) return;
            if (index) v.setIndexStatus("FAILED"); else v.setParseStatus("FAILED");
            finish(v);
            v.setErrorMessage(error instanceof TradeFailedException ? error.getMessage() : "知识处理失败，请检查服务后重试");
            versions.updateById(v);
        });
    }
    private static void validateParsed(KnowledgeVersionEntity v, KnowledgeProcessor.Parsed parsed) {
        if (parsed == null || parsed.text() == null || parsed.text().isBlank() || parsed.text().length() > 1000000
            || parsed.chunks() == null || parsed.chunks().isEmpty() || parsed.chunks().size() > 5000)
            throw new TradeFailedException("解析结果无有效文字或切片，请核对原文件");
        if (parsed.analysisJson() != null && (parsed.analysisJson().length() > 8000000
            || !JSON.readTree(parsed.analysisJson()).isObject()))
            throw new TradeFailedException("结构化解析结果无效或过大");
        for (int i = 0; i < parsed.chunks().size(); i++) {
            KnowledgeChunkEntity c = parsed.chunks().get(i);
            if (!Objects.equals(c.getDocumentId(), v.getDocumentId()) || !Objects.equals(c.getVersion(), v.getVersion())
                || !Objects.equals(c.getChunkIndex(), i + 1) || !Objects.equals(c.getId(), "doc-" + v.getDocumentId() + "-v" + v.getVersion() + "-c" + (i+1))
                || c.getText() == null || c.getText().isBlank() || c.getText().length() > 2000)
                throw new TradeFailedException("切片结果与文档版本不一致，请重试");
            if (c.getMetadataJson() != null && (c.getMetadataJson().length() > 16000
                || !JSON.readTree(c.getMetadataJson()).isObject()))
                throw new TradeFailedException("切片区域元数据无效");
            if ("PDF".equals(v.getFileType()) && (parsed.pageCount() == null || c.getPageStart() == null
                || c.getPageEnd() == null || c.getPageStart() < 1 || c.getPageEnd() < c.getPageStart() || c.getPageEnd() > parsed.pageCount()))
                throw new TradeFailedException("PDF 切片缺少有效页码，请重试");
        }
    }
    private static void validateMetadata(String title, String source, int size, int overlap) {
        if (title == null || title.isBlank() || title.strip().length() > 200 || source == null || source.isBlank() || source.strip().length() > 500)
            throw new ValidateFailedException("请填写标题与来源，标题最多 200 字，来源最多 500 字");
        if (size < 200 || size > 2000 || overlap < 0 || overlap > 500 || overlap >= size)
            throw new ValidateFailedException("切片长度需为 200～2000，重叠需小于切片长度且不超过 500");
    }
    private static String clean(String value) { return value == null || value.isBlank() ? null : value.strip(); }
    private static LocalDateTime now() { return LocalDateTime.now(java.time.ZoneId.of("Asia/Shanghai")); }
    private void discard(String path) {
        try { files.deleteKnowledge(path); }
        catch (IOException error) { org.slf4j.LoggerFactory.getLogger(KnowledgeService.class).warn("未使用的知识原文件清理失败"); }
    }
    private static String choice(String value, Set<String> allowed) {
        value = clean(value); if (value != null && !allowed.contains(value)) throw new ValidateFailedException("筛选条件无效"); return value;
    }
    private static org.springframework.web.server.ResponseStatusException missing() {
        return new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND, "知识文档或版本不存在");
    }
}
