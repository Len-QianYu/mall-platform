"""Run assessments before a batch of changes and retain an auditable, source-bound baseline."""
import argparse
import json
import subprocess
import sys
import xml.etree.ElementTree as ET
from datetime import datetime
from pathlib import Path
from uuid import uuid4
from zoneinfo import ZoneInfo
from eval.provenance import ROOT, source_fingerprint
from clients.observability import ObservabilityControl, ObservabilitySettings
from clients.console import emit


def unit_summary(path):
    root = ET.parse(path).getroot()
    suites = [root] if root.tag == "testsuite" else list(root.iter("testsuite"))
    return {key: sum(int(suite.get(key, 0)) for suite in suites) for key in ("tests", "failures", "errors", "skipped")}


def baseline_eligible(unit_code, units, model_code, manifest, summary, before, after):
    # Existing assertion failures are a baseline to improve; interrupted/service-limited runs are incomplete.
    return bool(unit_code in (0, 1) and units.get("tests", 0) > 0 and units.get("errors") == 0
        and model_code in (0, 1) and summary.get("scheduled_cases", 0) > 0
        and summary.get("executed_cases") == summary.get("scheduled_cases")
        and summary.get("unexecuted_cases") == 0 and not manifest.get("stopped_reason") and before == after)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--split", choices=("smoke", "dev"), default="smoke")
    parser.add_argument("--provider", choices=("modelscope", "auto"), default="modelscope")
    parser.add_argument("--interval", type=float, default=30)
    parser.add_argument("--timeout", type=float, default=90)
    parser.add_argument("--with-model", action="store_true", help="Explicitly run real-model evaluation regardless of the saved switch")
    parser.add_argument("--phase", choices=("before", "after"), default="before", help="Label assessment output before or after changes")
    args = parser.parse_args(argv)
    phase = "改动前" if args.phase == "before" else "改动后"
    if not 0 <= args.interval <= 60 or args.timeout <= 0:
        parser.error("Invalid evaluation timing")
    model_enabled = args.with_model or ObservabilityControl(ObservabilitySettings().config_path).snapshot()["prechangeEvaluationEnabled"]
    name = datetime.now(ZoneInfo("Asia/Shanghai")).strftime("%Y%m%d-%H%M%S") + "-" + uuid4().hex[:8]
    folder = ROOT / "eval/results/checkpoints" / name
    folder.mkdir(parents=True, exist_ok=False)
    before = source_fingerprint()
    checkpoint = {"schema_version": 1, "started_at": datetime.now(ZoneInfo("Asia/Shanghai")).isoformat(),
        "source_sha256": before, "split": args.split, "provider": args.provider,
        "model_evaluation_enabled": model_enabled, "eligible_for_changes": False}
    try:
        emit("测评", f"{phase}开始普通回归检查")
        with (folder / "unit.log").open("w", encoding="utf-8") as log:
            units_run = subprocess.run([sys.executable, "-m", "pytest", "-q", "-p", "no:cacheprovider",
                "--basetemp=" + str(folder / "pytest-temp"), "--junitxml=" + str(folder / "unit.xml")],
                cwd=ROOT, stdout=log, stderr=subprocess.STDOUT)
        units = unit_summary(folder / "unit.xml")
        checkpoint.update(unit_exit_code=units_run.returncode, unit_tests=units)
        passed = units["tests"] - units["failures"] - units["errors"] - units["skipped"]
        emit("测评", f"{phase}普通回归：{passed}/{units['tests']} 项通过，失败 {units['failures']}，错误 {units['errors']}，跳过 {units['skipped']}")
        if units_run.returncode not in (0, 1) or units["errors"] or not units["tests"]:
            checkpoint["status"] = "unit_environment_incomplete"
            return 2
        if not model_enabled:
            after = source_fingerprint()
            eligible = before == after
            checkpoint.update(source_sha256_after=after, eligible_for_changes=eligible,
                model_evaluation_skipped="disabled", status="complete_unit_only" if eligible else "source_changed")
            emit("测评", "模型测评开关关闭，跳过真实模型题目")
            return 0 if eligible else 2
        evaluation = subprocess.run([sys.executable, "-m", "eval.run", "--mode", "fixture", "--split", args.split,
            "--provider", args.provider, "--interval", str(args.interval), "--timeout", str(args.timeout),
            "--output", str(folder / "model"), "--phase", args.phase], cwd=ROOT)
        reports = list((folder / "model").glob("*/manifest.json"))
        if len(reports) != 1:
            checkpoint["status"] = "model_report_missing"
            return 2
        report = reports[0].parent
        manifest = json.loads((report / "manifest.json").read_text(encoding="utf-8"))
        summary = json.loads((report / "summary.json").read_text(encoding="utf-8"))
        after = source_fingerprint()
        eligible = baseline_eligible(units_run.returncode, units, evaluation.returncode, manifest, summary, before, after)
        checkpoint.update(model_exit_code=evaluation.returncode, model_report=str(report),
            model_task_completion=summary.get("task_completion"), executed_cases=summary.get("executed_cases"),
            scheduled_cases=summary.get("scheduled_cases"), prompt_versions=manifest.get("prompt_versions", []),
            source_sha256_after=after, eligible_for_changes=eligible,
            status="complete" if eligible else "incomplete_or_source_changed")
        return 0 if eligible else 2
    finally:
        checkpoint["finished_at"] = datetime.now(ZoneInfo("Asia/Shanghai")).isoformat()
        (folder / "checkpoint.json").write_text(json.dumps(checkpoint, ensure_ascii=False, indent=2), encoding="utf-8")
        status = "检查完整" if checkpoint["eligible_for_changes"] else "检查未完成"
        emit("测评", f"{phase}{status}，结果：{folder / 'checkpoint.json'}")


if __name__ == "__main__":
    raise SystemExit(main())
