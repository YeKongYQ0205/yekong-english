"""在无模拟器的 CI 上用 Room 导出的 SQL 验证用户库约束。"""
import json
import sqlite3
import unittest
from pathlib import Path


SCHEMAS = (Path(__file__).resolve().parents[1] / "app" / "schemas"
           / "io.github.wordbar.data.user.UserDatabase")


class UserDatabaseTest(unittest.TestCase):
    def setUp(self):
        latest = max(SCHEMAS.glob("*.json"), key=lambda p: int(p.stem))
        schema = json.loads(latest.read_text(encoding="utf-8"))["database"]
        self.db = sqlite3.connect(":memory:")
        self.addCleanup(self.db.close)
        for entity in schema["entities"]:
            for item in [entity, *entity.get("indices", [])]:
                self.db.execute(item["createSql"].replace("${TABLE_NAME}", entity["tableName"]))

    def test_book_progress_is_unique_per_book_and_word(self):
        insert = """INSERT INTO book_progress
                    (dict_key, word_lower, learned_millis, last_reviewed_millis, seen_count)
                    VALUES (?, ?, 0, 0, 1)"""
        self.db.executemany(insert, [("a", "port"), ("b", "port"), ("a", "bay"), ("", "port")])
        with self.assertRaises(sqlite3.IntegrityError):
            self.db.execute(insert, ("a", "port"))

    def test_book_daily_is_unique_per_book_and_day(self):
        insert = """INSERT INTO book_daily
                    (dict_key, date_key, learned_count, reviewed_count, study_seconds, shown_count)
                    VALUES (?, ?, 1, 0, 10, 1)"""
        self.db.executemany(insert, [
            ("a", "2026-12-01"), ("b", "2026-12-01"), ("a", "2026-12-02"),
        ])
        with self.assertRaises(sqlite3.IntegrityError):
            self.db.execute(insert, ("a", "2026-12-01"))

    def test_global_progress_can_be_looked_up_by_learned_date(self):
        indexed = self.db.execute("""
            SELECT 1 FROM pragma_index_list('word_progress') AS idx
            JOIN pragma_index_info(idx.name) AS col
            WHERE col.seqno = 0 AND col.name = 'learned_date'
        """).fetchone()
        self.assertIsNotNone(indexed, "全局学习记录缺少以 learned_date 开头的索引")
