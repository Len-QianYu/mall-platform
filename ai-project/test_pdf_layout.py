import base64
import json
import shutil
from pathlib import Path

import httpx
import pymupdf
import pytest
from fastapi import HTTPException
from retrieval import pdf_layout
from retrieval.knowledge import KnowledgeSettings, ParseRequest, parse_document


def settings(**kwargs):
    return KnowledgeSettings(_env_file=None, knowledge_ocr_enabled=False,
        knowledge_vision_enabled=False, **kwargs)


def parse(doc, config=None, **kwargs):
    fields = ParseRequest(documentId=17, version=3, fileType="PDF",
        content=base64.b64encode(doc.tobytes()).decode(), **kwargs)
    return parse_document(fields, config or settings())


def table_page(doc, rows=6):
    page = doc.new_page(width=600, height=800)
    page.insert_text((50, 80), "Product specifications", fontsize=18)
    for x in (50, 230, 410):
        page.draw_line((x, 120), (x, 120 + rows*35))
    for i in range(rows+1):
        page.draw_line((50, 120+i*35), (410, 120+i*35))
    for i in range(rows):
        values = ["Product", "Price (CNY)"] if i == 0 else [f"Product-{i}", str(20+i)]
        for j, value in enumerate(values):
            page.insert_text((60+j*180, 143+i*35), value, fontsize=11)
    return page


def test_table_rows_repeat_headers_and_preserve_structured_cells_and_crop():
    with pymupdf.open() as doc:
        table_page(doc, 16)
        result = parse(doc, chunkSize=200, chunkOverlap=40)
        analysis = json.loads(result["analysisJson"])
        table = next(b for b in analysis["blocks"] if b["type"] == "table")
        assert table["headers"] == ["Product", "Price (CNY)"]
        assert len(table["rows"]) == 15
        chunks = [c for c in result["chunks"] if json.loads(c["metadataJson"])["chunkType"] == "table"]
        assert len(chunks) > 1
        assert all("Product" in c["text"] and "Price (CNY)" in c["text"] for c in chunks)
        for i in range(1, 16):
            assert any(f"Product-{i}" in c["text"] for c in chunks)
        coordinates = json.loads(chunks[0]["metadataJson"])["regions"][0]
        png = pdf_layout.render_region(doc.tobytes(), coordinates["page"], coordinates["bbox"])
        assert png.startswith(b'\x89PNG\r\n\x1a\n')


def test_repeated_margins_are_auditable_but_body_is_retained():
    with pymupdf.open() as doc:
        for i in range(3):
            page = doc.new_page(width=600, height=800)
            page.insert_text((50, 35), "Repeated company header")
            page.insert_text((50, 140), f"Unique body on page {i+1}")
            page.insert_text((270, 775), f"Page {i+1}")
        result = parse(doc)
        analysis = json.loads(result["analysisJson"])
        assert len(analysis["removedNoise"]) == 6
        assert all("header" not in c["text"] and not c["text"].startswith("Page ") for c in result["chunks"])
        assert "Repeated company header" in result["text"]
        assert {c["pageStart"] for c in result["chunks"]} == {1, 2, 3}


def image_pdf():
    with pymupdf.open() as source:
        page = source.new_page(width=600, height=300)
        page.insert_text((30, 120), "Refunds need approval", fontsize=32)
        png = page.get_pixmap(matrix=pymupdf.Matrix(2, 2)).tobytes("png")
    doc = pymupdf.open()
    page = doc.new_page(width=600, height=400)
    page.insert_image(pymupdf.Rect(20, 30, 580, 310), stream=png)
    return doc


def test_continued_tables_keep_one_parent_and_real_row_pages():
    with pymupdf.open() as doc:
        table_page(doc, 16)
        table_page(doc, 6)
        result = parse(doc, chunkSize=300)
    analysis = json.loads(result["analysisJson"])
    assert len(analysis["tableGroups"]) == 1
    group = analysis["tableGroups"][0]
    assert len(group["rows"]) == 20
    assert group["rowSources"] == [1] * 15 + [2] * 5
    metadata = [json.loads(c["metadataJson"]) for c in result["chunks"] if '"table"' in c["metadataJson"]]
    assert {m["parentId"] for m in metadata} == {group["id"]}
    assert any(m["rowStart"] >= 15 for m in metadata)


