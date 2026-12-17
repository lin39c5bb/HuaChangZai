import re
import sqlite3
import unittest
from pathlib import Path

MEMORY = Path(__file__).resolve().parents[1] / 'app/src/main/java/cn/huachangzai/app/memory'

def source(name):
    return (MEMORY / (name + '.kt')).read_text(encoding='utf-8')

def sql(text, prefix):
    return next(value for value in re.findall(r'"""(.*?)"""', text, re.S) if value.startswith(prefix))

class MemorySQL(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(':memory:')
        self.addCleanup(self.db.close)
        store = source('MemoryStore')
        body = store.split('fun onCreate(', 1)[1].split('\n    }', 1)[0]
        for match in re.finditer(r'db.execSQL\(("""|"|\\")(.*?)\1', body, re.S):
            statement = match.group(2)
            if '?' not in statement:
                self.db.execute(statement)
        self.db.executemany('INSERT INTO messages(role,body,date) VALUES (?,?,date("now"))', [
            ('user', '星期五复诊，阿玲陪我去'), ('assistant', '星期五复诊'),
            ('user', '星期五复诊'), ('user', '星期五复诊'), ('user', '更正复诊日期')])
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

    def test_call_upgrade_timeline_and_isolation(self):
        store = source('MemoryStore')
        migration = store.split('fun createCallIndex(', 1)[1].split('\n    }', 1)[0]
        for _, statement in re.findall(r'db.execSQL\(("""|")(.*?)\1', migration, re.S):
            self.db.execute(statement)
        timeline = sql(store, 'SELECT id,role,body,photo,audio,date,NULL')
        self.assertEqual(len(self.db.execute(timeline, (200,)).fetchall()), 5)
        self.db.executemany('INSERT INTO calls(session,started,ended) VALUES (?,100,856)', [('a',), ('b',)])
        self.db.executemany('INSERT INTO call_messages(message,session) VALUES (?,?)',
                            [(1, 'a'), (2, 'a'), (4, 'b')])
        rows = self.db.execute(timeline, (200,)).fetchall()
        self.assertEqual([r[0] for r in rows], [5, 4, 3, 1])
        self.assertEqual(rows[-1][6:], ('a', 756))
        daily = re.search(r'"(SELECT \$MESSAGE_COLUMNS FROM visible_messages WHERE id > [^"]+)"', store)[1]
        self.assertEqual(list(self.db.execute(daily.replace('$MESSAGE_COLUMNS', 'id'), (0, 100))), [(3,), (5,)])
        pending = sql(source('Compaction'), 'SELECT session,datetime(started')
        self.assertEqual([row[0] for row in self.db.execute(pending, ('a', '0'))], ['b'])
        visible = sql(source('Calls'), 'SELECT v.id,v.role')
        archive = sql(source('Calls'), 'SELECT m.id,m.role')
        self.db.execute("UPDATE call_messages SET played_ms=2000,duration_ms=8000,heard=3 WHERE message=2")
        self.assertEqual(self.db.execute(archive, ('a',)).fetchall()[1][-3:], (3, 2000, 8000))
        self.assertEqual(self.db.execute(visible, ('a', '0')).fetchall()[1][-3:], (2000, 8000, 3))
        self.db.execute("UPDATE call_messages SET processed=1 WHERE session='a'")
        self.assertEqual(list(self.db.execute(visible, ('a', '1'))), [])
        self.assertEqual(len(list(self.db.execute(visible, ('a', '0')))), 2)
        self.db.execute('UPDATE memory SET cutoff=2')
        self.assertEqual(list(self.db.execute(visible, ('a', '0'))), [])
        self.assertEqual(len(list(self.db.execute(archive, ('a',)))), 2)

    def test_retry_isolation_and_diagnostics_after_upgrade(self):
        self.db.execute('CREATE TABLE calls(session TEXT PRIMARY KEY, started INTEGER, title TEXT, summary TEXT, generation INTEGER)')
        self.db.execute('CREATE TABLE call_messages(message INTEGER PRIMARY KEY, session TEXT, processed INTEGER DEFAULT 0)')
        self.db.executemany("INSERT INTO calls VALUES (?, ?, '复诊', '星期五', 0)", [('older', 10), ('newer', 20)])
        self.db.executemany('INSERT INTO call_messages(message,session) VALUES (?,?)',
                            [(1, 'older'), (2, 'older'), (3, 'newer')])
        for statement in re.findall(r'db.execSQL\("(ALTER TABLE calls ADD COLUMN [^"]+)"', source('MemoryStore')):
            self.db.execute(statement)
        pending = sql(source('Compaction'), 'SELECT session,datetime')
        fail = sql(source('Compaction'), 'UPDATE calls SET failures=failures+1')

        def queue(manual='0'):
            return [row[0] for row in self.db.execute(pending, ('', manual))]

        self.assertEqual(queue(), ['newer', 'older'])
        for delay in (30, 120, 0):
            self.db.execute(fail, ('无效 JSON', 'newer'))
            self.assertEqual(queue(), ['older'])
            self.assertEqual(queue('1'), ['newer', 'older'])
            wait = self.db.execute("SELECT max(0,retry_at-strftime('%s','now')) FROM calls WHERE session='newer'").fetchone()[0]
            self.assertIn(wait, (delay, delay - 1))
            self.db.execute("UPDATE calls SET retry_at=0 WHERE session='newer'")
        self.db.execute("UPDATE call_messages SET processed=1 WHERE session='older'")
        self.assertEqual(queue(), [])
        self.assertEqual(queue('1'), ['newer'])
        rows = self.db.execute(sql(source('CallDiagnostics'), 'SELECT session, datetime'), (5, 0)).fetchall()
        self.assertEqual((rows[0][5], rows[0][7], rows[0][8]), (3, '无效 JSON', 1))
        self.assertEqual(rows[1][-1], 0)
        linked = sql(source('CallDiagnostics'), 'SELECT e.id,e.title')
        self.assertEqual(self.db.execute(linked, ('older',)).fetchall(), [(1, '复诊', 'M1', '星期五')])
        self.db.execute('UPDATE episodes SET active=0 WHERE id=1')
        self.assertEqual(self.db.execute(linked, ('older',)).fetchall(), [])

    def test_overview_refresh_preserves_unfinished_compaction(self):
        self.db.execute('UPDATE memory SET target=4, extraction_target=3')
        self.db.execute(sql(source('Compaction'), 'UPDATE memory SET overview=?'), ('更新', 'hash', 4, 0))
        self.assertEqual(self.db.execute('SELECT overview, target, extraction_target FROM memory').fetchone(), ('更新', 4, 3))

    def test_partial_coverage(self):
        self.assertEqual(self.search('阿玲'), ['M1'])
        self.assertEqual(self.search('复诊'), ['E4', 'E3', 'E1'])
        self.assertEqual(self.search('复诊', '阿玲'), ['E4', 'E3', 'E1', 'M1'])

    def test_withdraw_sources_and_reopen(self):
        self.db.execute("UPDATE memory SET summary='星期五', overview='星期五', summarized=4")
        for i in (1, 3, 4):
            self.db.execute("UPDATE messages SET hidden=1 WHERE id=?", (i,))
            self.db.execute("UPDATE episodes SET active=0 WHERE source=?", (i,))
        self.db.execute("INSERT INTO message_redactions VALUES (1,'阿玲陪我去')")
        self.db.execute('UPDATE messages SET hidden=0 WHERE id=1')
        self.db.execute("UPDATE memory SET generation=generation+1, cutoff=0, summarized=0, extracted=0, target=0, extraction_target=0, summary_dirty=1, overview_dirty=1, summary='', overview='', overview_hash='', indexed_id=0")
        self.db.commit()
        restored = sqlite3.connect(':memory:')
        self.addCleanup(restored.close)
        self.db.backup(restored)
        self.db = restored
        self.assertEqual(self.search('星期五'), [])
        self.assertEqual(self.search('阿玲'), ['M1'])
        self.assertEqual(restored.execute('SELECT generation,summary_dirty,overview_dirty,summary,overview FROM memory').fetchone(), (1,1,1,'',''))
        self.assertEqual(restored.execute('SELECT body FROM visible_messages WHERE id=1').fetchall(), [('阿玲陪我去',)])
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
        self.assertEqual(self.db.execute('SELECT revision_group,uses FROM episodes WHERE id=?', (replacement,)).fetchone(), (1, 3))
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
