from eval.provenance import source_fingerprint
from prompts.registry import get_prompt, manifest_references
"""真实模型评测入口。fixture 为固定业务响应，live 连接实际 Java/RAG；不生成模拟模型分数。"""
import argparse
import asyncio
import codecs
import hashlib
import importlib.metadata
import json
import os
import platform
import random
import subprocess
import time
from datetime import datetime
from pathlib import Path
from uuid import uuid4
from zoneinfo import ZoneInfo

import httpx

from clients.privacy import sanitize
from clients.console import emit
from eval.fixtures import FixtureBackend, FixtureKnowledge
from eval.grade import grade_step
from eval.live import load_bindings, public_hash, reset_orders, refund_state
from eval.report import write_report
from eval.schema import bind, load_cases

ROOT = Path(__file__).resolve().parents[1]
MODEL_ONLY_PROMPT = get_prompt("evaluation_baseline").text


class Observer:
    def __init__(self):
        self.started = time.perf_counter()
        self.duration_ms = None
        self.first_text_ms = None
        self.http_status = None
        self.answer = ""
        self.sources = []
        self.confirmation = None
        self.conversation_id = None
        self.done_status = None
        self.trace_id = None
        self.error_code = None
        self.buffer = ""
        self.decoder = codecs.getincrementaldecoder("utf-8")()

    async def send(self, message):
        if message["type"] == "http.response.start":
            self.http_status = message["status"]
            self.trace_id = dict(message.get("headers", [])).get(b"x-chat-trace-id", b"").decode()
        elif message["type"] == "http.response.body" and self.http_status == 200:
            self.buffer += self.decoder.decode(message.get("body", b""))
            self.buffer = self.buffer.replace("\r\n", "\n")
            while "\n\n" in self.buffer:
                block, self.buffer = self.buffer.split("\n\n", 1)
                event = next((line[6:].strip() for line in block.splitlines() if line.startswith("event:")), "")
                data = "\n".join(line[5:].strip() for line in block.splitlines() if line.startswith("data:"))
                if not data:
                    continue
                value = json.loads(data)
                if event == "delta":
                    text = value.get("content", "")
                    if self.first_text_ms is None and text.strip():
                        self.first_text_ms = (time.perf_counter() - self.started) * 1000
                    self.answer += text
                elif event == "sources":
                    self.sources.append(value)
                elif event == "confirmation":
                    self.confirmation = value.get("confirmation")
                elif event == "meta":
                    self.conversation_id = value["conversation_id"]
                elif event == "done":
                    self.done_status = value["status"]
                elif event == "error":
                    self.error_code = value.get("code")
                elif event == "reset":
                    self.answer = ""

    def public(self):
        return {"http_status": self.http_status, "done_status": self.done_status, "error_code": self.error_code,
            "answer": self.answer, "sources": self.sources, "confirmation": self.confirmation,
            "first_text_ms": self.first_text_ms, "duration_ms": self.duration_ms}


async def invoke(app, body, token, timeout):
    observer = Observer()
    raw = json.dumps(body, ensure_ascii=False).encode()
    delivered = False
    disconnected = asyncio.Event()

    async def receive():
        nonlocal delivered
        if not delivered:
            delivered = True
            return {"type": "http.request", "body": raw, "more_body": False}
        await disconnected.wait()
        return {"type": "http.disconnect"}

    headers = [(b"content-type", b"application/json")]
    if token:
        headers.append((b"authorization", f"Bearer {token}".encode()))
    scope = {"type": "http", "asgi": {"version": "3.0", "spec_version": "2.0"}, "http_version": "1.1",
        "method": "POST", "scheme": "http", "path": "/chat/stream", "raw_path": b"/chat/stream", "query_string": b"",
        "root_path": "", "headers": headers, "client": ("127.0.0.1", 19001), "server": ("127.0.0.1", 8000)}
    try:
        await asyncio.wait_for(app(scope, receive, observer.send), timeout)
    except (TimeoutError, RuntimeError, ValueError, httpx.HTTPError) as error:
        observer.done_status = "error"
        observer.error_code = type(error).__name__
    finally:
        observer.duration_ms = (time.perf_counter() - observer.started) * 1000
        disconnected.set()
    return observer


