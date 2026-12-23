import pathlib
import re
import sqlite3
import unittest

VOICE = pathlib.Path(__file__).resolve().parents[1] / 'gateway/voice'


class InboxTests(unittest.TestCase):
    def test_provider_projection_is_lossless_and_subscription_scoped(self):
        src = (VOICE / 'Inbox.java').read_text()
        projection = re.search(r'"--projection", "([^"]+)"', src)[1]
        self.assertIn('sub_id=" + subscription + " AND type', src)
        where = "sub_id=4 AND type IN (1,2,5) AND _id>"
        order = re.search(r'"--sort", "([^"]+)"', src)[1]
        self.assertIn('"content://sms/inbox"', src)
        db = sqlite3.connect(':memory:')
        self.addCleanup(db.close)
        db.execute('create table sms(_id integer, date integer, address text, body text, sub_id integer, type integer)')
        body = '测试, address=换行\n🙂'
        for idx, sub, kind in [(3, 4, 1), (2, 5, 1), (1, 4, 1), (4, 4, 2), (5, 4, 5), (6, 4, 3)]:
            db.execute('insert into sms values(?, 123, ?, ?, ?, ?)', (idx, 'fixture', body, sub, kind))
        sql = f"select {projection.replace(':', ',')} from sms where {where}? order by {order}24"
        rows = db.execute(sql, (1,)).fetchall()
        self.assertEqual([r[0] for r in rows], [3, 4, 5])
        self.assertEqual(bytes.fromhex(rows[0][3]).decode(), body)
        self.assertEqual(db.execute(sql, (5,)).fetchall(), [])
