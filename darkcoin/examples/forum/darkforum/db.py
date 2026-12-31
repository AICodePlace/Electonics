"""SQLite schema and helpers. One file holds the forum: members, forums, topics, posts, photos, messages, payments."""
import sqlite3
import time
from contextlib import contextmanager

SCHEMA = """
PRAGMA journal_mode = WAL;
CREATE TABLE IF NOT EXISTS users (
    id INTEGER PRIMARY KEY,
    dc_user TEXT NOT NULL UNIQUE,              -- the DarkCoin account ("usr_12"): signing in is "Log in with DarkCoin"
    dc_name TEXT NOT NULL,
    username TEXT UNIQUE COLLATE NOCASE,       -- chosen when joining; NULL until then
    role TEXT NOT NULL DEFAULT 'pending' CHECK (role IN ('pending', 'member', 'admin')),
    vip_until INTEGER NOT NULL DEFAULT 0,
    banned INTEGER NOT NULL DEFAULT 0,
    bio TEXT NOT NULL DEFAULT '',
    created_at INTEGER NOT NULL,
    joined_at INTEGER,                         -- when the joining fee was paid
    last_seen INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS sessions (
    token_hash TEXT PRIMARY KEY,
    user_id INTEGER NOT NULL REFERENCES users(id),
    csrf TEXT NOT NULL,
    expires_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS forums (
    id INTEGER PRIMARY KEY,
    name TEXT NOT NULL,
    description TEXT NOT NULL DEFAULT '',
    position INTEGER NOT NULL DEFAULT 0,
    vip_only INTEGER NOT NULL DEFAULT 0,
    created_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS topics (
    id INTEGER PRIMARY KEY,
    forum_id INTEGER NOT NULL REFERENCES forums(id) ON DELETE CASCADE,
    user_id INTEGER NOT NULL REFERENCES users(id),
    title TEXT NOT NULL,
    pinned INTEGER NOT NULL DEFAULT 0,
    locked INTEGER NOT NULL DEFAULT 0,
    created_at INTEGER NOT NULL,
    last_post_at INTEGER NOT NULL,
    last_user_id INTEGER
);
CREATE INDEX IF NOT EXISTS topics_forum ON topics(forum_id, pinned, last_post_at);
CREATE TABLE IF NOT EXISTS posts (
    id INTEGER PRIMARY KEY,
    topic_id INTEGER NOT NULL REFERENCES topics(id) ON DELETE CASCADE,
    user_id INTEGER NOT NULL REFERENCES users(id),
    body TEXT NOT NULL,
    created_at INTEGER NOT NULL,
    edited_at INTEGER
);
CREATE INDEX IF NOT EXISTS posts_topic ON posts(topic_id, id);
CREATE TABLE IF NOT EXISTS conversations (
    id INTEGER PRIMARY KEY,
    a INTEGER NOT NULL REFERENCES users(id),   -- the lower user id
    b INTEGER NOT NULL REFERENCES users(id),
    started_by INTEGER NOT NULL REFERENCES users(id),
    created_at INTEGER NOT NULL,
    last_at INTEGER NOT NULL,
    UNIQUE (a, b)
);
CREATE TABLE IF NOT EXISTS messages (
    id INTEGER PRIMARY KEY,
    conversation_id INTEGER NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    user_id INTEGER NOT NULL REFERENCES users(id),
    body TEXT NOT NULL,
    created_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS reads (
    conversation_id INTEGER NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
    user_id INTEGER NOT NULL,
    last_read INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (conversation_id, user_id)
);
-- Uploaded media: photos, animated GIFs and videos in posts and messages, a member's album, profile pictures.
CREATE TABLE IF NOT EXISTS photos (
    id TEXT PRIMARY KEY,                       -- random: also the file name
    user_id INTEGER NOT NULL REFERENCES users(id),
    post_id INTEGER REFERENCES posts(id) ON DELETE CASCADE,
    message_id INTEGER REFERENCES messages(id) ON DELETE CASCADE,
    width INTEGER NOT NULL,
    height INTEGER NOT NULL,
    created_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS likes (
    post_id INTEGER NOT NULL REFERENCES posts(id) ON DELETE CASCADE,
    user_id INTEGER NOT NULL REFERENCES users(id),
    created_at INTEGER NOT NULL,
    PRIMARY KEY (post_id, user_id)
);
-- A member tells the admins about a post or a message.
CREATE TABLE IF NOT EXISTS reports (
    id INTEGER PRIMARY KEY,
    user_id INTEGER NOT NULL REFERENCES users(id),
    post_id INTEGER REFERENCES posts(id) ON DELETE CASCADE,
    message_id INTEGER REFERENCES messages(id) ON DELETE CASCADE,
    reason TEXT NOT NULL,
    created_at INTEGER NOT NULL,
    resolved_at INTEGER,
    resolved_by INTEGER
);
-- user_id does not want private messages from blocked_id.
CREATE TABLE IF NOT EXISTS blocks (
    user_id INTEGER NOT NULL REFERENCES users(id),
    blocked_id INTEGER NOT NULL REFERENCES users(id),
    created_at INTEGER NOT NULL,
    PRIMARY KEY (user_id, blocked_id)
);
-- Payments in DarkCoin: the joining fee and VIP. "paid" only once DarkCoin confirms it (return page or webhook).
CREATE TABLE IF NOT EXISTS payments (
    id TEXT PRIMARY KEY,                       -- our reference, sent to DarkCoin as order_ref
    user_id INTEGER NOT NULL REFERENCES users(id),
    kind TEXT NOT NULL CHECK (kind IN ('join', 'vip')),
    amount INTEGER NOT NULL,                   -- cents of DC
    days INTEGER NOT NULL DEFAULT 0,           -- VIP days bought
    dc_payment TEXT,
    status TEXT NOT NULL DEFAULT 'pending' CHECK (status IN ('pending', 'paid')),
    created_at INTEGER NOT NULL,
    paid_at INTEGER
);
CREATE TABLE IF NOT EXISTS settings (key TEXT PRIMARY KEY, value TEXT NOT NULL);
"""