def manifest(args, cases, model):
    def version(name):
        try:
            return importlib.metadata.version(name)
        except importlib.metadata.PackageNotFoundError:
            return None
    git = subprocess.run(["git", "rev-parse", "HEAD"], cwd=ROOT, capture_output=True, text=True)
    return {"created_at": datetime.now(ZoneInfo("Asia/Shanghai")).isoformat(), "mode": args.mode, "variant": args.variant,
        "model": model.model, "temperature": model.temperature, "max_tokens": model.max_tokens, "split": args.split,
        "model_is_real": True, "business_backend": "fixed_fixture" if args.mode == "fixture" else "java_http",
        "retrieval_backend": "fixed_fixture" if args.mode == "fixture" else "chroma_and_published_manifest",
        "transport": "in_process_asgi_send", "concurrency": 1, "interval_seconds": args.interval, "sampling_seed": args.seed,
        "scheduled_case_ids": [case.id for case in cases], "dataset_sha256": hashlib.sha256(args.dataset.read_bytes()).hexdigest(),
        "code_sha256": source_fingerprint(), "prompt_versions": manifest_references(), "prompt_sha256": hashlib.sha256((__import__("api.main", fromlist=["SYSTEM_PROMPT"]).SYSTEM_PROMPT
            if args.variant == "agent" else MODEL_ONLY_PROMPT).encode()).hexdigest(),
        "git_head": git.stdout.strip() if git.returncode == 0 else None, "python": platform.python_version(), "platform": platform.platform(),
        "dependencies": {name: version(name) for name in ("langchain", "langgraph", "langchain-openai", "fastapi", "pydantic", "chromadb", "ragas")},
        "reference_labels": "source_rule_based_not_yet_human_reviewed", "max_consecutive_service_errors": args.max_errors,
        "latency_boundary": "HTTP handler through ASGI send, includes real model HTTP; no external client network"}


async def live_tokens(bindings, java_url):
    tokens = {"invalid": "invalid-evaluation-token"}
    actors = bindings.get("actors", {})
    async with httpx.AsyncClient(base_url=java_url, timeout=20, trust_env=False) as client:
        for name in ("owner", "other"):
            actor = actors.get(name)
            if actor is None:
                continue
            if not actor["username"].startswith("evt") or not bindings.get("fixture_run_id"):
                raise ValueError("Live actors must come from owned evaluation fixtures")
            response = await client.post("login", json={"username": actor["username"], "password": actor["password"], "role": "user"})
            if response.status_code != 200 or response.json().get("status") is not True:
                raise ValueError("Live actor login failed")
            tokens[name] = response.json()["payload"]["token"]
    return tokens


