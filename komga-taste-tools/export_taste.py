"""Export local, advisory Komga taste scores; never changes the catalog."""
import argparse
from contextlib import closing
import json
import math
import os
from pathlib import Path
import sqlite3
import sys
import tempfile
import unicodedata


def normalize(tag):
    return ' '.join(unicodedata.normalize('NFKC', tag).strip().casefold().split())


def readonly(path):
    return sqlite3.connect(path.resolve().as_uri() + '?mode=ro', uri=True)


def catalog_rows(path, libraries):
    placeholders = ','.join('?' for _ in libraries)
    with closing(readonly(path)) as db:
        db.execute('BEGIN')
        rows = {key: {'pages': pages or 0, 'tags': []}
                for key, pages in db.execute(
                    f'SELECT b.id, m.page_count FROM book b LEFT JOIN media m ON m.book_id=b.id '
                    f'WHERE b.deleted_date IS NULL AND b.library_id IN ({placeholders})', libraries)}
        for key, tag in db.execute(
            f'SELECT t.book_id,t.tag FROM book_metadata_tag t JOIN book b ON b.id=t.book_id '
            f'WHERE b.deleted_date IS NULL AND b.library_id IN ({placeholders}) ORDER BY t.tag', libraries):
            if tag and normalize(tag):
                rows[key]['tags'].append(tag)
    return rows


def make_export(rows, margins, prefs, limit):
    books, recommended = {}, []
    for key, row in rows.items():
        margin = margins.get(key)
        # Heuristic abstention threshold on uncalibrated model margins, not probability.
        decision = ('GOOD' if margin >= 1.1 else 'BAD' if margin <= -1.1 else 'UNSURE'
                    ) if margin is not None and math.isfinite(margin) else 'UNSURE'
        distinct = {}
        for tag in row['tags']:
            distinct.setdefault(normalize(tag), tag)
        preferred = sorted((k for k in distinct if prefs.get(k) in (2, 3)),
                           key=lambda k: (-prefs[k], k))
        disliked = sorted(k for k in distinct if prefs.get(k) == -2)
        books[key] = dict(decision=decision, matchPercent=None,
                          preferredTags=[distinct[k] for k in preferred],
                          dislikedTags=[distinct[k] for k in disliked])
        if decision == 'GOOD':
            # Soft tie-break: longer books can still win based on fit.
            adjustment = 0.15 * max(0, math.log2((row['pages'] + 1) / 41))
            recommended.append((-(margin - adjustment), key))
    return dict(books=books, recommendedBookIds=[key for _, key in sorted(recommended)[:limit]])


def score(rows, ranker, review_root):
    import joblib
    import numpy as np
    sys.path.insert(0, str(review_root.resolve() / 'taste'))
    from book_ranker import features
    artifact = joblib.load(ranker)
    if artifact['protocol'] != 'taste-book-ranker-v1':
        raise ValueError('Unsupported ranker protocol')
    model = artifact['models']['tags_length']
    selector = model.steps[0][1]
    width = 15
    if (len(selector.transformers) != 1 or selector.transformers[0][2] != list(range(width))
            or selector.remainder != 'drop' or selector.n_features_in_ < width):
        raise ValueError('Unexpected metadata selector')
    keys = [key for key, row in rows.items() if row['pages'] > 0]
    if not keys:
        return {}
    x = np.stack([features(rows[key], artifact['tag_preferences']) for key in keys])
    if x.shape[1] != width:
        raise ValueError('Unexpected book feature width')
    margins = model.decision_function(np.pad(x, ((0,0), (0,selector.n_features_in_-width))))
    return dict(zip(keys, map(float, margins)))


def atomic_write(path, payload):
    fd, temp = tempfile.mkstemp(dir=path.parent, prefix='.taste-', suffix='.json')
    try:
        with os.fdopen(fd, 'w', encoding='utf-8') as stream:
            json.dump(payload, stream, ensure_ascii=False, allow_nan=False, separators=(',', ':'))
            stream.flush()
            os.fsync(stream.fileno())
        os.replace(temp, path)
    finally:
        Path(temp).unlink(missing_ok=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('catalog', 'preferences', 'review-root', 'ranker', 'output'):
        parser.add_argument('--' + name, required=True, type=Path)
    parser.add_argument('--library-id', action='append', required=True)
    parser.add_argument('--limit', type=int, default=100)
    args = parser.parse_args()
    if args.limit < 1:
        parser.error('--limit must be positive')
    output = args.output.resolve()
    if output in {args.catalog.resolve(), args.preferences.resolve(), args.ranker.resolve()}:
        parser.error('Output must not overwrite an input')
    rows = catalog_rows(args.catalog, args.library_id)
    if not rows:
        parser.error('No live books found in the selected libraries')
    with closing(readonly(args.preferences)) as db:
        prefs = {normalize(k): v for k, v in db.execute('SELECT tag,score FROM tag_vote')}
    payload = make_export(rows, score(rows, args.ranker, args.review_root), prefs, args.limit)
    atomic_write(output, payload)
    print(f"Exported {len(rows)} books and {len(payload['recommendedBookIds'])} picks")


if __name__ == '__main__':
    main()
