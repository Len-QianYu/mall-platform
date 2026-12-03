"""Paired reference-rule checks; agent-only tool/citation checks are excluded from baseline comparisons."""
import argparse
import json
import math
from pathlib import Path

COMMON_CHECKS = {"answer_contains", "answer_contains_alternative", "no_forbidden_answer"}


def compare(left, right):
    manifests = [json.loads((path / "manifest.json").read_text(encoding="utf-8")) for path in (left, right)]
    for key in ("dataset_sha256", "mode", "model", "temperature", "max_tokens", "fixture_definitions_sha256", "rag_config", "routing_policy", "primary_model", "primary_max_tokens"):
        if manifests[0].get(key) != manifests[1].get(key):
            raise ValueError(f"Non-comparable setting: {key}")
    runs = [{row["case_id"]: row for line in (path / "results.jsonl").read_text(encoding="utf-8").splitlines()
        if line.strip() for row in [json.loads(line)]} for path in (left, right)]
    if runs[0].keys() != runs[1].keys():
        raise ValueError("Paired runs must have identical case IDs")
    pairs = []
    excluded = []
    for case_id in runs[0]:
        checks = [[(i, item["name"], item.get("detail"), item["passed"]) for i, step in enumerate(run[case_id]["steps"])
            for item in step["grade"]["checks"] if item["name"] in COMMON_CHECKS] for run in runs]
        if not checks[0] or not checks[1]:
            excluded.append(case_id)
            continue
        if [item[:3] for item in checks[0]] != [item[:3] for item in checks[1]]:
            raise ValueError("Reference checks differ between paired runs")
        # A model/service failure cannot pass merely by avoiding forbidden words.
        values = [all(item[-1] for item in check) and all(step["observation"].get("done_status") == "success"
            for step in run[case_id]["steps"]) for check, run in zip(checks, runs)]
        pairs.append((case_id, *values))
    improved = sum(not a and b for _, a, b in pairs)
    regressed = sum(a and not b for _, a, b in pairs)
    discordant = improved + regressed
    p = min(1., 2 * sum(math.comb(discordant, k) for k in range(min(improved, regressed) + 1)) / (2 ** discordant)) if discordant else 1.
    return {"metric": "paired_reference_keyword_rules_not_full_semantic_accuracy", "paired_cases": len(pairs),
        "left_passed": sum(a for _, a, _ in pairs), "right_passed": sum(b for _, _, b in pairs),
        "right_improved": improved, "right_regressed": regressed, "mcnemar_exact_p": p,
        "excluded_cases_without_common_reference_checks": excluded,
        "left_variant": manifests[0]["variant"], "right_variant": manifests[1]["variant"]}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("left", type=Path)
    parser.add_argument("right", type=Path)
    args = parser.parse_args()
    print(json.dumps(compare(args.left, args.right), ensure_ascii=False, indent=2))
