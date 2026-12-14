"""从锁定版本的词书重建七本预装词库，校验通过后原子替换 APK 资源。"""

import hashlib
import json
import re
import sqlite3
import tempfile
import urllib.request
from collections import Counter
from contextlib import closing
from pathlib import Path

from build_dict_db import clean_text, without_note, write_database

ROOT = Path(__file__).resolve().parent
CACHE = ROOT / "_cache" / "full"
ASSET = ROOT.parent / "app/src/main/assets/databases/word_catalog.db"
CHINESE = re.compile(r"[一-鿿]")
META_NOTE = re.compile(r"[（(](?:单数|复数|人名|姓氏|专名|名词|动词|口语|多个)[）)]$")
REVIEWED = json.loads((ROOT / "reviewed_meanings.json").read_bytes())

# 补齐跨词性和释义字段拆分的短语，保留词头。
REPAIRS = {
    ("IELTS", "accountable"): ("adj", "对…负责"),
    ("IELTS", "snap"): ("v", "迅速振作起来（snap out of it）；改变"),
    ("IELTS", "whilst"): ("conj", "当…时"),
    ("IELTS", "amidst"): ("prep", "在…当中"),
    ("IELTS", "consolidate"): ("v", "巩固；加强；合为一体"),
    ("IELTS", "in addition to"): ("prep", "除…之外（还）"),
    ("GRE", "slue"): ("v", "回转；转向"),
    ("GRE", "gynecoid"): ("adj", "具有女性特征的"),
    ("GRE", "incommodious"): ("adj", "不便的；偏促的；狭窄的"),
    ("GRE", "instigation"): ("n", "教唆；鼓动；煽动"),
    ("GRE", "jug"): ("v", "用陶罐炖；关押"),
    ("GRE", "apropos"): ("adj&adv", "适当的；有关"),
    ("GRE", "overturn"): ("v", "翻倒；推翻；倾覆"),
    ("TOEFL", "monitor"): ("v&n", "监听；监视；监测；检测器"),
    ("CET4", "be"): ("v", "是；在；做"),
    ("CET4", "in"): ("prep", "在…里；进；入"),
    ("CET4", "could"): ("aux", "能够；可以（can 的过去式）"),
    ("CET4", "connexion"): ("n", "联系；连接（connection 的英式拼法）"),
    ("IELTS", "comprise"): ("v", "包含；构成"),
    ("IELTS", "henceforth"): ("adv", "今后；从此以后"),
    ("IELTS", "stem"): ("v", "起源于（stem from）"),
    ("TOEFL", "horizon"): ("n", "地平线"),
    ("TOEFL", "unnoticeable"): ("adj", "不引人注意的"),
    ("GRE", "cliché"): ("n", "陈词滥调"),
    ("GRE", "bray"): ("v", "发出刺耳的声音；驴叫"),
    ("GRE", "postdate"): ("v", "把日期填迟；晚于"),
    ("GRE", "reenact"): ("v", "重新制定；重演"),
    ("GRE", "flutter"): ("v", "拍翅；飘动"),
    ("GRE", "convalescent"): ("adj", "康复中的"),
    ("GRE", "drove"): ("v", "驾驶；驱赶（drive 的过去式）"),
    ("GRE", "fell"): ("v", "落下（fall 的过去式）"),
    ("TOEIC", "tees"): ("n", "高尔夫球座"),
    ("TOEIC", "lga"): ("n", "栅格阵列封装（处理器封装形式）"),
    ("TOEIC", "snyder"): ("n", "斯奈德（姓氏）"),
    ("TOEIC", "aguilar"): ("n", "阿吉拉尔（姓氏）"),
    ("TOEIC", "peters"): ("n", "彼得斯（专名）"),
    ("TOEIC", "jacobson"): ("n", "雅各布森（姓氏）"),
    ("TOEIC", "chakrabarti"): ("n", "查克拉巴蒂（姓氏）"),
    ("TOEIC", "davidson"): ("n", "戴维森（姓氏）"),
    ("TOEIC", "maurizio"): ("n", "毛里齐奥（人名）"),
    ("TOEIC", "okafor"): ("n", "奥卡福（姓氏）"),
    ("TOEIC", "prescott"): ("n", "普雷斯科特（地名或人名）"),
    ("TOEIC", "asana"): ("n", "项目管理软件（产品名）"),
    ("IELTS", "oxide"): ("n", "氧化物"),
    ("IELTS", "versus"): ("prep", "对阵；与…相比"),
    ("KaoYan", "tank"): ("n", "坦克；罐；槽；箱"),
    ("TOEFL", "manganese"): ("n", "锰"),
    ("TOEFL", "shoulder"): ("n&v", "肩膀；肩负；承当"),
    ("TOEFL", "clockwise"): ("adj&adv", "顺时针方向的；顺时针地"),
    ("GRE", "nemesis"): ("n", "报应；公正的惩罚；复仇女神"),
}

