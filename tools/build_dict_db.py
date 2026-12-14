#!/usr/bin/env python3
"""将 JSON 词书编译为兼容 Room 的 SQLite 数据库。

用法示例
    python tools/build_dict_db.py --sample --out build/sample.db
    python tools/build_dict_db.py --source-dir ./dict --out build/custom.db
"""

from __future__ import annotations

import argparse
import html
import itertools
import json
import re
import sqlite3
import tempfile
import urllib.request
from pathlib import Path
from typing import Any

TAG_RE = re.compile(r"<[^>]+>")

SCHEMA_SQL = """
PRAGMA user_version=6;

CREATE TABLE dict_books (
    dict_key TEXT NOT NULL,
    name TEXT NOT NULL,
    word_count INTEGER NOT NULL,
    sort_order INTEGER NOT NULL,
    PRIMARY KEY(dict_key)
);

CREATE TABLE catalog_words (
    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
    dict_key TEXT NOT NULL,
    seq_index INTEGER NOT NULL,
    word TEXT NOT NULL,
    word_lower TEXT NOT NULL,
    us_phonetic TEXT NOT NULL,
    uk_phonetic TEXT NOT NULL,
    trans_json TEXT NOT NULL
);

CREATE INDEX idx_catalog_dict_seq ON catalog_words (dict_key, seq_index);
CREATE INDEX idx_catalog_word_lower ON catalog_words (word_lower);
"""


def clean_text(value: Any) -> str:
    if value is None:
        return ""
    text = html.unescape(str(value))
    return TAG_RE.sub("", text).strip()


def without_note(sense: str) -> str:
    """与客户端规则一致，允许仅标注末尾括注前的完整义项。"""
    return re.sub(r"[（(][^（）()]+[）)]$", "", sense).rstrip() or sense


