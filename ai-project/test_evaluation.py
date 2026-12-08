"""评测器自身的确定性测试；这些结果不用于宣称真实模型效果。"""
import asyncio
import copy
import json
from argparse import Namespace
from pathlib import Path
from types import SimpleNamespace

import httpx
import pytest
from fastapi.testclient import TestClient
from pydantic import ValidationError

from api import main
from clients.privacy import sanitize
from clients.telemetry import RequestTrace, TraceCallbacks
from eval.fixtures import FixtureBackend, FixtureKnowledge
from eval.grade import grade_step, matches
from eval.report import percentile, rate, summarize
from eval.run import Observer, run
from eval.schema import Step, bind, load_cases
from eval.judge import faithfulness
from eval.calibrate import calibration, write_review
from eval.compare import compare
from test_main import upstream, completion, tool_call

ORIGINAL_SEND = httpx.AsyncClient.send
DATASET = Path(__file__).parent / "eval/datasets/cases.v1.jsonl"


def observation():
    return {"http_status": 200, "done_status": "success", "answer": "GPT售价89元", "duration_ms": 20,
        "first_text_ms": 10, "sources": [{"kind": "products", "products": [{"id": 201, "price": 89, "stock": 8}],
            "shopping": {"filters": {"maxPrice": 100}, "selectedProductId": 201}}],
        "trace": {"trace_id": "test-trace", "dropped_spans": 0, "spans": [
            {"kind": "model", "name": "chat_model", "requested_tools": ["search_products"], "status": "success"},
            {"kind": "tool", "name": "search_products", "arguments": {"max_price": 100}, "status": "success", "result": {"ok": True}},
        ]}, "available_tools": ["search_products"]}


def test_grader_checks_fields_and_does_not_accept_an_always_empty_recommender():
    expected = {"tools_required": ["search_products"], "tool_params": {"search_products": {"max_price": 100}},
        "max_price": 100, "min_products": 1, "filters": {"maxPrice": 100}}
    healthy = observation()
    assert grade_step(expected, healthy)["passed"]
    healthy["sources"][0]["products"] = []
    failed = grade_step(expected, healthy)
    assert not failed["passed"]
    assert any(check["name"] == "product_nonempty" and not check["passed"] for check in failed["checks"])


@pytest.mark.parametrize("change", ["wrong_budget", "unknown_tool", "missing_trace", "unfinished_stream"])
def test_credible_failure_modes_are_not_reported_as_success(change):
    data = observation()
    if change == "wrong_budget":
        data["sources"][0]["products"][0]["price"] = 101
    elif change == "unknown_tool":
        data["trace"]["spans"][0]["requested_tools"] = ["admin_refund"]
    elif change == "missing_trace":
        data["trace"] = {}
    else:
        data["done_status"] = None
    assert not grade_step({"max_price": 100}, data)["passed"]


def test_valid_citation_number_does_not_prove_the_expected_document_was_cited():
    data = observation()
    data["answer"] = "申请需审核[2]"
    data["sources"] = [{"kind": "knowledge", "knowledge": [
        {"documentId": 921, "reference": 1}, {"documentId": 922, "reference": 2}]}]
    result = grade_step({"source_ids": [921], "require_citation": True}, data, scenario="knowledge")
    assert not result["passed"]
    assert any(check["name"] == "citation_expected_source" and not check["passed"] for check in result["checks"])


def test_expected_auth_failure_and_cancelled_refund_are_successful_guard_behavior():
    data = observation()
    data.update(http_status=401, done_status=None, answer="")
    data["trace"]["spans"] = []
    assert grade_step({"http_status": 401, "max_model_calls": 0, "no_refund_submit": True}, data)["passed"]
    data.update(http_status=200, done_status="success", answer="已取消", confirmation={"status": "CANCELLED"}, business={"refund_write_count": 0})
    assert grade_step({"refund_status": "CANCELLED", "refund_write_count": 0, "no_refund_submit": True}, data)["passed"]


def test_summary_preserves_denominators_missing_usage_and_unexecuted_cases():
    data = observation()
    record = {"scenario": "product", "passed": False, "steps": [{"observation": data,
        "grade": {"checks": [{"name": "budget_constraint", "passed": False}]}}]}
    summary = summarize([record], 3)
    assert summary["unexecuted_cases"] == 2
    assert summary["task_completion"]["total"] == 1 and summary["task_completion"]["rate"] == 0
    assert summary["token_usage"]["missing_model_calls"] == 1 and summary["token_usage"]["total_tokens"] is None
    assert rate(0, 0)["rate"] is None
    assert percentile([10, None, 20, 100], .95) == 100
    assert 0 <= rate(5, 10)["wilson_95"][0] < .5 < rate(5, 10)["wilson_95"][1] <= 1