# 这些词条的原义项是整句说明。补充简短释义供听读，详细说明仍在屏幕上。
SHORT_FORMS = {
    "TOEFL": {"salal": "沙龙白珠树", "dictaphone": "口述录音机"},
    "IELTS": {"overestimate": "高估"},
    "GRE": {"epideictic": "辞藻华丽的", "numerology": "数字命理学", "jaguar": "美洲虎", "jockey": "争夺位置"},
    "TOEIC": {
        "applying": "申请；应用", "director": "主管；董事", "fund-raising": "筹款",
        "hedge": "回避", "knowledge": "知识", "loom": "隐约出现",
        "mahajan": "商人", "nationalize": "使国有化",
        "newton": "牛顿", "powerpoint": "演示文稿软件", "repertoire": "全部技能",
        "reviews": "评论；评价", "supervisor": "主管", "suv": "运动型多功能车",
        "translation": "翻译", "trilogy": "三部曲", "xenophobic": "排外的",
    },
}


def load_source():
    """下载和缓存都以锁文件中的摘要为准，避免混用不同版本的词书。"""
    lock = json.loads((ROOT / "full_catalog.lock.json").read_bytes())
    base = f"https://raw.githubusercontent.com/jonesli/desktop-word-helper/{lock['revision']}/assets/dict"
    CACHE.mkdir(parents=True, exist_ok=True)

    def read(name):
        digest = lock["files"][name]
        file = CACHE / name
        data = file.read_bytes() if file.exists() else b""
        if hashlib.sha256(data).hexdigest() != digest:
            with urllib.request.urlopen(f"{base}/{name}", timeout=60) as response:
                data = response.read()
            if hashlib.sha256(data).hexdigest() != digest:
                raise ValueError(f"{name} 文件校验失败")
            file.write_bytes(data)
        return json.loads(data)

    index = read("index.json")
    return index, {key: read(meta["file"]) for key, meta in index.items()}


def senses(text):
    """仅在括号外拆分并列义项。括号里的分号转为逗号，避免客户端将注释当成新义项。"""
    parts = []
    current = []
    depth = 0
    for char in clean_text(text):
        if char in "(（[【":
            depth += 1
        elif char in ")）]】":
            depth = max(0, depth - 1)
        if depth == 0 and char in ",，;；":
            parts.append("".join(current).strip())
            current.clear()
        else:
            current.append("，" if char in ";；" else char)
    parts.append("".join(current).strip())
    return list(dict.fromkeys(s for s in parts if s))


def key_for(row):
    return clean_text(row["word"]).lower()


# 部分旧数据将下一组词性写入上一组正文，例如“种类v分类”。只在中文边界识别缩写。
POS_BOUNDARY = re.compile(
    r"(?<=[一-鿿）)])\s*(a&ad|adj|adv|aux|prep|vt|vi|ad|n|a|v)\.?\s*(?=[一-鿿（(])"
)