def connect(path: str) -> sqlite3.Connection:
    conn = sqlite3.connect(path, isolation_level=None, check_same_thread=False, timeout=15)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA foreign_keys = ON")
    return conn


# Columns added after the first version: added to an existing database when the forum starts.
COLUMNS = [
    ("photos", "kind", "TEXT NOT NULL DEFAULT 'photo'"),     # photo | gif | video | avatar
    ("photos", "album", "INTEGER NOT NULL DEFAULT 0"),       # 1: in its owner's profile album
    ("photos", "duration", "REAL NOT NULL DEFAULT 0"),       # seconds, for videos
    ("users", "avatar", "TEXT"),                             # photos.id of the profile picture
]


def init(path: str) -> None:
    conn = connect(path)
    conn.executescript(SCHEMA)
    for table, column, ddl in COLUMNS:
        if column not in {r["name"] for r in conn.execute(f"PRAGMA table_info({table})")}:
            conn.execute(f"ALTER TABLE {table} ADD COLUMN {column} {ddl}")
    conn.executescript("""
        CREATE INDEX IF NOT EXISTS photos_post ON photos(post_id);
        CREATE INDEX IF NOT EXISTS photos_message ON photos(message_id);
        CREATE INDEX IF NOT EXISTS photos_album ON photos(user_id, album);
        CREATE INDEX IF NOT EXISTS posts_user ON posts(user_id);
        CREATE INDEX IF NOT EXISTS reports_open ON reports(resolved_at);
    """)
    conn.close()


@contextmanager
def tx(conn: sqlite3.Connection):
    conn.execute("BEGIN IMMEDIATE")
    try:
        yield conn
        conn.execute("COMMIT")
    except BaseException:
        conn.execute("ROLLBACK")
        raise


def now() -> int:
    return int(time.time())
