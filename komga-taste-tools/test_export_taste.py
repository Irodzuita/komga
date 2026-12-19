import json
from pathlib import Path
import sqlite3
import tempfile
import unittest
from export_taste import atomic_write, catalog_rows, make_export


class ExportTest(unittest.TestCase):
    def test_catalog_scope_and_payload(self):
        with tempfile.TemporaryDirectory() as directory:
            base = Path(directory)
            dbpath = base / 'catalog.sqlite'
            db = sqlite3.connect(dbpath)
            db.executescript("""
                CREATE TABLE book(id TEXT, library_id TEXT, deleted_date TEXT, title TEXT);
                CREATE TABLE media(book_id TEXT, page_count INTEGER);
                CREATE TABLE book_metadata_tag(book_id TEXT, tag TEXT);
                INSERT INTO book VALUES ('short','in',null,'Private'),('long','in',null,'Private'),
                  ('unknown','in',null,'Private'),('bad','in',null,'Private'),
                  ('gone','in','now','Private'),('other','out',null,'Private');
                INSERT INTO media VALUES ('short',20),('long',140),('bad',21);
                INSERT INTO book_metadata_tag VALUES ('short','Top'),('short','Nice'),
                  ('short','Ignore'),('short','Avoid'),('short','Mild'),('short','top');
            """)
            db.close()
            rows = catalog_rows(dbpath, ['in'])
            self.assertEqual(set(rows), {'short', 'long', 'unknown', 'bad'})
            data = make_export(rows, {'short':1.5,'long':1.55,'bad':-1.3},
                               {'top':3,'nice':2,'ignore':0,'avoid':-2,'mild':-1}, 10)
            self.assertEqual(data['recommendedBookIds'], ['short','long'])
            self.assertEqual(data['books']['short'], dict(decision='GOOD', matchPercent=None,
                             preferredTags=['Top','Nice'], dislikedTags=['Avoid']))
            self.assertEqual(data['books']['unknown']['decision'], 'UNSURE')
            self.assertEqual(data['books']['bad']['decision'], 'BAD')
            dst = base / 'out.json'
            atomic_write(dst, {'old': True})
            atomic_write(dst, data)
            self.assertEqual(json.loads(dst.read_text(encoding='utf-8')), data)
            self.assertNotIn('Private', dst.read_text(encoding='utf-8'))
            self.assertEqual(list(base.glob('.taste-*')), [])


if __name__ == '__main__':
    unittest.main()