def translations(book, row):
    # 修订表按词书隔离。每组首义为优先义，保留其余义项用于完整展示。
    reviewed = REVIEWED.get(book, {}).get(key_for(row))
    if reviewed:
        result = []
        selected = set()
        for pos, text in reviewed.items():
            item = {"pos": pos, "tran": text}
            first = without_note(text.split("；")[0])
            if len(selected) < 2 and first not in selected:
                item["focus"] = [first]
                selected.add(first)
            result.append(item)
        return result
    fix = REPAIRS.get((book, key_for(row)))
    raw = [{"pos": fix[0], "tran": fix[1]}] if fix else row["trans"]
    result = []
    for item in raw:
        text = re.sub(r"^(?:[/／& ]*(?:n&adj|a&ad|aux|adv|ad|vi|vt|n|a|v)[．./／ ]*)+(?=[一-鿿（(])", "", item["tran"])
        fields = [item.get("pos", "").strip(), *POS_BOUNDARY.split(text)]
        for pos, body in zip(fields[::2], fields[1::2]):
            parts = list(dict.fromkeys(clean_gloss(s) for s in senses(body) if CHINESE.search(s)))
            parts = [s for s in parts if CHINESE.search(s)]
            if parts:
                pos = re.sub(r'\[复\]|\(缩作OK\)|[\s"]', '', pos).replace("/", "&")
                pos = "&".join(dict.fromkeys({"a": "adj", "ad": "adv"}.get(p, p) for p in pos.split("&")))
                result.append({"pos": pos, "tran": "；".join(parts)})
    if not result:
        raise ValueError(f"{book}/{row['word']} 缺少可朗读的中文释义")
    short = SHORT_FORMS.get(book, {}).get(key_for(row))
    if short:
        result[0]["tran"] = short + "；" + result[0]["tran"]
        result[0]["focus"] = short.split("；")
    return result


def clean_gloss(text):
    # 部分释义混入了搭配提示、复数标记、音标和引号，不能把这些当成中文读音。
    text = re.sub(r"^(?:\d+\.|[（(]\d+[）)])\s*", "", text.strip(' "<>'))
    text = re.sub(r"^(?:[（(][a-zA-Z][^（）()]*[）)]\s*|[\[【［][^\]】］]*[\]】］]\s*)+", "", text)
    return re.sub(r"\s*\[[^\]]*\]$", "", text).strip()


def gloss(sense):
    return re.sub(r"\([^()]*\)|（[^（）]*）|\[[^\]]*\]", "", sense).strip()


def mark(row, votes):
    # 译例仅作构建时的选义线索，不进入数据库。每本书对相同义项最多投一票。
    examples = [s.get("cn", "") for s in row.get("sentences", [])]
    word = key_for(row)
    selected = set()
    positions = set()
    for item in row["trans"]:
        # 考研词书把姓名说明和音译放在同一个名词组。整组只展示，不参与普通单词的选义。
        if item["tran"].split("；", 1)[0] == "人名":
            continue
        pos = item["pos"].rstrip(".")
        options = []
        for sense in item["tran"].split("；"):
            head = without_note(sense)
            # 保留“薄(的)”等构词成分，略去语法标签、英文搭配和较长的末尾说明。
            if CHINESE.search(head) and (META_NOTE.search(sense) or len(sense) - len(head) >= 5
                                         or re.search("[a-zA-Z]", sense[len(head):])):
                sense = head
            if sense not in selected:
                options.append(sense)
        if not options or pos in positions:
            continue

        def score(sense):
            key = gloss(sense)
            matches = sum(key in cn for cn in examples) if len(key) >= 2 else 0
            # 优先完整短义，避免句子片段因恰好出现在译文中而排在前面。
            concise = not re.search(r"[。；：]|^(?:通常|尤其|亦可|例如|主要用于|在商务情境)", sense)
            return (bool(CHINESE.search(key)), concise, matches, min(3, votes[word, key]), -max(0, len(sense) - 10))

        primary = max(options, key=score)
        item["focus"] = [primary]
        selected.add(primary)
        # 单词性词条有第二个跨词书稳定出现的义项时，补入并保持原文顺序。
        if len(row["trans"]) == 1:
            extra = [s for s in options if s not in selected and votes[word, gloss(s)] >= 3
                     and len(s) <= 8 and not set(gloss(primary)).intersection(gloss(s))]
            if extra:
                selected.add(max(extra, key=score))
                item["focus"] = list(dict.fromkeys(s for s in options if s in selected))
        positions.add(pos)
        if len(selected) == 2:
            break


