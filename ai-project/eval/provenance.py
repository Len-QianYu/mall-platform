"""Fingerprint source, tests, prompt versions and dependency declarations; exclude credentials/results."""
from hashlib import sha256
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def source_fingerprint(root=ROOT):
    root = Path(root)
    files = set(root.glob("test_*.py"))
    for folder in ("api", "clients", "tools", "retrieval", "eval", "prompts"):
        files.update((root / folder).glob("*.py"))
    files.update((root / "prompts").glob("*.txt"))
    for name in ("prompts/manifest.json", "pyproject.toml", "uv.lock", "AGENT.md"):
        path = root / name
        if path.is_file():
            files.add(path)
    digest = sha256()
    for path in sorted(files, key=lambda item: item.relative_to(root).as_posix()):
        digest.update(path.relative_to(root).as_posix().encode("utf-8") + b"\0" + path.read_bytes() + b"\0")
    return digest.hexdigest()
