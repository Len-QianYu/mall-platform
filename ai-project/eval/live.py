"""Owned live fixtures: isolate corpus configuration and reset only the seeded orders."""
import asyncio
import hashlib
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def load_bindings(path):
    data = json.loads(path.read_text(encoding="utf-8"))
    run = data.get("fixture_run_id", "")
    corpus = Path(data.get("corpus_dir", "")).resolve()
    if (not re.fullmatch(r"[a-f0-9]{32}", run) or data.get("collection_name") != "eval_" + run
            or not corpus.is_relative_to((ROOT / "eval/results").resolve())
            or not data.get("knowledge_indexed")):
        raise ValueError("Live mode requires indexed, owned evaluation fixtures")
    return data


def public_hash(data):
    # IDs and public facts are reproducibility evidence; passwords never enter the manifest.
    from clients.privacy import sanitize
    public = sanitize({key: data[key] for key in ("products", "orders", "knowledge")})
    return hashlib.sha256(json.dumps(public, ensure_ascii=False, sort_keys=True).encode()).hexdigest()


async def reset_orders(classpath_file, expected_run):
    api = ROOT.parent / "api"
    record = json.loads((api / "target/evaluation-fixtures.json").read_text(encoding="utf-8"))
    if record.get("fixture_run_id") != expected_run:
        raise ValueError("Fixture reset record does not match this evaluation")
    classpath = classpath_file.read_text(encoding="utf-8").strip() + ";" + str(api / "target/classes")
    process = await asyncio.create_subprocess_exec("java", "--class-path", classpath,
        "tools/EvaluationData.java", "reset", cwd=api,
        stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE)
    try:
        await asyncio.wait_for(process.communicate(), 30)
    except TimeoutError:
        process.kill()
        await process.wait()
        raise ValueError("Owned fixture reset timed out") from None
    if process.returncode:
        raise ValueError("Owned fixture reset failed; inspect helper locally")


async def refund_state(java_url, token, bindings, previous_timestamp):
    import httpx
    async with httpx.AsyncClient(base_url=java_url, timeout=20, trust_env=False) as client:
        response = await client.get(f"order/{bindings['orders']['paid']['id']}",
            headers={"authorization": f"Bearer {token}"})
    if response.status_code != 200 or response.json().get("status") is not True:
        raise ValueError("Cannot observe owned refund state")
    order = response.json()["payload"]["order"]
    timestamp = order.get("refundRequestedAt")
    return {"refund_requested": timestamp is not None, "refund_requested_at": timestamp,
        "refund_timestamp_stable": previous_timestamp is None or timestamp == previous_timestamp,
        "order_status": order["status"], "evidence": "java_order_state_not_sql_write_count"}