def merge_sample(old, incoming):
    # 同一本词书内合并同名词条的补充义项，保留人工标注的重点。
    for item in incoming["trans"]:
        target = next((t for t in old["trans"] if t["pos"] == item["pos"]), None)
        if target is None:
            old["trans"].append(item)
        else:
            target["tran"] = "；".join(dict.fromkeys((target["tran"] + "；" + item["tran"]).split("；")))


def validate_corrections(key, rows, edits):
    """合并只允许指向同书仍在的原词，避免误拼、循环或规则冲突导致静默丢词。"""
    original = {key_for(row) for row in rows}
    if "" in original or len(original) != len(rows):
        raise ValueError(f"{key} 原词书存在空词头或重复拼写")
    if edits.keys() - {"rename", "merge", "exclude"}:
        raise ValueError(f"{key} 存在未知词头修订类型")
    changed = [word for group in edits.values() for word in group]
    if len(set(changed)) != len(changed) or set(changed) - original:
        raise ValueError(f"{key} 词头修订重复或未命中原词：{set(changed) - original}")
    retired = edits.get("merge", {}).keys() | edits.get("exclude", {}).keys()
    renamed = edits.get("rename", {})
    kept = original - retired
    targets = {clean_text(renamed.get(word, word)).lower() for word in kept}
    if "" in targets or len(targets) != len(kept) or targets & retired:
        raise ValueError(f"{key} 修订后词头为空、重名或复用了已移除的词头")
    for word, target in edits.get("merge", {}).items():
        if target not in kept or target not in targets:
            raise ValueError(f"{key}/{word} 无法合并到 {target}")
    return retired


def prepare_books(source, samples, *, corrections=None, focus_by_book=None):
    """按词条顺序分配 ID，再修订词头。仅保留的词条参与跨书选义。"""
    corrections = corrections or {}
    focus_by_book = focus_by_book or {}
    if focus_by_book.keys() - source.keys():
        raise ValueError("重点修订存在未知词书")
    if corrections.keys() - source.keys():
        raise ValueError("词头修订存在未知词书")
    old = {(book["key"], key_for(row)): row for book in samples for row in book["words"]}
    ids = {pair: i for i, pair in enumerate(old, 1)}
    next_id = len(ids) + 1
    votes = Counter()
    books = {}
    for key, rows in source.items():
        book = {}
        edits = corrections.get(key, {})
        retired = validate_corrections(key, rows, edits)
        rename = edits.get("rename", {})
        for row in rows:
            original = key_for(row)
            word = clean_text(rename.get(original, original)).lower()
            # 基础词已占用前 50 个编号；其余词即使删除也保留空号，防止后续词书整体错位。
            if (key, original) in old:
                if original in retired or original in rename:
                    raise ValueError(f"{key}/{original} 基础词必须在样本中单独处理")
            else:
                ident = next_id
                next_id += 1
                if original in retired:
                    continue
                if (key, word) in ids:
                    raise ValueError(f"{key}/{word} 修订后与已保留的编号冲突")
                ids[key, word] = ident
            if original in rename:
                row = dict(row, word=rename[original])
                if word != original:
                    # 拼写改变时，旧音标和例句可能属于另一个词，改用修订表提供的义项。
                    if word not in REVIEWED.get(key, {}):
                        raise ValueError(f"{key}/{word} 新词头缺少人工释义")
                    row = {"word": row["word"]}
            ts = translations(key, row)
            book[word] = dict(row, trans=ts)
            votes.update((word, g) for g in {gloss(s) for t in ts for s in t["tran"].split("；")})
        books[key] = book

    for (key, word), entry in old.items():
        if word in books[key]:
            merge_sample(entry, books[key][word])
        books[key][word] = entry
    for key, entries in books.items():
        # 仅指定重点的词沿用本书原释义，避免其他词书的选义票数变化影响它们。
        overrides = focus_by_book.get(key, {})
        missing = overrides.keys() - entries.keys()
        if missing:
            raise ValueError(f"{key} 重点修订未匹配到词头：{sorted(missing)}")
        for word, row in entries.items():
            if word in overrides:
                selected = overrides[word]
                items = row["trans"]
                if any(t.get("focus") for t in items) or selected.keys() - {t["pos"] for t in items}:
                    raise ValueError(f"{key}/{word} 重点与已有标注冲突或缺少对应词性")
                for item in items:
                    if item["pos"] in selected:
                        item["focus"] = selected[item["pos"]]
                verify_focus(key, word, items)
            elif (key, word) not in old and not row["trans"][0].get("focus"):
                mark(row, votes)
            for field in ("sentences", "exam", "exams"):
                row.pop(field, None)
    return {k: list(rows.values()) for k, rows in books.items()}, ids


