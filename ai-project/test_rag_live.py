"""显式开启的真实模型验证：使用临时 Chroma，不修改后台文档或发布用户草稿。"""

import os
import pytest
from fastapi.testclient import TestClient
from api.main import app
from retrieval.knowledge import KnowledgeSettings, IndexRequest, ParseRequest, index_document, parse_document
from retrieval.rag import KnowledgeRetriever, PublishedVersion
import base64


@pytest.mark.skipif(os.getenv("RAG_LIVE_TESTS") != "true", reason="Real model calls are opt-in")
def test_real_embedding_retrieval_and_customer_answer(tmp_path, monkeypatch):
    monkeypatch.setenv("CHROMA_PERSIST_DIR", str(tmp_path))
    monkeypatch.setenv("CHROMA_COLLECTION_NAME", "rag_live_smoke")
    text = "商城退款规则：已支付且尚未发货的订单可以提交退款申请。提交申请不代表退款成功，需管理员审核通过后执行退款。"
    parsed = parse_document(ParseRequest(documentId=9999, version=1, fileType="TXT",
        content=base64.b64encode(text.encode()).decode()))
    index_document(IndexRequest(documentId=9999, version=1, title="商城退款规则", source="项目退款流程",
        fileName="refund-smoke.txt", chunks=parsed["chunks"]), KnowledgeSettings())
    # Java 的有效版本筛选另由真实数据库回归验证；此处只测真实模型链路。
    async def manifest(self):
        v = PublishedVersion(documentId=9999, version=1, title="商城退款规则", source="项目退款流程",
            fileName="refund-smoke.txt", fileType="TXT", pageCount=None)
        return {(9999, 1): v}
    monkeypatch.setattr(KnowledgeRetriever, "manifest", manifest)
    with TestClient(app) as client:
        response = client.post("/chat", json={"message": "付款后还没有发货，可以退款吗？退款申请需要谁审核？"})
    assert response.status_code == 200, {"http_status": response.status_code}
    result = response.json()
    assert result.get("sources") and result["sources"][0]["documentId"] == 9999
    assert "审核" in result["reply"] and "[1]" in result["reply"]