def normalize_words(raw_words: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """按小写拼写去重。只有含有效释义的词条才占用该拼写，保留首次收录的大小写。"""
    seen: set[str] = set()
    normalized: list[dict[str, Any]] = []
    for entry in raw_words:
        word = clean_text(entry.get("word"))
        if not word:
            continue
        word_lower = word.lower()
        if word_lower in seen:
            continue

        trans = []
        for t in entry.get("trans") or []:
            tran_text = clean_text(t.get("tran") or t.get("tranCn"))
            if tran_text:
                item = {"pos": clean_text(t.get("pos")), "tran": tran_text}
                # 朗读重点可省略，已标注的义项必须能在原文中精确定位。
                focus = t.get("focus", [])
                senses = {s.strip() for s in re.split(r"[；;]", tran_text) if s.strip()}
                senses |= {without_note(s) for s in senses}
                if not isinstance(focus, list) or any(
                    not isinstance(s, str) or s not in senses for s in focus
                ):
                    raise ValueError(f"{word} 的重点必须是原释义中的完整义项")
                if focus:
                    item["focus"] = list(dict.fromkeys(focus))
                trans.append(item)
        if not trans:
            continue

        seen.add(word_lower)
        normalized.append(
            {
                "word": word,
                "word_lower": word_lower,
                "us": clean_text(entry.get("us")),
                "uk": clean_text(entry.get("uk")),
                "trans_json": json.dumps(trans, ensure_ascii=False, separators=(",", ":")),
            }
        )
    return normalized


def write_database(
    books: list[tuple[str, str, list[dict[str, Any]]]],
    out_path: Path,
    *,
    reserved_ids: dict[tuple[str, str], int] | None = None,
) -> dict[str, int]:
    # 词条 ID 用于持久化播放位置。原有词保留 ID，新增词从旧 ID 之后开始编号。
    reserved_ids = reserved_ids or {}
    next_id = itertools.count(max(reserved_ids.values(), default=0) + 1)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    if out_path.exists():
        out_path.unlink()

    conn = sqlite3.connect(out_path)
    total_words = 0
    try:
        conn.executescript(SCHEMA_SQL)
        with conn:
            for sort_order, (dict_key, name, raw_words) in enumerate(books):
                words = normalize_words(raw_words)
                conn.execute(
                    "INSERT INTO dict_books (dict_key, name, word_count, sort_order) VALUES (?, ?, ?, ?)",
                    (dict_key, name, len(words), sort_order),
                )
                conn.executemany(
                    """
                    INSERT INTO catalog_words (
                        id, dict_key, seq_index, word, word_lower,
                        us_phonetic, uk_phonetic, trans_json
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    [
                        (
                            reserved_ids.get((dict_key, w["word_lower"])) or next(next_id),
                            dict_key,
                            idx,
                            w["word"],
                            w["word_lower"],
                            w["us"],
                            w["uk"],
                            w["trans_json"],
                        )
                        for idx, w in enumerate(words)
                    ],
                )
                total_words += len(words)

        conn.execute("PRAGMA journal_mode=DELETE")
        conn.execute("VACUUM")
    finally:
        conn.close()

    return {"books": len(books), "words": total_words}


def build_from_sample(sample_path: Path, out_path: Path) -> dict[str, int]:
    data = json.loads(sample_path.read_text(encoding="utf-8"))
    books = [
        (b["key"], b["name"], b["words"])
        for b in data.get("books", [])
    ]
    return write_database(books, out_path)


def build_from_source_dir(source_dir: Path, out_path: Path) -> dict[str, int]:
    index_path = source_dir / "index.json"
    index = json.loads(index_path.read_text(encoding="utf-8"))
    books: list[tuple[str, str, list[dict[str, Any]]]] = []
    for dict_key, meta in index.items():
        dict_file = source_dir / meta["file"]
        raw_words = json.loads(dict_file.read_text(encoding="utf-8"))
        books.append((dict_key, meta["name"], raw_words))
    return write_database(books, out_path)


def build_from_github(repo: str, branch: str, out_path: Path) -> dict[str, int]:
    base_url = f"https://raw.githubusercontent.com/{repo}/{branch}/assets/dict"
    with tempfile.TemporaryDirectory() as tmp:
        tmp_dir = Path(tmp)
        req = urllib.request.Request(f"{base_url}/index.json", headers={"User-Agent": "WordBar-DictBuilder"})
        with urllib.request.urlopen(req, timeout=30) as resp:
            index_bytes = resp.read()
        (tmp_dir / "index.json").write_bytes(index_bytes)
        index = json.loads(index_bytes.decode("utf-8"))

        for dict_key, meta in index.items():
            filename = meta["file"]
            print(f"Downloading {dict_key} ({filename})...")
            file_req = urllib.request.Request(f"{base_url}/{filename}", headers={"User-Agent": "WordBar-DictBuilder"})
            with urllib.request.urlopen(file_req, timeout=60) as resp:
                (tmp_dir / filename).write_bytes(resp.read())

        return build_from_source_dir(tmp_dir, out_path)


def main() -> None:
    parser = argparse.ArgumentParser(description="为夜空英语构建预装 SQLite 词库。")
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--sample", action="store_true", help="使用 tools/sample_dict.json 构建示例词库")
    group.add_argument("--source-dir", type=Path, help="包含 index.json 和词书 JSON 文件的本地目录")
    group.add_argument("--from-github", metavar="OWNER/REPO", help="在指定 GitHub 仓库的 assets/dict 目录读取词书")
    parser.add_argument("--branch", type=str, default="main", help="与 --from-github 配合使用，默认分支为 main")
    parser.add_argument(
        "--out",
        type=Path,
        default=Path("build/word_catalog.db"),
        help="输出 SQLite 数据库的路径",
    )
    args = parser.parse_args()

    if args.sample:
        sample_path = Path(__file__).parent / "sample_dict.json"
        stats = build_from_sample(sample_path, args.out)
    elif args.source_dir:
        stats = build_from_source_dir(args.source_dir, args.out)
    else:
        stats = build_from_github(args.from_github, args.branch, args.out)

    size_kb = args.out.stat().st_size / 1024.0
    print(f"Built {args.out}: {stats['books']} books, {stats['words']} words ({size_kb:.1f} KB)")


if __name__ == "__main__":
    main()