def balanced_notes(text):
    """按嵌套顺序检查括注，防止缺失的右括号让后续义项被播放器当成说明。"""
    pairs = {"(": ")", "（": "）", "[": "]", "【": "】"}
    expected = []
    for char in text:
        if char in pairs:
            expected.append(pairs[char])
        elif char in pairs.values() and (not expected or expected.pop() != char):
            return False
    return not expected


def verify_focus(book, word, items):
    """按播放器的显示顺序核对标注，防止错误的标注在客户端悄悄回退到默认义项。"""
    focus = [s for item in items for s in item.get("focus", [])]
    if not 1 <= len(focus) <= 2 or len(set(focus)) != len(focus):
        raise ValueError(f"{book}/{word} 重点数量错误或重复：{focus}")
    for item in items:
        marked = item.get("focus", [])
        found = []
        for sense in item["tran"].split("；"):
            if not balanced_notes(sense):
                raise ValueError(f"{book}/{word} 释义括号不配对：{sense}")
            head = sense if sense in marked else without_note(sense)
            if head in marked and head not in found:
                found.append(head)
        if found != marked:
            raise ValueError(f"{book}/{word} 重点与原文或顺序不符：{marked}")
    for sense in focus:
        if (not CHINESE.search(gloss(sense)) or META_NOTE.search(sense)
                or re.fullmatch(r"[（(]([^（）()]+)[）)]\1", sense)
                or sense in {"人名", "姓氏", "专名", "非标准拼写", "疑似拼写错误", "非标准词", "作为前缀"}
                or re.search(r'[。：“”"<>\t*〈〉]|例句|亦可作动词|[（(](?:名词|形容词|动词|副词)[)）]', sense)):
            raise ValueError(f"{book}/{word} 重点混入说明或无有效释义：{sense}")
    return len(focus)


def verify(path, books, ids):
    with closing(sqlite3.connect(path)) as db:
        if db.execute("PRAGMA integrity_check").fetchone()[0] != "ok":
            raise ValueError("数据库完整性检查失败")
        for key, expected in books.items():
            rows = db.execute("SELECT id, word_lower, trans_json FROM catalog_words "
                              "WHERE dict_key=? ORDER BY seq_index", (key,)).fetchall()
            if [r[1] for r in rows] != [key_for(w) for w in expected]:
                raise ValueError(f"{key} 词条缺失或顺序改变")
            count = 0
            for ident, word, raw in rows:
                if ids[key, word] != ident:
                    raise ValueError(f"{key}/{word} 旧 ID 已改变")
                count += verify_focus(key, word, json.loads(raw))
            print(f"{key}: {len(rows)} 词，{count} 个重点")


def main():
    index, source = load_source()
    samples = json.loads((ROOT / "sample_dict.json").read_bytes())["books"]
    for key, rows in source.items():
        if len(rows) != index[key]["count"]:
            raise ValueError(f"{key} 源词数与索引不符")
    corrections = json.loads((ROOT / "headword_corrections.json").read_bytes())
    focus_by_book = json.loads((ROOT / "reviewed_focus.json").read_bytes())
    books, ids = prepare_books(source, samples, corrections=corrections, focus_by_book=focus_by_book)
    for key, rows in books.items():
        missing = REVIEWED.get(key, {}).keys() - {key_for(row) for row in rows}
        if missing:
            raise ValueError(f"{key} 修订表存在未匹配的单词 {sorted(missing)}")
    ASSET.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=CACHE.parent) as tmp:
        path = Path(tmp) / ASSET.name
        stats = write_database([(k, index[k]["name"], v) for k, v in books.items()], path, reserved_ids=ids)
        verify(path, books, ids)
        path.replace(ASSET)
        print(stats, ASSET)


if __name__ == "__main__":
    main()
