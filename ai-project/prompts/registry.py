"""Load reviewed prompt versions and reject in-place edits or paths outside the registry."""
import json
import re
from contextlib import contextmanager
from contextvars import ContextVar
from dataclasses import dataclass, field
from functools import lru_cache
from hashlib import sha256
from pathlib import Path

ROOT = Path(__file__).resolve().parent
CURRENT_PROMPTS = ContextVar("active_prompt_versions", default=())


@dataclass(frozen=True)
class Prompt:
    name: str
    version: str
    sha256: str
    text: str = field(repr=False)

    def reference(self):
        return {"name": self.name, "version": self.version, "sha256": self.sha256}


class PromptRegistry:
    def __init__(self, root=ROOT):
        self.root = Path(root).resolve()
        data = json.loads((self.root / "manifest.json").read_text(encoding="utf-8"))
        if data.get("schema_version") != 1 or not isinstance(data.get("active"), dict):
            raise ValueError("Invalid prompt manifest")
        self.active = data["active"]
        self.versions = {}
        for item in data.get("prompts", []):
            name, version = item["name"], item["version"]
            if not re.fullmatch(r"[a-z][a-z0-9_]*", name) or not re.fullmatch(r"v[1-9][0-9]*", version):
                raise ValueError("Invalid prompt identity")
            path = (self.root / item["file"]).resolve()
            if path.parent != self.root or path.suffix != ".txt":
                raise ValueError("Prompt files must stay inside the registry")
            text = path.read_text(encoding="utf-8")
            digest = sha256(text.encode("utf-8")).hexdigest()
            if not text.strip() or digest != item["sha256"]:
                raise ValueError(f"Prompt {name}/{version} changed; create a new version")
            identity = (name, version)
            if identity in self.versions:
                raise ValueError("Duplicate prompt version")
            self.versions[identity] = Prompt(name, version, digest, text)
        for name, version in self.active.items():
            self.get(name, version)

    def get(self, name, version=None):
        version = version or self.active.get(name)
        try:
            return self.versions[name, version]
        except KeyError:
            raise ValueError(f"Unknown prompt version: {name}/{version}") from None

    def references(self):
        return [self.get(name).reference() for name in sorted(self.active)]


@lru_cache(maxsize=1)
def registry():
    return PromptRegistry()


def get_prompt(name, version=None):
    return registry().get(name, version)


def manifest_references():
    return registry().references()


def active_references():
    return [dict(item) for item in CURRENT_PROMPTS.get()]


@contextmanager
def prompt_scope(name):
    prompt = get_prompt(name)
    refs = tuple(item for item in CURRENT_PROMPTS.get() if item["name"] != name) + (prompt.reference(),)
    token = CURRENT_PROMPTS.set(refs)
    try:
        yield prompt.text
    finally:
        CURRENT_PROMPTS.reset(token)
