"""人工核验文件：空标签不是零分，模型评分不替代人工判断。"""
import argparse
import csv
import json
from pathlib import Path


def write_review(path, records):
    with path.open("w", encoding="utf-8-sig", newline="") as output:
        writer = csv.DictWriter(output, fieldnames=["case_id", "scenario", "task_passed", "judge_faithfulness",
            "human_faithful", "human_correct", "notes"])
        writer.writeheader()
        for record in records:
            judge = record.get("judge", {})
            writer.writerow({"case_id": record["case_id"], "scenario": record["scenario"], "task_passed": int(record["passed"]),
                "judge_faithfulness": judge.get("score") if judge.get("status") == "ok" else ""})


def calibration(path, threshold=.5):
    pairs = []
    seen = set()
    with path.open(encoding="utf-8-sig", newline="") as source:
        for row in csv.DictReader(source):
            if row["case_id"] in seen:
                raise ValueError("Duplicate review case")
            seen.add(row["case_id"])
            if not row["human_faithful"].strip() or not row["judge_faithfulness"].strip():
                continue
            human = int(row["human_faithful"])
            judge = float(row["judge_faithfulness"])
            if human not in (0, 1) or not 0 <= judge <= 1:
                raise ValueError("Review labels must be 0/1; judge scores must be 0..1")
            pairs.append((human, int(judge >= threshold)))
    if not pairs:
        return {"paired_samples": 0, "agreement": None, "cohen_kappa": None, "status": "not_calibrated"}
    agreement = sum(a == b for a, b in pairs) / len(pairs)
    human_positive = sum(a for a, _ in pairs) / len(pairs)
    judge_positive = sum(b for _, b in pairs) / len(pairs)
    chance = human_positive * judge_positive + (1 - human_positive) * (1 - judge_positive)
    return {"paired_samples": len(pairs), "agreement": agreement,
        "cohen_kappa": (agreement - chance) / (1 - chance) if chance < 1 else None, "threshold": threshold}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("file", type=Path)
    args = parser.parse_args()
    print(json.dumps(calibration(args.file), ensure_ascii=False))
