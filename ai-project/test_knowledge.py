import base64
from io import BytesIO

import pytest
from fastapi import FastAPI, HTTPException
from fastapi.testclient import TestClient
from pypdf import PdfWriter
from pypdf.generic import DecodedStreamObject, DictionaryObject, NameObject
from retrieval import knowledge as module


def fields(content, kind="TXT", **kwargs):
    return module.ParseRequest(documentId=7, version=2, fileType=kind,
        content=base64.b64encode(content).decode(), **kwargs)


def pdf_bytes(texts, password=None):
    writer = PdfWriter()
    for text in texts:
        page = writer.add_blank_page(width=600, height=800)
        font = DictionaryObject({NameObject("/Type"): NameObject("/Font"),
            NameObject("/Subtype"): NameObject("/Type1"), NameObject("/BaseFont"): NameObject("/Helvetica")})
        page[NameObject("/Resources")] = DictionaryObject({NameObject("/Font"): DictionaryObject({NameObject("/F1"): writer._add_object(font)})})
        stream = DecodedStreamObject()
        stream.set_data(f"BT /F1 12 Tf 50 700 Td ({text}) Tj ET".encode())
        page[NameObject("/Contents")] = writer._add_object(stream)
    if password:
        writer.encrypt(password)
    result = BytesIO(); writer.write(result); return result.getvalue()


def test_txt_preserves_offsets_and_full_content_with_overlap():
    original = "\ufeff退款申请\r\n\r\n" + "已支付且未发货的订单可以提交申请，实际退款需管理员审核。" * 40
    result = module.parse_document(fields(original.encode(), chunkSize=300, chunkOverlap=60))
    assert result["pageCount"] is None
    normalized = original.removeprefix("\ufeff").replace("\r\n", "\n")
    assert result["text"] == normalized
    covered = set()
    for chunk in result["chunks"]:
        assert chunk["text"] == normalized[chunk["charStart"]:chunk["charEnd"]]
        assert chunk["pageStart"] is None
        covered.update(range(chunk["charStart"], chunk["charEnd"]))
    assert all(index in covered for index, char in enumerate(normalized) if not char.isspace())
    assert result["chunks"] == module.parse_document(fields(original.encode(), chunkSize=300, chunkOverlap=60))["chunks"]


def test_real_two_page_pdf_has_correct_source_pages():
    result = module.parse_document(fields(pdf_bytes(["Unpaid orders expire after 15 minutes.", "Refund requests require administrator approval."]), "PDF"))
    assert result["pageCount"] == 2
    assert [chunk["pageStart"] for chunk in result["chunks"]] == [1, 2]
    assert "15 minutes" in result["chunks"][0]["text"]
    assert "approval" in result["chunks"][1]["text"]


@pytest.mark.parametrize("content,kind,message", [
    (b"\xff", "TXT", "UTF-8"), (b"hello\x00", "TXT", "二进制"), (b" ", "TXT", "为空"),
    (b"%PDF-broken", "PDF", "损坏"), (pdf_bytes([""]), "PDF", "OCR"),
    (pdf_bytes(["secret"], "password"), "PDF", "加密"),
])
def test_rejects_invalid_documents(content, kind, message):
    with pytest.raises(HTTPException) as error:
        module.parse_document(fields(content, kind))
    assert error.value.status_code == 400
    assert message in error.value.detail


def test_internal_api_requires_shared_token(monkeypatch):
    monkeypatch.setenv("KNOWLEDGE_SERVICE_TOKEN", "test-internal-key")
    app = FastAPI(); app.include_router(module.router)
    with TestClient(app) as client:
        data = fields(b"Payment rules").model_dump()
        for headers in ({}, {"X-Knowledge-Token": "wrong"}):
            assert client.post("/internal/knowledge/parse", json=data, headers=headers).status_code == 403
        assert client.post("/internal/knowledge/parse", json=data,
            headers={"X-Knowledge-Token": "test-internal-key"}).status_code == 200


def test_unconfigured_embedding_does_not_pretend_to_publish():
    parsed = module.parse_document(fields(b"Payment rules"))
    data = module.IndexRequest(documentId=7, version=2, title="Payment", source="Store", fileName="rules.txt", chunks=parsed["chunks"])
    settings = module.KnowledgeSettings(_env_file=None, embedding_model="", embedding_base_url="", embedding_api_key="")
    with pytest.raises(HTTPException) as error:
        module.index_document(data, settings)
    assert error.value.status_code == 503
    assert "草稿已保留" in error.value.detail


def test_real_chroma_index_is_idempotent_and_keeps_versions_separate(tmp_path, monkeypatch):
    import chromadb
    import langchain_openai
    class FakeEmbeddings:
        def __init__(self, **kwargs): pass
        def embed_documents(self, texts): return [[1.0, float(len(text))] for text in texts]
    monkeypatch.setattr(langchain_openai, "OpenAIEmbeddings", FakeEmbeddings)
    settings = module.KnowledgeSettings(_env_file=None, chroma_persist_dir=str(tmp_path), chroma_collection_name="knowledge_test",
        embedding_model="test-model", embedding_base_url="http://embedding.test/v1", embedding_api_key="fake")
    parsed = module.parse_document(fields(b"Refunds need approval"))
    data = module.IndexRequest(documentId=7, version=2, title="Refund", source="Store", fileName="refund.txt", chunks=parsed["chunks"])
    module.index_document(data, settings); module.index_document(data, settings)
    collection = chromadb.PersistentClient(path=str(tmp_path)).get_collection("knowledge_test", embedding_function=None)
    assert collection.count() == 1
    assert collection.get()["metadatas"][0]["version"] == 2
    collection.add(ids=["doc-7-v2-c99", "doc-7-v1-c1"], documents=["old draft fragment", "historical published fragment"],
        embeddings=[[1.0, 1.0], [1.0, 2.0]], metadatas=[{"document_id": 7, "version": 2}, {"document_id": 7, "version": 1}])
    module.index_document(data, settings)
    assert set(collection.get()["ids"]) == {"doc-7-v2-c1", "doc-7-v1-c1"}
    settings.embedding_model = "different-model"
    with pytest.raises(HTTPException) as error: module.index_document(data, settings)
    assert error.value.status_code == 400