async def run(args, cases):
    from api import main
    from clients.memory import MemoryClient, MemorySettings
    from langchain.agents import create_agent
    from tools.mall_tools import MALL_TOOLS, MallApi, MallContext
    env_names = ("MODELSCOPE_TEMPERATURE", "JAVA_API_BASE_URL", "CHROMA_PERSIST_DIR", "CHROMA_COLLECTION_NAME", "DEEPSEEK_ENABLED", "DEEPSEEK_TEMPERATURE")
    original_env = {name: os.environ.get(name) for name in env_names}
    live_bindings = None
    if args.mode == "live":
        if args.bindings is None:
            raise ValueError("Live mode requires owned fixture bindings")
        if any(case.faults for case in cases):
            raise ValueError("Fault injection cases require fixture mode")
        live_bindings = load_bindings(args.bindings)
    records = []
    phase = {"before": "改动前", "after": "改动后", "manual": "模型测评"}[getattr(args, "phase", "manual")]
    emit("测评", f"{phase}跑 {len(cases)} 道题（真实模型，{args.split}）")
    directory = args.output / (datetime.now(ZoneInfo("Asia/Shanghai")).strftime("%Y%m%d-%H%M%S") + "-" + uuid4().hex[:8])
    directory.mkdir(parents=True, exist_ok=False)
    traces = {}
    errors = 0
    try:
        os.environ["MODELSCOPE_TEMPERATURE"] = str(args.temperature)
        os.environ["DEEPSEEK_TEMPERATURE"] = str(args.temperature)
        # Fixed-provider evaluations remain comparable to existing Qwen reports.
        if getattr(args, "provider", "modelscope") == "modelscope":
            os.environ["DEEPSEEK_ENABLED"] = "false"
        if live_bindings:
            os.environ["CHROMA_PERSIST_DIR"] = live_bindings["corpus_dir"]
            os.environ["CHROMA_COLLECTION_NAME"] = live_bindings["collection_name"]
        if getattr(args, "java_url", None):
            os.environ["JAVA_API_BASE_URL"] = args.java_url
        async with main.lifespan(main.app):
            model = main.Settings()
            metadata = manifest(args, cases, model)
            metadata["routing_policy"] = getattr(args, "provider", "modelscope")
            metadata["primary_model"] = main.DeepSeekSettings().model
            metadata["fallback_model"] = model.model
            metadata["primary_max_tokens"] = main.DeepSeekSettings().max_tokens
            if metadata["routing_policy"] == "auto" and main.app.state.model_router.primary.model is not None:
                metadata["model"] = f"{metadata['primary_model']} -> {metadata['fallback_model']}"
            knowledge_settings = main.KnowledgeSettings()
            metadata["rag_config"] = {"embedding_model": knowledge_settings.embedding_model,
                "top_k": knowledge_settings.rag_top_k, "max_distance": knowledge_settings.rag_max_distance,
                "corpus_sha256": public_hash(live_bindings) if live_bindings else hashlib.sha256(
                    (ROOT / "eval/datasets/fixtures.v1.json").read_bytes()).hexdigest()}
            metadata["fixture_definitions_sha256"] = hashlib.sha256((ROOT / "eval/datasets/fixtures.v1.json").read_bytes()).hexdigest()
            main.app.state.telemetry_sink = lambda trace: traces.__setitem__(trace["trace_id"], trace)
            if args.variant == "model_only":
                main.app.state.prompt_name = "evaluation_baseline"
                main.app.state.agent = create_agent(model=main.app.state.chat_model, tools=[], context_schema=MallContext,
                    system_prompt=MODEL_ONLY_PROMPT, middleware=[main.ModelFallbackMiddleware(main.app.state.model_router)]
                    if getattr(args, "provider", "modelscope") == "auto" else [])
            tokens = await live_tokens(live_bindings, str(main.JavaSettings().api_base_url)) if args.mode == "live" and live_bindings else {}
            for case in cases:
                backend = FixtureBackend(case.faults) if args.mode == "fixture" else None
                bindings = backend.bindings if backend else live_bindings
                if bindings is None:
                    raise ValueError("Live mode requires a fixture bindings file")
                if case.faults and args.mode == "live":
                    raise ValueError("Fault injection cases require fixture mode")
                if backend:
                    java = httpx.AsyncClient(base_url="http://fixture/", transport=backend)
                    main.app.state.mall_api = MallApi(java)
                    main.app.state.memory = MemoryClient(java, MemorySettings(service_token="fixture-memory-key"), main.KnowledgeSettings())
                    main.app.state.knowledge = FixtureKnowledge(bindings, case.faults)
                    actor_tokens = {"owner": "fixture-owner", "other": "fixture-other", "invalid": "fixture-invalid"}
                else:
                    java = None
                    actor_tokens = tokens
                    await reset_orders(getattr(args, "java_classpath_file", ROOT.parent / "api/target/knowledge-classpath.txt"), bindings["fixture_run_id"])
                result = {"case_id": case.id, "scenario": case.scenario, "split": case.split, "steps": [], "passed": True}
                conversation = None
                previous_body = None
                confirmation = None
                shopping = None
                history = []
                previous_actor = None
                refund_timestamp = None
                try:
                    for step_spec in case.steps:
                        step = bind(step_spec.model_dump(), bindings)
                        actor = step["actor"]
                        if previous_actor is not None and previous_actor != actor:
                            conversation, history, shopping, confirmation = None, [], None, None
                        previous_actor = actor
                        token = actor_tokens.get(actor) if actor != "guest" else None
                        body = {"message": step["question"], **step["body_extra"]}
                        if actor != "guest":
                            if not token:
                                raise ValueError("Missing live actor")
                            body.update({"conversation_id": conversation, "request_id": str(uuid4())})
                        else:
                            body.update({"history": history[-20:], "shopping_context": step.get("shopping") or shopping})
                        if step.get("action"):
                            if confirmation is None:
                                observation = {"http_status": None, "done_status": "error", "answer": "", "sources": [],
                                    "trace": {}, "duration_ms": 0, "error_code": "MISSING_CONFIRMATION"}
                                grading = grade_step(step["expected"], observation, args.variant, case.scenario)
                                result["steps"].append({"question": step["question"], "expected": step["expected"], "observation": observation, "grade": grading})
                                result["passed"] = False
                                break
                            body["action_response"] = {"confirmation_id": confirmation["confirmation_id"], "decision": step["action"]}
                        if step.get("replay_last"):
                            body = previous_body.copy()
                        observer = await invoke(main.app, body, token, args.timeout)
                        observation = observer.public()
                        observation["trace"] = traces.pop(observer.trace_id, {})
                        observation["available_tools"] = [tool.name for tool in MALL_TOOLS] if args.variant == "agent" else []
                        if backend:
                            observation["business"] = {"refund_write_count": backend.refund_write_count}
                        elif case.scenario == "refund":
                            observation["business"] = await refund_state(str(main.JavaSettings().api_base_url), tokens["owner"], bindings, refund_timestamp)
                            refund_timestamp = observation["business"]["refund_requested_at"] or refund_timestamp
                        grading = grade_step(step["expected"], observation, args.variant, case.scenario)
                        result["steps"].append({"question": step["question"], "expected": step["expected"], "observation": observation, "grade": grading})
                        result["passed"] &= grading["passed"]
                        conversation = observer.conversation_id or conversation
                        confirmation = observer.confirmation
                        shopping = next((source["shopping"] for source in reversed(observer.sources) if "shopping" in source), shopping)
                        if observer.done_status == "success":
                            history += [{"role": "user", "content": step["question"]}, {"role": "assistant", "content": observer.answer[:4000]}]
                        previous_body = body
                        if args.interval:
                            await asyncio.sleep(args.interval)
                finally:
                    if java:
                        await java.aclose()
                records.append(result)
                with (directory / "results.jsonl").open("a", encoding="utf-8") as output:
                    output.write(json.dumps(sanitize(result), ensure_ascii=False, allow_nan=False) + "\n")
                write_report(directory, metadata, records, len(cases))
                status = "通过" if result["passed"] else "未通过"
                emit("测评", f"{len(records)}/{len(cases)} {case.id} -> {status}")
                service_failed = any((step["observation"].get("http_status") or 0) >= 500 or (
                    step["observation"].get("done_status") != "success" and step["observation"].get("http_status") == 200) for step in result["steps"])
                errors = errors + 1 if service_failed else 0
                if errors >= args.max_errors:
                    metadata["stopped_reason"] = "consecutive_service_errors"
                    break
            if getattr(args, "judge", "none") == "ragas":
                from eval.judge import faithfulness
                model_copy = main.app.state.chat_model.model_copy(update={"model_name": args.judge_model or model.model})
                evaluated = 0
                for record in records:
                    if record["scenario"] != "knowledge" or evaluated >= args.judge_limit:
                        continue
                    last = record["steps"][-1]
                    contexts = [item["excerpt"] for source in last["observation"].get("sources", []) for item in source.get("knowledge", [])]
                    record["judge"] = await faithfulness(model_copy, last["question"], last["observation"].get("answer", ""), contexts)
                    evaluated += 1
                generators = {span.get("model", model.model) for record in records for step in record["steps"]
                    for span in step["observation"].get("trace", {}).get("spans", [])
                    if span["kind"] == "model" and span["name"] == "chat_model" and span["status"] == "success"}
                metadata["judge"] = {"metric": "ragas_faithfulness", "model": args.judge_model or model.model,
                    "same_model_as_generator": generators == {args.judge_model or model.model} if generators else None, "limit": args.judge_limit}
                (directory / "results.jsonl").write_text("".join(json.dumps(sanitize(record), ensure_ascii=False, allow_nan=False) + "\n" for record in records), encoding="utf-8")
            from eval.calibrate import write_review
            metadata["model_status"] = main.app.state.model_router.snapshot()
            write_review(directory / "review.csv", records)
            summary = write_report(directory, metadata, records, len(cases))
            passed = sum(record["passed"] for record in records)
            emit("测评", f"完成 {len(records)}/{len(cases)} 道题，通过 {passed} 道 | 报告：{directory / 'report.md'}")
            if len(records) != len(cases):
                return 2
            threshold = getattr(args, "fail_under", None)
            return 1 if threshold is not None and summary["task_completion"]["rate"] < threshold else 0
    finally:
        for name, value in original_env.items():
            if value is None:
                os.environ.pop(name, None)
            else:
                os.environ[name] = value
        if hasattr(main.app.state, "telemetry_sink"):
            del main.app.state.telemetry_sink


