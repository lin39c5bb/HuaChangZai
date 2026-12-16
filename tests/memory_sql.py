"""Run with python tests/memory_sql.py. Exercises the SQL shipped in the Kotlin sources."""
import re
import sqlite3
import unittest
from pathlib import Path


MEMORY = Path(__file__).resolve().parents[1] / 'app/src/main/java/com/tingban/app/memory'


def source(name):
    return (MEMORY / (name + '.kt')).read_text(encoding='utf-8')


def sql(text, prefix):
    return next(value for value in re.findall(r'"""(.*?)"""', text, re.S) if value.startswith(prefix))


class MemorySQL(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(':memory:')
        self.addCleanup(self.db.close)
        store = source('MemoryStore')
        # Follow the v1 -> v2 -> v3 -> v4 schema migration chain.
        for stage in ('onCreate', 'createEpisodes', 'upgradeToThree', 'onUpgrade'):
            body = store.split('fun ' + stage + '(', 1)[1].split('\n    }', 1)[0]
            for match in re.finditer(r'db.execSQL\(("""|\")(.*?)\1', body, re.S):
                statement = match.group(2)
                if '?' not in statement:
                    self.db.execute(statement)
            if stage == 'onCreate':
                self.db.executemany('INSERT INTO messages(role,body,date) VALUES (?,?,date("now"))', [
                    ('user', '星期五复诊，阿玲陪我去'), ('assistant', '星期五复诊'),
                    ('user', '星期五复诊'), ('user', '星期五复诊'), ('user', '更正复诊日期')])
            if stage == 'createEpisodes':
                for i in (1, 3, 4):
                    self.db.execute("INSERT INTO episodes(id,title,detail,source,kind) VALUES (?,'复诊','星期五',?,'episode')", (i, i))
                    self.db.execute('INSERT INTO evidence VALUES (?,?)', (i, i))
        self.edits = source('Episodes')

    def search(self, *terms):
        retrieval = source('Retrieval')
        live = self.edits.split('const val LIVE = "')[1].split('"')[0]
        extra = sql(retrieval, '(instr(m.body')
        uncovered = ' OR '.join(extra.replace('$term', '?' + str(i+1)) for i in range(len(terms)))
        raw = sql(retrieval, 'UNION ALL').replace('$uncovered', uncovered)
        match = ' OR '.join(['instr(snippet, ?) > 0'] * len(terms))
        query = sql(retrieval, 'WITH live').replace('$LIVE', live).replace('$match', match).replace('$raw', raw)
        return [row[0] for row in self.db.execute(query, (*terms, 8))]

    def test_partial_coverage(self):
        self.assertEqual(self.search('阿玲'), ['M1'])
        self.assertEqual(self.search('复诊'), ['E4', 'E3', 'E1'])
        self.assertEqual(self.search('复诊', '阿玲'), ['E4', 'E3', 'E1', 'M1'])

    def test_withdraw_sources_and_reopen(self):
        self.db.execute("UPDATE memory SET summary='星期五', overview='星期五', summarized=4")
        for i in (1, 3, 4):
            self.db.execute(sql(self.edits, 'UPDATE messages SET hidden'), (i, i))
            self.db.execute(sql(self.edits, 'UPDATE episodes SET active=0'), (None, 'forget_memory', i))
        self.db.execute("INSERT INTO message_redactions VALUES (1,'阿玲陪我去')")
        self.db.execute('UPDATE messages SET hidden=0 WHERE id=1')
        self.db.execute(sql(self.edits, 'UPDATE memory SET generation'))
        self.db.commit()
        restored = sqlite3.connect(':memory:')
        self.addCleanup(restored.close)
        self.db.backup(restored)
        self.db = restored
        self.assertEqual(self.search('星期五'), [])
        self.assertEqual(self.search('阿玲'), ['M1'])
        self.assertEqual(restored.execute('SELECT generation,summary_dirty,overview_dirty,summary,overview FROM memory').fetchone(), (1,1,1,'',''))
        self.assertEqual(restored.execute('SELECT body FROM visible_messages WHERE id<=4').fetchall(), [('阿玲陪我去',)])
        self.assertEqual(restored.execute('SELECT count(*) FROM messages').fetchone(), (5,))

    def test_correction_and_stale_overview(self):
        snapshot = self.db.execute('SELECT generation FROM memory').fetchone()[0]
        self.db.execute("UPDATE episodes SET category='plan', uses=3 WHERE id=1")
        replacement = self.db.execute(sql(self.edits, 'INSERT INTO episodes'),
            ('明确修订', '星期六复诊', 'correct_memory', 5, None, 'event', 5)).lastrowid
        for i in (1, 3, 4):
            self.db.execute(sql(self.edits, 'UPDATE episodes SET revision_group'), (i, i, i, replacement))
            self.db.execute(sql(self.edits, 'UPDATE episodes SET active=0'), (replacement, 'correct_memory', i))
            self.db.execute(sql(self.edits, 'UPDATE messages SET hidden'), (i, i))
        self.db.execute(sql(self.edits, 'UPDATE memory SET generation'))
        self.assertEqual(self.search('星期五'), [])
        self.assertEqual(self.search('复诊'), [f'E{replacement}'])
        self.assertEqual(self.db.execute('SELECT revision_group,uses FROM episodes WHERE id=?',
                                         (replacement,)).fetchone(), (1, 3))
        self.assertNotEqual(snapshot, self.db.execute('SELECT generation FROM memory').fetchone()[0])
        publish = sql(source('Compaction'), 'UPDATE memory SET overview=?')
        stale = self.db.execute(publish, ('星期五', 'old', 4, snapshot))
        self.assertEqual(stale.rowcount, 0)
        self.assertEqual(self.db.execute('SELECT overview,overview_dirty FROM memory').fetchone(), ('', 1))
        current = self.db.execute(publish, ('星期六', 'new', replacement, snapshot + 1))
        self.assertEqual(current.rowcount, 1)
        self.assertEqual(self.db.execute('SELECT overview,overview_dirty FROM memory').fetchone(), ('星期六', 0))

    def test_usage_and_ranking(self):
        update = sql(source('Retrieval'), 'UPDATE episodes SET hits')
        for _ in range(2):
            self.db.execute(update, (5, 1, 5))
        self.assertEqual(self.db.execute('SELECT hits,uses FROM episodes WHERE id=1').fetchone(), (1,0))
        self.db.execute("UPDATE episodes SET category='relation',source_updated_at=1 WHERE id=1")
        ranked = sql(source('Overview'), 'WITH recent').replace('$RECENT_SLOTS','16').replace('$MAX_CANDIDATES','128')
        self.assertEqual(self.db.execute(ranked).fetchone()[0], 1)


if __name__ == '__main__':
    unittest.main()
