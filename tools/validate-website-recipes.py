#!/usr/bin/env python3
"""Dependency-free policy and shape checks for reviewed website recipes."""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RECIPES = ROOT / "website-recipes" / "recipes"
FIXTURES = ROOT / "website-recipes" / "fixtures"
ALLOWED_ENGINES = {"html", "json", "maccms", "browser"}
ALLOWED_OPS = {"home", "categories", "search", "details", "episodes", "play"}
ALLOWED_PLACEHOLDERS = {"query", "page", "offset", "cursor", "id", "season", "episode"}
SECRET = re.compile(r"(?i)(authorization|cookie|password|passwd|secret|bearer|api[-_]?key|access[-_]?token|refresh[-_]?token|cf_clearance)")
FORBIDDEN = re.compile(r"(?i)(captcha|turnstile|paywall|premium|vip.unlock|widevine|fairplay|drm|eval\s*\(|javascript:|<script)")
MEDIA = re.compile(r"(?i)https?://[^\s\"']+\.(m3u8|mpd|mp4)(\?|$)")


def fail(path: Path, message: str, errors: list[str]) -> None:
    errors.append(f"{path.relative_to(ROOT)}: {message}")


def strings(value):
    if isinstance(value, dict):
        for key, item in value.items():
            yield str(key)
            yield from strings(item)
    elif isinstance(value, list):
        for item in value:
            yield from strings(item)
    elif isinstance(value, str):
        yield value


def validate_recipe(path: Path, errors: list[str]) -> None:
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except Exception as exc:
        fail(path, f"invalid JSON: {exc}", errors)
        return
    required = {"format", "id", "hosts", "engine", "evidence", "operations"}
    unknown = set(data) - (required | {"publicHeaders", "bootstrap"})
    if set(data) & required != required:
        fail(path, f"missing {sorted(required - set(data))}", errors)
    if unknown:
        fail(path, f"unknown top-level fields {sorted(unknown)}", errors)
    if data.get("format") != 1 or data.get("engine") not in ALLOWED_ENGINES:
        fail(path, "format must be 1 and engine must be html/json/maccms/browser", errors)
    recipe_id = data.get("id")
    if not isinstance(recipe_id, str) or not re.fullmatch(r"[a-z0-9][a-z0-9.-]{2,99}", recipe_id) or path.stem != recipe_id:
        fail(path, "id must be a safe lowercase name matching the filename", errors)
    hosts = data.get("hosts")
    if not isinstance(hosts, list) or not hosts or any(not isinstance(x, str) or not re.fullmatch(r"[a-z0-9.-]+", x) for x in hosts):
        fail(path, "hosts must be non-empty lowercase hostnames", errors)
    ops = data.get("operations")
    if not isinstance(ops, dict) or not {"home", "search", "details", "episodes", "play"}.issubset(ops) or set(ops) - ALLOWED_OPS:
        fail(path, "operations need home/search/details/episodes/play and only known names", errors)
    for text in strings(data):
        if SECRET.search(text): fail(path, f"secret-bearing field or value is forbidden: {text[:60]!r}", errors)
        if FORBIDDEN.search(text): fail(path, f"protected or executable behavior is forbidden: {text[:60]!r}", errors)
        if MEDIA.search(text): fail(path, "playable media URLs must not be committed", errors)
        for placeholder in re.findall(r"\{([^{}]+)\}", text):
            if placeholder not in ALLOWED_PLACEHOLDERS:
                fail(path, f"unknown placeholder {{{placeholder}}}", errors)
    fixture = data.get("evidence", {}).get("fixture") if isinstance(data.get("evidence"), dict) else None
    if fixture:
        target = ROOT / "website-recipes" / fixture
        if ROOT / "website-recipes" not in target.resolve().parents or not target.is_file():
            fail(path, f"fixture does not exist safely: {fixture}", errors)


def validate_fixture(path: Path, errors: list[str]) -> None:
    if path.stat().st_size > 256_000:
        fail(path, "fixture exceeds 256 KB", errors)
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except Exception as exc:
        fail(path, f"invalid JSON: {exc}", errors)
        return
    for text in strings(data):
        if SECRET.search(text) or FORBIDDEN.search(text) or MEDIA.search(text):
            fail(path, "fixture contains a secret, protected-flow marker, executable content or media URL", errors)


def main() -> int:
    errors: list[str] = []
    for path in sorted(RECIPES.glob("*.json")): validate_recipe(path, errors)
    for path in sorted(FIXTURES.glob("*.json")): validate_fixture(path, errors)
    if errors:
        print("\n".join(errors), file=sys.stderr)
        return 1
    print(f"website recipes valid: {len(list(RECIPES.glob('*.json')))} recipe(s), {len(list(FIXTURES.glob('*.json')))} fixture(s)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