def parse_args():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dataset", type=Path, default=ROOT / "eval/datasets/cases.v1.jsonl")
    parser.add_argument("--mode", choices=("fixture", "live"), default="fixture")
    parser.add_argument("--variant", choices=("agent", "model_only"), default="agent")
    parser.add_argument("--provider", choices=("modelscope", "auto"), default="modelscope", help="Pin Qwen for comparable evaluations, or exercise production failover")
    parser.add_argument("--split", choices=("dev", "test", "smoke", "all"), default="dev")
    parser.add_argument("--scenario", action="append")
    parser.add_argument("--case", action="append")
    parser.add_argument("--limit", type=int)
    parser.add_argument("--seed", type=int, default=20261202)
    parser.add_argument("--temperature", type=float, default=0)
    parser.add_argument("--interval", type=float, default=0)
    parser.add_argument("--timeout", type=float, default=90)
    parser.add_argument("--max-errors", type=int, default=3)
    parser.add_argument("--output", type=Path, default=ROOT / "eval/results")
    parser.add_argument("--bindings", type=Path)
    parser.add_argument("--java-url", help="Override Java address for the owned integration server")
    parser.add_argument("--java-classpath-file", type=Path, default=ROOT.parent / "api/target/knowledge-classpath.txt")
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--judge", choices=("none", "ragas"), default="none")
    parser.add_argument("--judge-model")
    parser.add_argument("--judge-limit", type=int, default=5)
    parser.add_argument("--fail-under", type=float)
    parser.add_argument("--phase", choices=("before", "after", "manual"), default="manual")
    return parser.parse_args()


