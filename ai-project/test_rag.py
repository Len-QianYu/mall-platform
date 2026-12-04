import json
import httpx
import pytest
from fastapi.testclient import TestClient
from langchain_core.documents import Document
from api import main
from retrieval.knowledge import KnowledgeSettings
from retrieval.rag import KnowledgeRetriever, KnowledgeError
from test_main import upstream, completion, tool_call, sse_events


def entry(document=7, version=2, **kwargs):
    return {"documentId": document, "version": version, "title": "退款规则", "source": "商城售后",
            "fileName": "policy.pdf", "fileType": "PDF", "pageCount": 2, **kwargs}


@pytest.fixture
def indexed(tmp_path, monkeypatch):
    config = {"KNOWLEDGE_SERVICE_TOKEN": "test-knowledge-token", "CHROMA_PERSIST_DIR": str(tmp_path),
        "CHROMA_COLLECTION_NAME": "rag_test", "EMBEDDING_MODEL": "text-embedding-v4",
        "EMBEDDING_BASE_URL": "http://embedding.test/v1", "EMBEDDING_API_KEY": "test-embedding-key"}
    for key, value in config.items(): monkeypatch.setenv(key, value)
    settings = KnowledgeSettings()
    _, collection = settings.collection(create=True)
    collection.upsert(
        ids=["doc-7-v2-c1", "doc-7-v1-c1", "doc-8-v1-c1", "doc-9-v1-c1"],
        documents=["已支付且未发货可提交退款申请，管理员审核后才执行退款。", "旧规则不需审核", "草稿规则", "未来规则"],
        embeddings=[[0.99, 0.1], [1.0, 0.0], [1.0, 0.0], [1.0, 0.0]],
        metadatas=[{"document_id": d, "version": v, "chunk_index": 1, "page_start": 2, "page_end": 2}
                   for d, v in ((7, 2), (7, 1), (8, 1), (9, 1))],
    )
    return settings


class FakeEmbeddings:
    async def aembed_query(self, query): return [1.0, 0.0]


@pytest.mark.asyncio
async def test_real_chroma_filters_ineligible_versions_and_preserves_pdf_sources(indexed, monkeypatch):
    monkeypatch.setattr(KnowledgeSettings, "embeddings", lambda self, **kwargs: FakeEmbeddings())
    calls = []
    def manifest(request):
        calls.append(request)
        return httpx.Response(200, json={"status": True, "payload": {"versions": [entry()], "truncated": False}})
    async with httpx.AsyncClient(base_url="http://java.test/", transport=httpx.MockTransport(manifest)) as client:
        hits = await KnowledgeRetriever(indexed, client, client).search("退款需要审核吗")
    assert len(hits) == 1
    assert hits[0].chunkId == "doc-7-v2-c1" and hits[0].pageStart == 2
    assert "管理员审核" in hits[0].excerpt
    assert all(request.headers["X-Knowledge-Token"] == "test-knowledge-token" for request in calls)
    assert all("Authorization" not in request.headers for request in calls)


@pytest.mark.asyncio
async def test_disabling_during_search_removes_the_result(indexed, monkeypatch):
    monkeypatch.setattr(KnowledgeSettings, "embeddings", lambda self, **kwargs: FakeEmbeddings())
    calls = 0
    def manifest(request):
        nonlocal calls
        calls += 1
        return httpx.Response(200, json={"status": True, "payload": {"versions": [entry()] if calls == 1 else [], "truncated": False}})
    async with httpx.AsyncClient(base_url="http://java.test/", transport=httpx.MockTransport(manifest)) as client:
        assert await KnowledgeRetriever(indexed, client, client).search("退款条件") == []


@pytest.mark.asyncio
async def test_unrelated_context_is_rejected_by_distance(indexed, monkeypatch):
    monkeypatch.setattr(KnowledgeSettings, "embeddings", lambda self, **kwargs: FakeEmbeddings())
    monkeypatch.setattr(KnowledgeRetriever, "candidates", lambda *args: [(Document(page_content="无关内容",
        metadata={"document_id": 7, "version": 2, "chunk_index": 1, "page_start": 2, "page_end": 2}), 1.5)])
    def manifest(request): return httpx.Response(200, json={"status": True, "payload": {"versions": [entry()], "truncated": False}})
    async with httpx.AsyncClient(base_url="http://java.test/", transport=httpx.MockTransport(manifest)) as client:
        assert await KnowledgeRetriever(indexed, client, client).search("其他问题") == []


