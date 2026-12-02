import json
import math
from collections import defaultdict
from datetime import datetime
from pathlib import Path
from zoneinfo import ZoneInfo

from clients.privacy import sanitize


def percentile(values, probability):
    values = sorted(value for value in values if value is not None)
    return values[max(0, math.ceil(len(values) * probability) - 1)] if values else None


def rate(passed, total):
    if not total:
        return {"passed": passed, "total": 0, "rate": None, "wilson_95": None}
    probability, z = passed / total, 1.96
    denominator = 1 + z * z / total
    center = (probability + z * z / (2 * total)) / denominator
    radius = z * math.sqrt(probability * (1 - probability) / total + z * z / (4 * total * total)) / denominator
    return {"passed": passed, "total": total, "rate": probability, "wilson_95": [max(0, center - radius), min(1, center + radius)]}


def summarize(records, scheduled):
    checks, scenarios = defaultdict(list), defaultdict(list)
    durations, first_text, model_durations, action_durations = [], [], [], []
    model_calls, missing_usage, known_tokens, tool_success, tool_total = 0, 0, 0, 0, 0
    scores, judge_statuses = [], defaultdict(int)
    for record in records:
        scenarios[record["scenario"]].append(record["passed"])
        judge = record.get("judge", {"status": "not_run"})
        judge_statuses[judge["status"]] += 1
        if judge["status"] == "ok":
            scores.append(judge["score"])
        for step in record["steps"]:
            for check in step["grade"]["checks"]:
                checks[check["name"]].append(check["passed"])
            duration = step["observation"].get("duration_ms")
            durations.append(duration)
            first_text.append(step["observation"].get("first_text_ms"))
            spans = step["observation"].get("trace", {}).get("spans", [])
            models = [span for span in spans if span["kind"] == "model"]
            (model_durations if models else action_durations).append(duration)
            for model in models:
                model_calls += 1
                value = model.get("usage", {}).get("total_tokens")
                if value is None:
                    missing_usage += 1
                else:
                    known_tokens += value
            for span in spans:
                if span["kind"] == "tool":
                    tool_total += 1
                    tool_success += span["status"] == "success"
    latency = lambda values: {"samples": sum(value is not None for value in values), "p50_ms": percentile(values, .5), "p95_ms": percentile(values, .95)}
    return {"scheduled_cases": scheduled, "executed_cases": len(records), "unexecuted_cases": scheduled - len(records),
        "task_completion": rate(sum(record["passed"] for record in records), len(records)),
        "criteria": {name: rate(sum(values), len(values)) for name, values in checks.items()},
        "scenarios": {name: rate(sum(values), len(values)) for name, values in scenarios.items()},
        "latency_all_executed_steps": latency(durations), "first_answer_text": latency(first_text),
        "model_steps_latency": latency(model_durations), "action_steps_latency": latency(action_durations),
        "model_calls": model_calls, "tool_execution": rate(tool_success, tool_total),
        "token_usage": {"known_total_tokens": known_tokens, "missing_model_calls": missing_usage,
            "total_tokens": known_tokens if missing_usage == 0 else None},
        "cost": {"measured": False}, "judge_semantic_quality": {"metric": "ragas_faithfulness",
            "mean": sum(scores) / len(scores) if scores else None, "scored_samples": len(scores), "statuses": dict(judge_statuses),
            "human_calibration": "not_completed"}}


def write_report(directory: Path, manifest, records, scheduled):
    summary = summarize(records, scheduled)
    directory.mkdir(parents=True, exist_ok=True)
    (directory / "manifest.json").write_text(json.dumps(sanitize(manifest), ensure_ascii=False, indent=2), encoding="utf-8")
    (directory / "summary.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
    lines = ["# 智能客服评测报告", "", f"- 运行模式：`{manifest['mode']}`；变体：`{manifest['variant']}`",
        f"- 模型：`{manifest['model']}`；采样温度：{manifest['temperature']}",
        f"- 数据集 SHA-256：`{manifest['dataset_sha256']}`；划分：{manifest['split']}",
        f"- 已执行/计划样本：{len(records)}/{scheduled}；未执行：{summary['unexecuted_cases']}",
        "- TTFT 从首个非空 delta 文本测量，排除 status/meta；延迟包含已执行失败请求，未输出文本的样本不计入 TTFT。",
        "- fixture 模式使用真实模型与固定 Java/检索响应，不能用于证明真实数据库或向量检索质量。",
        "- 工具路由符合率不等于独立意图分类准确率；关键词/字段检查不等于完整语义正确性。",
        "- 未取得模型用量时不填零；费用未测量。参考规则来自仓库业务约定，仍需人工抽查。", "",
        "| 指标 | 通过 | 分母 | 比例 |", "|---|---:|---:|---:|"]
    for name, value in {"task_completion": summary["task_completion"], **summary["criteria"]}.items():
        ratio = f"{value['rate']:.1%}" if value["rate"] is not None else "N/A"
        lines.append(f"| {name} | {value['passed']} | {value['total']} | {ratio} |")
    lines += ["", "## 按场景汇总", "", "| 场景 | 通过 | 样本 | 比例 |", "|---|---:|---:|---:|"]
    for name, value in summary["scenarios"].items():
        lines.append(f"| {name} | {value['passed']} | {value['total']} | {value['rate']:.1%} |")
    lines += ["", "## 延迟与用量", "", "```json", json.dumps({key: summary[key] for key in (
        "first_answer_text", "model_steps_latency", "action_steps_latency", "token_usage", "judge_semantic_quality")}, ensure_ascii=False, indent=2), "```",
        "", "## 失败样本与人工抽查", ""]
    for record in records:
        if not record["passed"]:
            failures = sorted({item["name"] for step in record["steps"] for item in step["grade"]["checks"] if not item["passed"]})
            lines.append(f"- `{record['case_id']}`：{', '.join(failures)}；查看 results.jsonl 对照预期、答案和实际工具参数。")
    lines += ["", "人工抽查建议：核对全部失败项，并从通过样本按场景抽查至少 10%；调参仅使用 dev，test 用于冻结后的验证。",
        "Ragas 分数单独报告，不代替账号归属、退款确认或业务状态硬断言。review.csv 的人工标签留空，填写后可用 eval.calibrate 统计一致率和 Cohen's kappa。",
        "聊天/摘要 token 用量不含 embedding 或独立评审模型用量；模型评分失败、跳过和未执行均不填零。"]
    (directory / "report.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    return summary
