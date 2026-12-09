"""由 Java 调用的内部知识处理接口，不向商城浏览器公开。"""

import base64
import binascii
import hmac
from threading import Lock, RLock
from pathlib import Path
from typing import Literal

from fastapi import APIRouter, Depends, Header, HTTPException
from pydantic import BaseModel, ConfigDict, Field, SecretStr, model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict

PROJECT_ROOT = Path(__file__).resolve().parents[1]
router = APIRouter(prefix="/internal/knowledge", tags=["内部知识处理"])
_operation_guard = Lock()
_operation_locks: dict[tuple[str, str, int], RLock] = {}
_deleted_documents: set[tuple[str, str, int]] = set()


class KnowledgeSettings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=PROJECT_ROOT / ".env", extra="ignore", hide_input_in_errors=True
    )
    knowledge_service_token: SecretStr = SecretStr("")
    chroma_persist_dir: str = "./data/chroma"
    chroma_collection_name: str = "mall_knowledge"
    embedding_model: str = ""
    embedding_base_url: str = ""
    embedding_api_key: SecretStr = SecretStr("")
    embedding_batch_size: int = Field(default=10, ge=1, le=64)
    embedding_timeout_seconds: float = Field(default=20, gt=0, le=60)
    rag_top_k: int = Field(default=3, ge=1, le=5)
    rag_max_distance: float = Field(default=0.45, ge=0, le=2)
    rag_timeout_seconds: float = Field(default=30, gt=0, le=60)
    knowledge_parse_timeout_seconds: float = Field(default=75, gt=0, le=160)
    knowledge_remove_repeated_noise: bool = True
    knowledge_ocr_enabled: bool = True
    knowledge_ocr_command: str = ""
    knowledge_ocr_languages: str = "chi_sim+eng"
    knowledge_ocr_timeout_seconds: float = Field(default=15, gt=0, le=45)
    knowledge_ocr_min_confidence: float = Field(default=60, ge=0, le=100)
    knowledge_vision_enabled: bool = False
    knowledge_vision_base_url: str = ""
    knowledge_vision_model: str = ""
    knowledge_vision_api_key: SecretStr = SecretStr("")
    knowledge_vision_timeout_seconds: float = Field(default=20, gt=0, le=60)
    modelscope_api_key: SecretStr = SecretStr("")
    modelscope_base_url: str = "https://api-inference.modelscope.cn/v1"
    modelscope_model: str = "Qwen/Qwen3.5-27B"

    def embeddings(self, **clients):
        from langchain_openai import OpenAIEmbeddings
        return OpenAIEmbeddings(
            model=self.embedding_model, base_url=self.embedding_base_url,
            api_key=self.embedding_api_key.get_secret_value(), check_embedding_ctx_length=False,
            request_timeout=self.embedding_timeout_seconds, max_retries=0,
            chunk_size=self.embedding_batch_size, **clients,
        )

    def collection(self, create=False):
        import chromadb
        path = Path(self.chroma_persist_dir)
        if not path.is_absolute(): path = PROJECT_ROOT / path
        client = chromadb.PersistentClient(path=str(path.resolve()))
        metadata = {"embedding_model": self.embedding_model, "embedding_base_url": self.embedding_base_url,
                    "hnsw:space": "cosine"}
        collection = (client.get_or_create_collection(self.chroma_collection_name, embedding_function=None, metadata=metadata)
                      if create else client.get_collection(self.chroma_collection_name, embedding_function=None))
        stored = collection.metadata or {}
        if stored.get("embedding_model") != self.embedding_model or stored.get("embedding_base_url") != self.embedding_base_url:
            raise HTTPException(400, "embedding 模型已变更，请使用新 collection 并重新建立索引")
        if stored.get("hnsw:space") != "cosine":
            raise HTTPException(400, "旧索引未使用余弦距离，请在新 collection 中重新发布知识版本")
        return client, collection


def authorize(x_knowledge_token: str | None = Header(default=None)) -> KnowledgeSettings:
    settings = KnowledgeSettings()
    expected = settings.knowledge_service_token.get_secret_value()
    if not expected:
        raise HTTPException(503, "知识处理服务未配置 KNOWLEDGE_SERVICE_TOKEN")
    if not x_knowledge_token or not hmac.compare_digest(x_knowledge_token.encode(), expected.encode()):
        raise HTTPException(403, "无权访问知识处理服务")
    return settings


class ParseRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    documentId: int = Field(gt=0)
    version: int = Field(gt=0)
    fileType: str = Field(pattern="^(TEXT|TXT|PDF)$")
    content: str = Field(max_length=14_000_000)
    chunkSize: int = Field(default=800, ge=200, le=2000)
    chunkOverlap: int = Field(default=120, ge=0, le=500)

    @model_validator(mode="after")
    def valid_overlap(self):
        if self.chunkOverlap >= self.chunkSize:
            raise ValueError("切片重叠必须小于切片长度")
        return self