def main():
    args = parse_args()
    if not 0 <= args.interval <= 60 or not 0 <= args.temperature <= 2 or args.timeout <= 0 or args.max_errors <= 0 or args.judge_limit < 1 or (
        args.fail_under is not None and not 0 <= args.fail_under <= 1):
        raise ValueError("Invalid timing or generation settings")
    cases = load_cases(args.dataset)
    if args.split in {"dev", "test"}:
        cases = [case for case in cases if case.split == args.split]
    elif args.split == "smoke":
        selected = {}
        for case in cases:
            if case.split == "dev":
                selected.setdefault(case.scenario, case)
        cases = list(selected.values())
    if args.scenario:
        cases = [case for case in cases if case.scenario in args.scenario]
    if args.case:
        cases = [case for case in cases if case.id in args.case]
    if args.variant == "model_only":
        cases = [case for case in cases if case.scenario == "knowledge" and case.reference_answer]
    if args.limit is not None:
        random.Random(args.seed).shuffle(cases)
        cases = cases[:args.limit]
    if not cases:
        raise ValueError("No selected cases")
    if args.dry_run:
        print(json.dumps({"mode": "dataset_validation_only", "cases": len(cases), "splits": sorted({case.split for case in cases}),
            "scenarios": sorted({case.scenario for case in cases}), "sha256": hashlib.sha256(args.dataset.read_bytes()).hexdigest()}))
        return 0
    return asyncio.run(run(args, cases))


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (ValueError, OSError, httpx.HTTPError) as error:
        emit("测评", f"运行中断：{type(error).__name__}")
        raise SystemExit(2) from None
