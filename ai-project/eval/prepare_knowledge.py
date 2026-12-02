"""为拥有标记的评测数据建立隔离 Chroma 索引，不改动正常知识集合。"""
import argparse
import base64
import json
import os
import re
from pathlib import Path

from eval.run import ROOT


def prepare(path, cleanup=False):
    from retrieval.knowledge import IndexRequest, KnowledgeSettings, ParseRequest, index_document, parse_document
    data = json.loads(path.read_text(encoding="utf-8"))
    run = data.get("fixture_run_id", "")
    corpus = Path(data["corpus_dir"]).resolve()
    if not re.fullmatch(r"[a-f0-9]{32}", run) or data.get("collection_name") != "eval_" + run or not corpus.is_relative_to((ROOT / "eval/results").resolve()):
        raise ValueError("Only owned, workspace-contained evaluation corpora are supported")
    os.environ["CHROMA_PERSIST_DIR"] = str(corpus)
    os.environ["CHROMA_COLLECTION_NAME"] = data["collection_name"]
    settings = KnowledgeSettings()
    if cleanup:
        if corpus.exists():
            _, collection = settings.collection()
            collection.delete(where={"document_id": {"$in": [item["documentId"] for item in data["knowledge"].values()]}})
        print("Owned evaluation vectors removed; audit directory retained.")
        return
    for topic, item in data["knowledge"].items():
        parsed = parse_document(ParseRequest(documentId=item["documentId"], version=1, fileType="TEXT",
            content=base64.b64encode(item["text"].encode()).decode()))
        index_document(IndexRequest(documentId=item["documentId"], version=1, title=item["title"], source="评测固定业务规则",
            fileName=f"{topic}.txt", chunks=parsed["chunks"]), settings)
    data["knowledge_indexed"] = True
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
    print("Owned evaluation knowledge indexed; publication is the next step.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("file", type=Path)
    parser.add_argument("--cleanup", action="store_true")
    args = parser.parse_args()
    prepare(args.file, args.cleanup)