def test_unconfigured_images_are_not_silently_indexed_as_understood():
    with image_pdf() as doc:
        with pytest.raises(HTTPException) as error:
            parse(doc)
        assert "OCR" in error.value.detail


def test_vision_preserves_graph_and_chart_data_but_excludes_estimated_facts(monkeypatch):
    calls = []
    response = {"kind": "chart", "readable": True, "description": "Visible comparison of two categories.",
        "facts": [{"label": "Confirmed value", "value": 42, "unit": "CNY", "evidence": "visible_label"},
                  {"label": "Estimated value", "value": 37, "unit": "CNY", "evidence": "estimate"}],
        "nodes": [], "edges": [], "warnings": []}
    def model(url, **kwargs):
        calls.append(kwargs)
        return httpx.Response(200, json={"choices": [{"message": {"content": json.dumps(response)}}]},
                              request=httpx.Request("POST", url))
    monkeypatch.setattr(pdf_layout.httpx, "post", model)
    config = KnowledgeSettings(_env_file=None, knowledge_ocr_enabled=False,
        knowledge_vision_enabled=True, knowledge_vision_api_key="fake-key",
        knowledge_vision_base_url="https://vision.test/v1", knowledge_vision_model="vision-test")
    with image_pdf() as doc:
        result = parse(doc, config)
    text = "\n".join(c["text"] for c in result["chunks"])
    assert "Confirmed value" in text and "42" in text
    assert "Estimated value" not in text
    analysis = json.loads(result["analysisJson"])
    assert analysis["blocks"][0]["understanding"]["facts"][1]["evidence"] == "estimate"
    assert any("估计" in warning for warning in analysis["warnings"])
    assert "fake-key" not in result["analysisJson"]
    assert calls[0]["follow_redirects"] is False
    assert "image_url" in str(calls[0]["json"])


def test_real_local_ocr_recognizes_scanned_text_when_tesseract_is_installed():
    command = shutil.which("tesseract") or "C:/Program Files/Tesseract-OCR/tesseract.exe"
    if not Path(command).is_file():
        pytest.skip("Local Tesseract is not installed")
    config = KnowledgeSettings(_env_file=None, knowledge_ocr_enabled=True, knowledge_ocr_languages="eng",
        knowledge_ocr_command=command, knowledge_vision_enabled=False)
    with image_pdf() as doc:
        result = parse(doc, config)
    assert "approval" in " ".join(c["text"] for c in result["chunks"]).lower()
    assert json.loads(result["analysisJson"])["blocks"][0]["ocrWords"]


def test_existing_credentials_are_not_forwarded_to_a_different_vision_service(monkeypatch):
    def forbidden(*args, **kwargs):
        raise AssertionError("Existing provider credentials must not leave their configured service")
    monkeypatch.setattr(pdf_layout.httpx, "post", forbidden)
    config = KnowledgeSettings(_env_file=None, knowledge_vision_enabled=True,
        knowledge_vision_base_url="https://another-service.test/v1", modelscope_api_key="existing-secret",
        knowledge_vision_api_key="", knowledge_vision_model="another-model")
    import time
    result, warnings = pdf_layout.understand(b"image", "", config, time.monotonic()+10)
    assert result is None
    assert warnings and "existing-secret" not in str(warnings)


@pytest.mark.parametrize("bbox", [[0, 0, 2, 1], [0.8, 0, 0.2, 1], [float('nan'), 0, 1, 1]])
def test_invalid_region_coordinates_are_rejected(bbox):
    with pymupdf.open() as doc:
        doc.new_page()
        with pytest.raises(HTTPException):
            pdf_layout.render_region(doc.tobytes(), 1, bbox)
