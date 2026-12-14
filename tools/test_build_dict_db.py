"""验证词书转换、预装数据库和随身听使用的重点义项。"""

import json
import sqlite3
import tempfile
import unittest
from contextlib import closing
from pathlib import Path

import sys
sys.path.insert(0, str(Path(__file__).parent))

import build_dict_db


class BuildDictDbTest(unittest.TestCase):
    def test_corrections_keep_original_id_slots_across_books(self):
        from build_full_catalog import prepare_books

        def row(word):
            return {"word": word, "uk": "原音标", "trans": [{"pos": "n", "tran": "示例"}]}

        source = {"TOEIC": [row(w) for w in ("fering", "apf", "swerzky", "offering")],
                  "B": [row("later")]}
        books, ids = prepare_books(source, [], corrections={"TOEIC": {
            "merge": {"fering": "offering"}, "rename": {"apf": "API"},
            "exclude": {"swerzky": "释义无法核实"},
        }})
        self.assertEqual([w["word"] for w in books["TOEIC"]], ["API", "offering"])
        self.assertNotEqual(books["TOEIC"][0].get("uk"), "原音标")
        self.assertEqual(ids, {("TOEIC", "api"): 2, ("TOEIC", "offering"): 4, ("B", "later"): 5})

    def test_bad_correction_cannot_drop_a_word_or_overwrite_a_neighbor(self):
        from build_full_catalog import prepare_books

        source = {"TOEIC": [{"word": w, "trans": [{"pos": "n", "tran": "示例"}]}
                            for w in ("fering", "offering")]}
        for edits in [{"merge": {"fering": "absent"}}, {"rename": {"fering": "offering"}},
                      {"exclude": {"absent": "词书中不存在此词头"}},
                      {"merge": {"fering": "offering"}, "exclude": {"offering": "重复处理"}}]:
            with self.subTest(edits=edits), self.assertRaises(ValueError):
                prepare_books(source, [], corrections={"TOEIC": edits})

    def test_bundled_corrections_preserve_canonical_words_and_remove_corrupt_heads(self):
        asset = Path(__file__).resolve().parents[1] / "app/src/main/assets/databases/word_catalog.db"
        with closing(sqlite3.connect(asset.as_uri() + "?mode=ro", uri=True)) as db:
            rows = {(b, w): (i, json.loads(t)) for b, w, i, t in db.execute(
                "SELECT dict_key, word_lower, id, trans_json FROM catalog_words")}
        self.assertFalse(("IELTS", "groa") in rows)
        self.assertEqual(rows["IELTS", "groan"][0], 38136)
        self.assertEqual(rows["GRE", "groan"][0], 48294)
        for word in ("fering doogle catsby treblant fasttek bizworldcopy cahuaya getitallmusic "
                     "jaan jarvisgibbering jennylovesswimming juiceboy miggins swerzky thaitripping urasic "
                     "autumnfieldcityyhall aybelline apf fect channelsall").split():
            self.assertFalse(("TOEIC", word) in rows, word)
        self.assertFalse(("TOEIC", "fasttek global") in rows)
        for word, expected_id in {"cats": 25231, "google": 27839, "offering": 29816,
                                  "api": 24382, "mont-tremblant": 32969, "zone": 33652}.items():
            self.assertEqual(rows["TOEIC", word][0], expected_id, word)
        for word, pos, first in [
            ("stationary", "adj", "静止的"), ("stationery", "n", "文具"), ("tablecloth", "n", "桌布"),
            ("minutes", "n", "会议记录"), ("offering", "n", "提供的产品或服务"),
            ("api", "abbr", "应用程序编程接口"), ("firm", "n", "公司"), ("don", "v", "穿上"),
        ]:
            item = rows["TOEIC", word][1][0]
            self.assertEqual((item["pos"], item["focus"][0]), (pos, first), word)

    def test_toeic_edits_preserve_focus_in_other_books(self):
        # 同一拼写在不同考试中的首选义可能不同，不能让商务义覆盖其他词书。
        asset = Path(__file__).resolve().parents[1] / "app/src/main/assets/databases/word_catalog.db"
        with closing(sqlite3.connect(asset.as_uri() + "?mode=ro", uri=True)) as db:
            for book, word, expected in [("CET4", "maintenance", ["保持", "维修"]),
                                         ("CET6", "contract", ["缩小", "契约"]),
                                         ("IELTS", "company", ["公司"])]:
                with self.subTest(book=book, word=word):
                    raw, = db.execute("SELECT trans_json FROM catalog_words WHERE dict_key=? AND word_lower=?",
                                      (book, word)).fetchone()
                    self.assertEqual([s for t in json.loads(raw) for s in t.get("focus", [])], expected)

    def test_toeic_has_structured_parts_of_speech_and_no_review_placeholders(self):
        asset = Path(__file__).resolve().parents[1] / "app/src/main/assets/databases/word_catalog.db"
        with closing(sqlite3.connect(asset.as_uri() + "?mode=ro", uri=True)) as db:
            for word, raw in db.execute("SELECT word, trans_json FROM catalog_words WHERE dict_key='TOEIC'"):
                for item in json.loads(raw):
                    self.assertTrue(item["pos"].strip(), word)
                    self.assertNotRegex(item["tran"], r"待核实|非标准连写|原词头|疑为误拼|(?:名词|动词|形容词|副词)[:：]", word)

    def test_bundled_catalog_contains_all_seven_books_with_marked_meanings(self):
        from build_full_catalog import verify_focus

        asset = Path(__file__).resolve().parents[1] / "app/src/main/assets/databases/word_catalog.db"
        expected = {"CET4": 4550, "CET6": 3992, "KaoYan": 5047, "TOEFL": 10367,
                    "TOEIC": 9657, "IELTS": 5274, "GRE": 9984}
        with closing(sqlite3.connect(asset.as_uri() + "?mode=ro", uri=True)) as db:
            self.assertEqual(db.execute("PRAGMA integrity_check").fetchone(), ("ok",))
            self.assertEqual(db.execute("PRAGMA user_version").fetchone(), (6,))
            self.assertEqual(dict(db.execute("SELECT dict_key, word_count FROM dict_books")), expected)
            counts = db.execute("SELECT dict_key, COUNT(*) FROM catalog_words GROUP BY dict_key")
            self.assertEqual(dict(counts), expected)
            for key, word, raw in db.execute("SELECT dict_key, word, trans_json FROM catalog_words"):
                verify_focus(key, word, json.loads(raw))

    def test_name_group_is_visible_but_never_displaces_a_lexical_sense(self):
        from build_full_catalog import prepare_books

        # 整组都是姓名说明，只跳过第一个标签会误读后面的音译。
        books, _ = prepare_books({"A": [{"word": "test", "trans": [
            {"pos": "v", "tran": "测试"},
            {"pos": "n", "tran": "人名；(英)特斯特"},
            {"pos": "adj", "tran": "试验性的"},
        ]}]}, [])
        items = books["A"][0]["trans"]
        self.assertIn("特斯特", items[1]["tran"])
        self.assertEqual([s for item in items for s in item.get("focus", [])], ["测试", "试验性的"])

    def test_short_metadata_is_not_spoken_but_essential_qualifiers_are_kept(self):
        from build_full_catalog import prepare_books

        books, _ = prepare_books({"A": [
            {"word": "bikes", "trans": [{"pos": "n", "tran": "自行车（复数）"}]},
            {"word": "thin", "trans": [{"pos": "adj", "tran": "薄(的)"}]},
        ]}, [])
        self.assertEqual([row["trans"][0]["focus"] for row in books["A"]], [["自行车"], ["薄(的)"]])

    def test_focus_validation_rejects_unreadable_or_misplaced_marks(self):
        from build_full_catalog import verify_focus

        for body, focus in [
            ("里程表)", ["里程表)"]), ("交**点", ["交**点"]), ("人名；阿格", ["人名"]),
            ("通道；使用权", ["使用"]), ("河岸；银行", ["银行", "河岸"]),
            ("设备；器具", ["设备", "设备"]), ("电池（复数）", ["电池（复数）"]),
            ("温哥华（城市名)", ["温哥华"]), ("词条；（说明", ["词条"]),
            ("（电梯）电梯", ["（电梯）电梯"]),
        ]:
            with self.subTest(body=body), self.assertRaisesRegex(ValueError, "A/test"):
                verify_focus("A", "test", [{"pos": "n", "tran": body, "focus": focus}])
        verify_focus("A", "test", [{"pos": "n", "tran": "钙（元素符号 Ca）", "focus": ["钙"]}])
        verify_focus("A", "test", [{"pos": "n", "tran": "河岸；银行（金融机构（商业银行等））",
                                     "focus": ["河岸"]}])

    def test_bundled_focus_uses_meanings_instead_of_labels_and_damaged_text(self):
        asset = Path(__file__).resolve().parents[1] / "app/src/main/assets/databases/word_catalog.db"
        with closing(sqlite3.connect(asset.as_uri() + "?mode=ro", uri=True)) as db:
            for book, word, expected in [
                ("CET4", "give", ["给"]), ("CET6", "peripheral", ["外围的"]),
                ("KaoYan", "argue", ["争论"]), ("TOEFL", "eukaryote", ["真核生物"]),
                ("TOEIC", "capitalization", ["大写"]), ("TOEIC", "respire", ["呼吸"]),
                ("IELTS", "intersection", ["交叉点"]), ("GRE", "odometer", ["里程表"]),
            ]:
                with self.subTest(book=book, word=word):
                    raw, = db.execute("SELECT trans_json FROM catalog_words WHERE dict_key=? AND word_lower=?",
                                      (book, word)).fetchone()
                    self.assertEqual([s for t in json.loads(raw) for s in t.get("focus", [])], expected)

    def test_supplementary_focus_requires_three_books_and_keeps_display_order(self):
        from build_full_catalog import prepare_books

        source = {key: [{"word": "bank", "trans": [{"pos": "n", "tran": "银行；河岸；银行业"}],
                         "sentences": [{"cn": "在河岸边"}], "exam": [{"en": "On the bank."}]}]
                  for key in ("A", "B", "C")}
        two, _ = prepare_books({k: source[k] for k in ("A", "B")}, [])
        self.assertEqual(two["A"][0]["trans"][0]["focus"], ["河岸"])
        three, _ = prepare_books(source, [])
        self.assertEqual(three["A"][0]["trans"][0]["focus"], ["银行", "河岸"])
        self.assertFalse({"sentences", "exam", "exams"}.intersection(three["A"][0]))

    def test_reviewed_duplicate_focus_and_non_speech_labels(self):
        from build_full_catalog import prepare_books

        books, _ = prepare_books({"TOEIC": [
            {"word": "upgrade", "trans": [{"tran": "升级"}]},
            {"word": "demo", "trans": [{"pos": "n", "tran": "[计] 示例 <"}]},
        ]}, [])
        self.assertEqual([s for t in books["TOEIC"][0]["trans"] for s in t.get("focus", [])], ["升级"])
        self.assertEqual(books["TOEIC"][1]["trans"][0]["focus"], ["示例"])

    def test_reviewed_glosses_do_not_speak_usage_notes(self):
        from build_full_catalog import prepare_books

        books, _ = prepare_books({"TOEIC": [
            {"word": "figure", "trans": [{"pos": "n", "tran": "表示数量、统计数据或图表的数字；亦可作动词；意指计算或推断。"}]},
            {"word": "current", "trans": [{"pos": "adj", "tran": "目前的；现行的；电流"}]},
        ]}, [])
        self.assertEqual([[s for item in row["trans"] for s in item.get("focus", [])]
                          for row in books["TOEIC"]], [["数字", "计算"], ["当前的", "电流"]])

    def test_focus_keeps_the_original_explanation_after_a_short_gloss(self):
        from build_full_catalog import prepare_books

        books, _ = prepare_books({"TOEIC": [
            {"word": "trilogy", "trans": [{"pos": "n", "tran": "由三部相关作品组成的作品集"}]},
        ]}, [])
        item = books["TOEIC"][0]["trans"][0]
        self.assertEqual(item["focus"], ["三部曲"])
        self.assertIn("由三部相关作品组成的作品集", item["tran"])

    def test_full_catalog_separates_embedded_pos_and_explanations(self):
        from build_full_catalog import prepare_books

        books, _ = prepare_books({"TOEFL": [
            {"word": "sort", "trans": [{"pos": "n", "tran": "种类v分类"}]},
            {"word": "calcium", "trans": [{"pos": "n", "tran": "钙（化学元素，符号 Ca）"}]},
        ]}, [])
        result = build_dict_db.normalize_words(books["TOEFL"])
        lines = json.loads(result[0]["trans_json"])
        self.assertEqual([(r["pos"], r["focus"]) for r in lines], [("n", ["种类"]), ("v", ["分类"])])
        calcium = json.loads(result[1]["trans_json"])[0]
        self.assertEqual(calcium["focus"], ["钙"])
        self.assertEqual(calcium["tran"], "钙（化学元素，符号 Ca）")

    def test_full_catalog_keeps_ids_across_books_and_uses_context_for_focus(self):
        from build_full_catalog import prepare_books

        # 同一拼写可在不同书中有不同含义。旧版词条的 ID 必须保留给原词。
        source = {
            "A": [{"word": "new", "trans": [{"tran": "新的,新鲜的"}]},
                  {"word": "bank", "trans": [{"pos": "n", "tran": "岸，银行"}],
                   "sentences": [{"en": "a bank", "cn": "一家银行"}]}],
            "B": [{"word": "bank", "trans": [{"pos": "n", "tran": "河岸"}]}],
        }
        old = [{"key": "B", "words": [
            {"word": "bank", "trans": [{"pos": "n", "tran": "岸；堤", "focus": ["堤"]}]},
            {"word": "old", "trans": [{"tran": "旧的", "focus": ["旧的"]}]},
        ]}]
        books, ids = prepare_books(source, old)
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "catalog.db"
            build_dict_db.write_database([(k, k, v) for k, v in books.items()], path, reserved_ids=ids)
            with closing(sqlite3.connect(path)) as db:
                records = db.execute("SELECT id, dict_key, word, trans_json FROM catalog_words ORDER BY id").fetchall()
        self.assertEqual([(r[1], r[2]) for r in records], [
            ("B", "bank"), ("B", "old"), ("A", "new"), ("A", "bank"),
        ])
        meanings = [json.loads(r[3]) for r in records]
        self.assertEqual(meanings[0][0]["focus"], ["堤"])
        self.assertIn("河岸", str(meanings[0]))
        self.assertEqual(meanings[-1][0]["focus"], ["银行"])

    def test_full_catalog_distinguishes_senses_from_notes(self):
        from build_full_catalog import senses

        self.assertEqual(senses("吸收（液体、气体等），理解;领会"), ["吸收（液体、气体等）", "理解", "领会"])
        self.assertEqual(senses("船, 轮船；船舶"), ["船", "轮船", "船舶"])

    def test_compile_source_dir_strips_html_deduplicates_and_creates_indices(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            src_dir = tmp_path / "dict"
            src_dir.mkdir()
            (src_dir / "index.json").write_text(
                json.dumps(
                    {
                        "CET4": {"name": "大学英语四级", "count": 2, "file": "CET4.json"},
                        "CET6": {"name": "大学英语六级", "count": 1, "file": "CET6.json"},
                    },
                    ensure_ascii=False,
                ),
                encoding="utf-8",
            )
            (src_dir / "CET4.json").write_text(
                json.dumps(
                    [
                        {
                            "word": "Abruptly",
                            "us": "ə'brʌptli",
                            "uk": "",
                            "trans": [{"pos": "adv", "tran": "突然地"}],
                            "sentences": [{"en": "Stopped <b>abruptly</b>.", "cn": "突然停下。"}],
                            "exam": [{"en": "Quit <em>abruptly</em>.", "src": "2017.6 阅读"}],
                        },
                        {
                            "word": "abruptly",  # 忽略大小写后与上一条重复
                            "us": "dup",
                            "uk": "",
                            "trans": [{"pos": "adv", "tran": "重复"}],
                            "sentences": [],
                            "exam": [],
                        },
                        {
                            "word": "   ",  # 跳过只有空格的词头
                            "trans": [{"pos": "n", "tran": "无效"}],
                        },
                        {
                            "word": "absorb",
                            "us": "əbˈzɔːrb",
                            "uk": "əbˈzɔːb",
                            "trans": [{"pos": "v", "tran": "吸收"}],
                        },
                    ],
                    ensure_ascii=False,
                ),
                encoding="utf-8",
            )
            (src_dir / "CET6.json").write_text(
                json.dumps(
                    [
                        {
                            "word": "vivid",
                            "us": "",
                            "uk": "ˈvɪvɪd",
                            "trans": [{"pos": "adj", "tran": "生动的"}],
                            "sentences": [],
                            "exam": [],
                        }
                    ],
                    ensure_ascii=False,
                ),
                encoding="utf-8",
            )

            out_db = tmp_path / "word_catalog.db"
            stats = build_dict_db.build_from_source_dir(src_dir, out_db)

            self.assertEqual(stats["books"], 2)
            self.assertEqual(stats["words"], 3)

            conn = sqlite3.connect(out_db)
            try:
                columns = {c[1] for c in conn.execute("PRAGMA table_info(catalog_words)")}
                self.assertTrue(columns.isdisjoint({"sents_json", "exams_json"}))
                self.assertEqual(conn.execute("PRAGMA user_version").fetchone(), (6,))
                books = conn.execute(
                    "SELECT dict_key, name, word_count, sort_order FROM dict_books ORDER BY sort_order"
                ).fetchall()
                self.assertEqual(
                    books,
                    [("CET4", "大学英语四级", 2, 0), ("CET6", "大学英语六级", 1, 1)],
                )

                rows = conn.execute(
                    "SELECT dict_key, seq_index, word, word_lower, us_phonetic, uk_phonetic, trans_json "
                    "FROM catalog_words ORDER BY dict_key, seq_index"
                ).fetchall()
                self.assertEqual(len(rows), 3)
                self.assertEqual(rows[0][1], 0)
                self.assertEqual(rows[0][2], "Abruptly")
                self.assertEqual(rows[0][3], "abruptly")
                self.assertNotIn("Stopped abruptly", str(rows))
                self.assertNotIn("Quit abruptly", str(rows))
                self.assertEqual(rows[1][1], 1)
                self.assertEqual(rows[1][2], "absorb")

                indices = {
                    r[0]
                    for r in conn.execute(
                        "SELECT name FROM sqlite_master WHERE type='index' AND tbl_name='catalog_words'"
                    ).fetchall()
                }
                self.assertIn("idx_catalog_dict_seq", indices)
                self.assertIn("idx_catalog_word_lower", indices)
            finally:
                conn.close()

    def test_compile_sample_file_produces_50_words(self):
        sample_path = Path(__file__).parent / "sample_dict.json"
        with tempfile.TemporaryDirectory() as tmp:
            out_db = Path(tmp) / "word_catalog.db"
            stats = build_dict_db.build_from_sample(sample_path, out_db)
            self.assertEqual(stats["books"], 2)
            self.assertEqual(stats["words"], 50)

            # 七本词书会继承这些词条的 ID 和重点标注。
            with closing(sqlite3.connect(out_db)) as db:
                rows = db.execute("SELECT word, trans_json FROM catalog_words ORDER BY id").fetchall()
            for word, raw in rows:
                with self.subTest(word=word):
                    focus = []
                    for item in json.loads(raw):
                        for sense in item.get("focus", []):
                            self.assertIn(sense, item["tran"].split("；"))
                            focus.append(sense)
                    self.assertIn(len(focus), (1, 2))
                    self.assertEqual(len(set(focus)), len(focus))
                    if word == "access":
                        self.assertEqual(focus, ["使用权", "访问"])

    def test_rejects_stale_focus_in_source(self):
        with self.assertRaisesRegex(ValueError, "access"):
            build_dict_db.normalize_words([
                {"word": "access", "trans": [{"tran": "通道；使用权", "focus": ["使用"]}]}
            ])


if __name__ == "__main__":
    unittest.main()