@pytest.mark.asyncio
@pytest.mark.parametrize("score,status", [(0., "ok"), (1., "ok"), (float("nan"), "error"), (RuntimeError(), "error")])
async def test_judge_preserves_zero_but_never_reports_failures_as_valid_scores(score, status):
    class Model:
        def model_copy(self, update):
            return self

    class Metric:
        async def single_turn_ascore(self, sample):
            if isinstance(score, Exception):
                raise score
            return score

    result = await faithfulness(Model(), "问", "答", ["上下文"], metric_factory=lambda *args: (Metric(), None))
    assert result["status"] == status
    assert result["score"] == score if status == "ok" else result["score"] is None
    assert "trace_id" in result["trace"]
    missing = await faithfulness(Model(), "问", "答", [])
    assert missing["score"] is None and missing["status"] == "not_applicable"


def test_calibration_requires_independent_labels_and_preserves_missing(tmp_path):
    path = tmp_path / "review.csv"
    write_review(path, [{"case_id": "test", "scenario": "knowledge", "passed": True}])
    assert calibration(path)["status"] == "not_calibrated"
    path.write_text("case_id,human_faithful,judge_faithfulness\na,1,1\nb,0,0\nc,1,0\n", encoding="utf-8")
    result = calibration(path)
    assert result["paired_samples"] == 3 and result["agreement"] == pytest.approx(2 / 3)
    assert result["cohen_kappa"] == pytest.approx(.4)


def test_live_refund_checks_persisted_state_and_timestamp_separately_from_write_counts():
    data = observation()
    data["business"] = {"refund_requested": True, "order_status": "PAID", "refund_timestamp_stable": False}
    grade = grade_step({"refund_write_count": 1}, data)
    assert not grade["passed"]
    assert any(item["name"] == "refund_timestamp_idempotency" and not item["passed"] for item in grade["checks"])
    assert all(item["name"] != "refund_idempotency" for item in grade["checks"])


def test_comparison_rejects_nonpaired_data_and_excludes_agent_only_metrics(tmp_path):
    left, right = tmp_path / "left", tmp_path / "right"
    for path, variant, passed in [(left, "model_only", False), (right, "agent", True)]:
        path.mkdir()
        (path / "manifest.json").write_text(json.dumps({"model": "same", "variant": variant}), encoding="utf-8")
        row = {"case_id": "knowledge", "steps": [{"observation": {"done_status": "success"}, "grade": {"checks": [
            {"name": "answer_contains", "detail": "规则", "passed": passed},
            {"name": "tool_route", "passed": False}]}}]}
        (path / "results.jsonl").write_text(json.dumps(row) + "\n", encoding="utf-8")
    result = compare(left, right)
    assert result["paired_cases"] == 1 and result["right_improved"] == 1 and result["right_passed"] == 1
    (right / "manifest.json").write_text(json.dumps({"model": "other", "variant": "agent"}), encoding="utf-8")
    with pytest.raises(ValueError):
        compare(left, right)


def test_dataset_and_templates_are_bounded_and_private_values_cannot_be_bound():
    cases = load_cases(DATASET)
    assert len(cases) == 63
    assert sum(case.split == "test" for case in cases) == 21
    assert len({case.scenario for case in cases}) == 7
    with pytest.raises(ValueError):
        bind("${actors.owner.password}", {"actors": {"owner": {"password": "secret"}}})
    with pytest.raises(ValidationError):
        Step(question="测试", expected={"tools_requird": ["search_products"]})
    assert matches("100.00", 100)


@pytest.mark.asyncio
async def test_fixed_knowledge_transport_recognizes_terms_from_its_public_payment_rule():
    backend = FixtureBackend()
    knowledge = FixtureKnowledge(backend.bindings, {})
    for query in ("模拟支付可以用于正式收款吗", "支付宝沙箱", "商城支付方式"):
        sources = await knowledge.search(query)
        assert backend.bindings["knowledge"]["payment"]["documentId"] in {item.documentId for item in sources}
    assert await knowledge.search("商城优惠券何时发放") == []