def normalize(text: str) -> str:
    return text.replace("\r\n", "\n").replace("\r", "\n").removeprefix("\ufeff")


def split_text(text: str, size: int, overlap: int):
    start = 0
    while start < len(text):
        end = min(start + size, len(text))
        if end < len(text):
            # 优先在段落/句子边界结束，保留原文的字符位置。
            for separator in ("\n\n", "\n", "。", ". "):
                boundary = text.rfind(separator, start + size // 2, end)
                if boundary >= 0:
                    end = boundary + len(separator)
                    break
        raw = text[start:end]
        if raw.strip():
            left = len(raw) - len(raw.lstrip())
            right = len(raw.rstrip())
            yield start + left, start + right, raw.strip()
        if end == len(text):
            break
        start = max(start + 1, end - overlap)


def parse_document(fields: ParseRequest, settings: KnowledgeSettings | None = None) -> dict:
    try:
        content = base64.b64decode(fields.content, validate=True)
    except (binascii.Error, ValueError):
        raise HTTPException(400, "知识文件编码无效") from None
    limit = 10 * 1024 * 1024 if fields.fileType == "PDF" else 5 * 1024 * 1024
    if not content or len(content) > limit:
        raise HTTPException(400, "知识文件为空或超出大小限制")
    if fields.fileType == "PDF":
        if not content.startswith(b"%PDF-"):
            raise HTTPException(400, "PDF 损坏或无法解析，请检查原文件")
        from retrieval.pdf_layout import parse_pdf
        return parse_pdf(content, fields, settings or KnowledgeSettings(), split_text)
    pages: list[tuple[int | None, str]] = []
    page_count = None
    try:
        text = normalize(content.decode("utf-8"))
    except UnicodeDecodeError:
        raise HTTPException(400, "TXT 必须使用 UTF-8 编码") from None
    if not text.strip() or any(ord(c) < 32 and c not in "\n\t" for c in text) or "\ufffd" in text:
        raise HTTPException(400, "TXT 为空、包含二进制内容或乱码")
    if len(text) > 1_000_000:
        raise HTTPException(400, "解析文本过长，请拆分文档")
    pages.append((None, text))
    chunks = []
    for page, text in pages:
        for start, end, chunk in split_text(text, fields.chunkSize, fields.chunkOverlap):
            index = len(chunks) + 1
            chunks.append({
                "id": f"doc-{fields.documentId}-v{fields.version}-c{index}",
                "documentId": fields.documentId, "version": fields.version,
                "chunkIndex": index, "text": chunk,
                "pageStart": page, "pageEnd": page,
                "charStart": start if page is None else None,
                "charEnd": end if page is None else None,
            })
            if len(chunks) > 5000:
                raise HTTPException(400, "切片数量过多，请拆分文档或增大切片长度")
    return {"text": "\n\n".join(text for _, text in pages), "pageCount": page_count, "chunks": chunks}


@router.post("/parse", dependencies=[Depends(authorize)])
def parse(fields: ParseRequest):
    return parse_document(fields)


class ImageFact(BaseModel):
    model_config = ConfigDict(extra="forbid", allow_inf_nan=False)
    label: str = Field(max_length=200)
    value: str | float
    unit: str = Field(default="", max_length=80)
    evidence: Literal["visible_label", "estimate", "uncertain"]


class FlowEdge(BaseModel):
    model_config = ConfigDict(extra="forbid")
    source: str = Field(alias="from", max_length=200)
    target: str = Field(alias="to", max_length=200)
    condition: str = Field(default="", max_length=300)


class ImageUnderstanding(BaseModel):
    model_config = ConfigDict(extra="forbid")
    kind: Literal["image", "flowchart", "product", "chart"]
    readable: bool
    description: str = Field(max_length=1000)
    facts: list[ImageFact] = Field(default_factory=list, max_length=50)
    nodes: list[str] = Field(default_factory=list, max_length=50)
    edges: list[FlowEdge] = Field(default_factory=list, max_length=100)
    warnings: list[str] = Field(default_factory=list, max_length=30)


class RegionRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    content: str = Field(max_length=14_000_000)
    page: int = Field(ge=1, le=500)
    bbox: list[float] = Field(min_length=4, max_length=4)


@router.post("/region", dependencies=[Depends(authorize)])
def original_region(fields: RegionRequest):
    try:
        content = base64.b64decode(fields.content, validate=True)
    except (ValueError, binascii.Error):
        raise HTTPException(400, "原文件编码无效") from None
    from retrieval.pdf_layout import render_region
    return {"content": base64.b64encode(render_region(content, fields.page, fields.bbox)).decode(),
            "contentType": "image/png"}


class IndexChunk(BaseModel):
    model_config = ConfigDict(extra="forbid")
    id: str = Field(max_length=100)
    documentId: int = Field(gt=0)
    version: int = Field(gt=0)
    chunkIndex: int = Field(gt=0)
    text: str = Field(min_length=1, max_length=2000)
    pageStart: int | None = None
    pageEnd: int | None = None
    charStart: int | None = None
    charEnd: int | None = None
    metadataJson: str | None = Field(default=None, max_length=16000)


class IndexRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    documentId: int = Field(gt=0)
    version: int = Field(gt=0)
    title: str = Field(min_length=1, max_length=200)
    source: str = Field(min_length=1, max_length=500)
    fileName: str = Field(max_length=255)
    chunks: list[IndexChunk] = Field(min_length=1, max_length=5000)

    @model_validator(mode="after")
    def valid_ids(self):
        for index, chunk in enumerate(self.chunks, 1):
            if (chunk.documentId != self.documentId or chunk.version != self.version
                or chunk.chunkIndex != index
                or chunk.id != f"doc-{self.documentId}-v{self.version}-c{index}"):
                raise ValueError("切片与文档版本不一致")
        return self


def _document_operation(settings: KnowledgeSettings, document_id: int):
    path = Path(settings.chroma_persist_dir)
    if not path.is_absolute():
        path = PROJECT_ROOT / path
    key = (str(path.resolve()), settings.chroma_collection_name, document_id)
    with _operation_guard:
        lock = _operation_locks.setdefault(key, RLock())
    return key, lock


def index_document(fields: IndexRequest, settings: KnowledgeSettings) -> None:
    key, lock = _document_operation(settings, fields.documentId)
    with lock:
        if key in _deleted_documents:
            raise HTTPException(400, "知识文档已删除，不能重新建立索引")
        _index_document(fields, settings)


def _index_document(fields: IndexRequest, settings: KnowledgeSettings) -> None:
    if not settings.embedding_model or not settings.embedding_base_url or not settings.embedding_api_key.get_secret_value():
        raise HTTPException(503, "尚未配置 embedding 服务，草稿已保留；配置后可重试发布")
    try:
        _, collection = settings.collection(create=True)
        embeddings = settings.embeddings()
        # 只写入候选版本；发布与停用以 Java published_version 为准。
        # 后续 RAG 必须先取得 Java 的有效版本清单，不能直接搜索所有向量。
        for start in range(0, len(fields.chunks), settings.embedding_batch_size):
            batch = fields.chunks[start:start + settings.embedding_batch_size]
            vectors = embeddings.embed_documents([chunk.text for chunk in batch])
            metas = []
            for chunk in batch:
                meta = {"document_id": fields.documentId, "version": fields.version,
                        "title": fields.title, "source": fields.source, "file_name": fields.fileName,
                        "chunk_index": chunk.chunkIndex}
                for key, value in (("page_start", chunk.pageStart), ("page_end", chunk.pageEnd)):
                    if value is not None:
                        meta[key] = value
                metas.append(meta)
            collection.upsert(ids=[chunk.id for chunk in batch], documents=[chunk.text for chunk in batch],
                              embeddings=vectors, metadatas=metas)
        # A draft can be reparsed after failed indexing. Remove obsolete IDs only
        # after all replacement chunks are written; other versions remain intact.
        existing = collection.get(where={"$and": [{"document_id": fields.documentId}, {"version": fields.version}]},
                                  include=["metadatas"])
        expected = {chunk.id for chunk in fields.chunks}
        obsolete = [chunk_id for chunk_id in existing["ids"] if chunk_id not in expected]
        if obsolete:
            collection.delete(ids=obsolete)
    except HTTPException:
        raise
    except Exception:
        raise HTTPException(503, "向量索引构建失败，请检查 embedding 服务与 Chroma 后重试") from None


@router.post("/index")
def index(fields: IndexRequest, settings: KnowledgeSettings = Depends(authorize)):
    index_document(fields, settings)
    return {"status": "READY", "chunkCount": len(fields.chunks)}


class DeleteRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    documentId: int = Field(gt=0)


def delete_document(fields: DeleteRequest, settings: KnowledgeSettings) -> None:
    import chromadb
    from chromadb.errors import NotFoundError

    key, lock = _document_operation(settings, fields.documentId)
    with lock:
        try:
            # 删除不需要 embedding 配置，也不校验旧 collection 的模型元数据。
            # 只按服务端文档 ID 清理全部版本，保留同 collection 中的其他知识。
            client = chromadb.PersistentClient(path=key[0])
            try:
                collection = client.get_collection(key[1], embedding_function=None)
            except NotFoundError:
                _deleted_documents.add(key)
                return
            collection.delete(where={"document_id": fields.documentId})
            if collection.get(where={"document_id": fields.documentId}, include=[])["ids"]:
                raise HTTPException(503, "向量索引尚未清理完成，请重试删除")
            # 当前进程的迟到索引请求不能重新写回已删除文档。
            _deleted_documents.add(key)
        except HTTPException:
            raise
        except Exception:
            raise HTTPException(503, "向量索引删除失败，请检查 Chroma 后重试删除") from None


@router.post("/delete")
def delete(fields: DeleteRequest, settings: KnowledgeSettings = Depends(authorize)):
    delete_document(fields, settings)
    return {"status": "DELETED", "documentId": fields.documentId}
