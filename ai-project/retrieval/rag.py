"""RAG：Java 确定有效版本，Python 直连本地 Chroma 检索。"""

import asyncio
import math
from typing import Literal

import httpx
from pydantic import BaseModel, ConfigDict, Field, ValidationError
from retrieval.knowledge import KnowledgeSettings


class KnowledgeError(Exception):
    def __init__(self, code: str, message: str):
        super().__init__(message)
        self.code = code


class PublishedVersion(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)
    documentId: int = Field(gt=0)
    version: int = Field(gt=0)
    title: str = Field(min_length=1, max_length=200)
    source: str = Field(min_length=1, max_length=500)
    fileName: str = Field(max_length=255)
    fileType: Literal["TEXT", "TXT", "PDF"]
    pageCount: int | None = Field(default=None, ge=1, le=500)


class KnowledgeCitation(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)
    documentId: int = Field(gt=0)
    version: int = Field(gt=0)
    title: str
    source: str
    fileName: str
    chunkId: str
    chunkIndex: int = Field(gt=0)
    pageStart: int | None = None
    pageEnd: int | None = None
    excerpt: str = Field(min_length=1, max_length=2000)
    reference: int = Field(default=1, ge=1, le=8)


class KnowledgeRetriever:
    def __init__(self, settings: KnowledgeSettings, java: httpx.AsyncClient, embedding_client: httpx.AsyncClient):
        self.settings = settings
        self.java = java
        self.embedding_client = embedding_client

    async def manifest(self) -> dict[tuple[int, int], PublishedVersion]:
        key = self.settings.knowledge_service_token.get_secret_value()
        if not key:
            raise KnowledgeError("KNOWLEDGE_UNAVAILABLE", "商城规则检索尚未配置，请稍后再试。")
        try:
            response = await self.java.get("internal/ai/knowledge/manifest", headers={"X-Knowledge-Token": key})
            if response.status_code != 200:
                raise KnowledgeError("KNOWLEDGE_UNAVAILABLE", "商城规则检索暂时不可用，请稍后再试。")
            body = response.json()
            payload = body["payload"]
            if body.get("status") is not True or payload.get("truncated") is not False:
                raise ValueError("incomplete manifest")
            values = payload["versions"]
            if not isinstance(values, list) or len(values) > 2000:
                raise ValueError("invalid manifest")
            versions = [PublishedVersion.model_validate(value) for value in values]
            if len({v.documentId for v in versions}) != len(versions):
                raise ValueError("duplicate active document")
            return {(v.documentId, v.version): v for v in versions}
        except httpx.TimeoutException:
            raise KnowledgeError("KNOWLEDGE_TIMEOUT", "商城规则检索超时，请稍后再试。") from None
        except (httpx.HTTPError, ValueError, KeyError, TypeError, ValidationError):
            raise KnowledgeError("KNOWLEDGE_UNAVAILABLE", "商城规则检索暂时不可用，请稍后再试。") from None

    def candidates(self, vector: list[float], versions: dict):
        from langchain_chroma import Chroma
        client, collection = self.settings.collection()
        filters = [{"$and": [{"document_id": document}, {"version": version}]} for document, version in versions]
        where = filters[0] if len(filters) == 1 else {"$or": filters}
        store = Chroma(client=client, collection_name=collection.name, embedding_function=None,
                       create_collection_if_not_exists=False)
        return store.similarity_search_by_vector_with_relevance_scores(vector,
            k=self.settings.rag_top_k, filter=where)

    async def search(self, query: str) -> list[KnowledgeCitation]:
        try:
            async with asyncio.timeout(self.settings.rag_timeout_seconds):
                eligible = await self.manifest()
                if not eligible:
                    return []
                if (not self.settings.embedding_model or not self.settings.embedding_base_url
                    or not self.settings.embedding_api_key.get_secret_value()):
                    raise KnowledgeError("KNOWLEDGE_UNAVAILABLE", "商城规则检索尚未配置，请稍后再试。")
                embedding = self.settings.embeddings(http_async_client=self.embedding_client)
                vector = await embedding.aembed_query(query)
                if not vector or any(not math.isfinite(value) for value in vector):
                    raise ValueError("invalid query vector")
                results = await asyncio.to_thread(self.candidates, vector, eligible)
                # 检索过程中发生停用或版本切换时，排除已不再有效的结果。
                current = await self.manifest()
                citations = []
                for document, distance in results:
                    if not math.isfinite(distance) or distance > self.settings.rag_max_distance:
                        continue
                    meta = document.metadata
                    key = (meta.get("document_id"), meta.get("version"))
                    version = current.get(key) if key in eligible else None
                    if version is None:
                        continue
                    index = meta.get("chunk_index")
                    if type(index) is not int or index < 1:
                        raise ValueError("invalid chunk")
                    start, end = meta.get("page_start"), meta.get("page_end")
                    if version.fileType == "PDF":
                        if (type(start) is not int or type(end) is not int or start < 1 or end < start
                            or version.pageCount is None or end > version.pageCount):
                            raise ValueError("invalid PDF source pages")
                    else:
                        start = end = None
                    citations.append(KnowledgeCitation(documentId=version.documentId, version=version.version,
                        title=version.title, source=version.source, fileName=version.fileName,
                        chunkId=f"doc-{version.documentId}-v{version.version}-c{index}", chunkIndex=index,
                        pageStart=start, pageEnd=end, excerpt=document.page_content))
                return citations
        except KnowledgeError:
            raise
        except TimeoutError:
            raise KnowledgeError("KNOWLEDGE_TIMEOUT", "商城规则检索超时，请稍后再试。") from None
        except Exception:
            raise KnowledgeError("KNOWLEDGE_UNAVAILABLE", "商城规则检索暂时不可用，请稍后再试。") from None