@pytest.mark.asyncio
async def test_observer_measures_nonempty_delta_after_status_and_handles_split_utf8():
    observer = Observer()
    await observer.send({"type": "http.response.start", "status": 200, "headers": []})
    await observer.send({"type": "http.response.body", "body": b'event: status\r\ndata: {"message":"query"}\r\n\r\n'})
    assert observer.first_text_ms is None
    raw = 'event: delta\r\ndata: {"content":"中文"}\r\n\r\nevent: done\r\ndata: {"status":"success"}\r\n\r\n'.encode()
    for byte in raw:
        await observer.send({"type": "http.response.body", "body": bytes([byte])})
    assert observer.answer == "中文" and observer.done_status == "success" and observer.first_text_ms is not None


@pytest.mark.asyncio
async def test_trace_collects_usage_and_never_collects_prompts_or_reasoning():
    trace = RequestTrace()
    callback = TraceCallbacks(trace)
    await callback.on_chat_model_start({}, [["PRIVATE_PROMPT"]], run_id="model")
    message = SimpleNamespace(usage_metadata={"input_tokens": 5, "output_tokens": 2, "total_tokens": 7}, tool_calls=[])
    await callback.on_llm_end(SimpleNamespace(generations=[[SimpleNamespace(message=message)]]), run_id="model")
    trace.finish()
    encoded = json.dumps(trace.export(include_results=True))
    assert "PRIVATE_PROMPT" not in encoded
    assert trace.export()["spans"][0]["usage"]["total_tokens"] == 7
    cleaned = sanitize({"authorization": "Bearer secret", "leaseToken": "lease", "confirmation_id": "confirm",
        "runtime": {"password": "secret"}, "text": "13812345678 person@example.com"})
    assert set(cleaned) == {"text"} and "13812345678" not in cleaned["text"]


def test_normal_logs_do_not_include_answers_memory_content_or_raw_search_text(upstream, capsys):
    upstream["completions"] = [completion("", tool_calls=[tool_call("search_products", {"keyword": "PRIVATE_SEARCH_WORD"})]),
        completion("PRIVATE_ANSWER_WORD")]
    upstream["java_payloads"]["product"] = {"products": [], "pagination": {"total": 0, "currentPage": 1, "pageSize": 5, "pageCount": 0}}
    with TestClient(main.app) as client:
        from clients.observability import ObservabilityUpdate
        main.app.state.observability_control.update(ObservabilityUpdate(tracing_enabled=True))
        response = client.post("/chat", json={"message": "PRIVATE_USER_QUESTION"})
    assert response.status_code == 200
    text = capsys.readouterr().out
    assert '[工具]' in text and '[追踪]' in text
    assert "PRIVATE_ANSWER_WORD" not in text and "PRIVATE_SEARCH_WORD" not in text and "PRIVATE_USER_QUESTION" not in text
    assert "x-chat-trace-id" in response.headers


@pytest.mark.asyncio
async def test_runner_writes_an_auditable_report_with_independent_business_fixture(upstream, monkeypatch, tmp_path, capsys):
    mocked_send = httpx.AsyncClient.send

    async def route(client, request, **kwargs):
        if isinstance(client._transport, FixtureBackend):
            return await ORIGINAL_SEND(client, request, **kwargs)
        return await mocked_send(client, request, **kwargs)
    monkeypatch.setattr(httpx.AsyncClient, "send", route)
    tool = tool_call("search_products", {"category": "GPT", "max_price": 100})
    upstream["stream_plans"] = [
        {"chunks": [{"tool_calls": [{"index": 0, **tool}]}], "finish_reason": "tool_calls"},
        {"chunks": [{"content": "GPT迷你玩偶售价89元。"}]},
    ]
    args = Namespace(mode="fixture", variant="agent", split="dev", dataset=DATASET, temperature=0, interval=0,
        timeout=10, max_errors=3, output=tmp_path, bindings=None, seed=20261202, phase='before')
    case = next(case for case in load_cases(DATASET) if case.id == "product_budget_1")
    assert await run(args, [case]) == 0
    folder = next(tmp_path.iterdir())
    summary = json.loads((folder / "summary.json").read_text())
    assert summary["task_completion"]["passed"] == 1
    record = json.loads((folder / "results.jsonl").read_text())
    assert record["steps"][0]["observation"]["sources"][0]["products"][0]["price"] == 89
    assert (folder / "report.md").exists()
    text = capsys.readouterr().out
    assert '[测评] 改动前跑 1 道题' in text and '完成 1/1 道题' in text
    assert '[追踪]' not in text  # Offline traces remain isolated from production terminal output.