@pytest.mark.asyncio
@pytest.mark.parametrize("status,payload", [(503, {}), (200, {"versions": [], "truncated": True}),
    (200, {"versions": [{"documentId": 7}], "truncated": False})])
async def test_manifest_failures_are_not_treated_as_no_rules(indexed, status, payload):
    def manifest(request): return httpx.Response(status, json={"status": True, "payload": payload})
    async with httpx.AsyncClient(base_url="http://java.test/", transport=httpx.MockTransport(manifest)) as client:
        with pytest.raises(KnowledgeError) as error: await KnowledgeRetriever(indexed, client, client).search("退款")
    assert error.value.code == "KNOWLEDGE_UNAVAILABLE"


@pytest.mark.parametrize("chat_model", ["Qwen/Qwen3.5-27B", "deepseek-chat"])
def test_chat_rag_uses_separate_embedding_model_and_structured_citations(indexed, upstream, monkeypatch, chat_model):
    monkeypatch.setenv("MODELSCOPE_MODEL", chat_model)
    upstream["java_payloads"]["internal/ai/knowledge/manifest"] = {"versions": [entry()], "truncated": False}
    upstream["completions"] = [completion("", tool_calls=[tool_call("search_knowledge", {"query": "退款是否需审核"})]),
        completion("已支付且未发货可申请退款，实际退款需要管理员审核。[1]")]
    with TestClient(main.app) as client:
        response = client.post("/chat", json={"message": "退款是否需审核"})
    assert response.status_code == 200
    assert response.json()["sources"][0]["chunkId"] == "doc-7-v2-c1"
    assert response.json()["sources"][0]["pageStart"] == 2
    request = upstream["embedding_requests"][0]
    assert str(request.url) == "http://embedding.test/v1/embeddings"
    assert request.headers["authorization"] == "Bearer test-embedding-key"
    assert json.loads(request.content)["model"] == "text-embedding-v4"
    assert json.loads(upstream["requests"][0].content)["model"] == chat_model
    assert "test-embedding-key" not in response.text and "test-knowledge-token" not in response.text
    tool_result = json.loads(upstream["requests"][-1].content)["messages"][-1]["content"]
    assert "管理员审核" in tool_result and "旧规则" not in tool_result


def test_stream_emits_knowledge_sources_before_answer(indexed, upstream):
    upstream["java_payloads"]["internal/ai/knowledge/manifest"] = {"versions": [entry()], "truncated": False}
    call = tool_call("search_knowledge", {"query": "退款规则"})
    upstream["stream_plans"] = [
        {"chunks": [{"tool_calls": [{"index": 0, **call}]}], "finish_reason": "tool_calls"},
        {"chunks": [{"content": "退款需要审核。[1]"}]},
    ]
    with TestClient(main.app) as client:
        response = client.post("/chat/stream", json={"message": "退款规则是什么"})
    events = sse_events(response)
    assert events[0] == ("status", {"message": "正在检索商城规则…"})
    assert events[1][0] == "sources" and events[1][1]["kind"] == "knowledge"
    assert events[1][1]["knowledge"][0]["reference"] == 1
    assert events[-1] == ("done", {"status": "success"})


def test_embedding_failure_returns_rule_unavailability_not_fake_rules(indexed, upstream):
    upstream["java_payloads"]["internal/ai/knowledge/manifest"] = {"versions": [entry()], "truncated": False}
    upstream["embedding_status"] = 503
    upstream["completions"] = [completion("", tool_calls=[tool_call("search_knowledge", {"query": "退款规则"})]),
        completion("商城规则暂时无法检索，请稍后重试。")]
    with TestClient(main.app) as client:
        response = client.post("/chat", json={"message": "退款规则"})
    assert "sources" not in response.json()
    tool_result = json.loads(json.loads(upstream["requests"][-1].content)["messages"][-1]["content"])
    assert tool_result["ok"] is False and tool_result["code"] == "KNOWLEDGE_UNAVAILABLE"
