#!/usr/bin/env python3
"""SQLite FTS5 bridge for Butler memory system.
Usage: python3 sqlite_bridge.py <db_path> <command> [args...]
Commands: init, store_session, store_message, store_note, store_skill,
          search, recall, list_sessions, get_session, get_note, list_skills,
          delete_session, stats
Input is read from stdin (one arg per line for complex values).
"""
import sys, json, os, sqlite3

DB = None

def get_db(path):
    global DB
    if DB is None:
        DB = sqlite3.connect(path)
        DB.row_factory = sqlite3.Row
    return DB

def init(db):
    c = db.cursor()
    c.executescript("""
        CREATE TABLE IF NOT EXISTS sessions (
            id TEXT PRIMARY KEY,
            created_at TEXT DEFAULT (datetime('now')),
            updated_at TEXT DEFAULT (datetime('now')),
            metadata TEXT DEFAULT '{}'
        );
        CREATE TABLE IF NOT EXISTS messages (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            session_id TEXT NOT NULL,
            role TEXT NOT NULL,
            content TEXT NOT NULL,
            created_at TEXT DEFAULT (datetime('now')),
            FOREIGN KEY (session_id) REFERENCES sessions(id)
        );
        CREATE VIRTUAL TABLE IF NOT EXISTS messages_fts USING fts5(
            content, tokenize='porter'
        );
        CREATE VIRTUAL TABLE IF NOT EXISTS notes_fts USING fts5(
            content, tokenize='porter'
        );
        CREATE TABLE IF NOT EXISTS notes (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            content TEXT NOT NULL,
            tags TEXT DEFAULT '',
            source TEXT DEFAULT 'user',
            created_at TEXT DEFAULT (datetime('now'))
        );
        CREATE TABLE IF NOT EXISTS skills (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            name TEXT UNIQUE NOT NULL,
            description TEXT,
            prompt TEXT NOT NULL,
            created_at TEXT DEFAULT (datetime('now')),
            version INTEGER DEFAULT 1
        );
    """)
    db.commit()
    return {"ok": True}

def store_session(db, session_id, messages_json, metadata_json):
    c = db.cursor()
    c.execute("INSERT OR REPLACE INTO sessions (id, metadata) VALUES (?, ?)",
              (session_id, metadata_json))
    msgs = json.loads(messages_json)
    for msg in msgs:
        c.execute("INSERT INTO messages (session_id, role, content) VALUES (?, ?, ?)",
                  (session_id, msg.get("role", "user"), msg.get("content", "")))
        c.execute("INSERT INTO messages_fts (content) VALUES (?)",
                  (msg.get("content", ""),))
    db.commit()
    return {"ok": True, "session": session_id, "messages": len(msgs)}

def store_message(db, session_id, role, content):
    c = db.cursor()
    c.execute("INSERT OR IGNORE INTO sessions (id) VALUES (?)", (session_id,))
    c.execute("INSERT INTO messages (session_id, role, content) VALUES (?, ?, ?)",
              (session_id, role, content))
    c.execute("INSERT INTO messages_fts (content) VALUES (?)", (content,))
    c.execute("UPDATE sessions SET updated_at = datetime('now') WHERE id = ?", (session_id,))
    db.commit()
    return {"ok": True}

def store_note(db, content, metadata_json):
    meta = json.loads(metadata_json) if isinstance(metadata_json, str) else metadata_json
    c = db.cursor()
    c.execute("INSERT INTO notes (content, tags, source) VALUES (?, ?, ?)",
              (content, meta.get("tags", ""), meta.get("source", "user")))
    c.execute("INSERT INTO notes_fts (content) VALUES (?)", (content,))
    db.commit()
    return {"ok": True, "id": c.lastrowid}

def store_skill(db, name, description, prompt):
    c = db.cursor()
    c.execute("""
        INSERT INTO skills (name, description, prompt)
        VALUES (?, ?, ?)
        ON CONFLICT(name) DO UPDATE SET
            description=excluded.description,
            prompt=excluded.prompt,
            version=version+1
    """, (name, description, prompt))
    db.commit()
    return {"ok": True}

def search(db, query, limit=5):
    c = db.cursor()
    c.execute("""
        SELECT m.session_id, m.content, m.created_at, rank
        FROM messages_fts
        JOIN messages m ON messages_fts.rowid = m.id
        WHERE messages_fts MATCH ?
        ORDER BY rank
        LIMIT ?
    """, (query, int(limit)))
    results = [{"session": r["session_id"], "snippet": r["content"][:200],
                "time": r["created_at"]} for r in c.fetchall()]
    return results

def recall(db, query, limit=5):
    c = db.cursor()
    c.execute("""
        SELECT n.id, n.content, n.tags, n.created_at, rank
        FROM notes_fts
        JOIN notes n ON notes_fts.rowid = n.id
        WHERE notes_fts MATCH ?
        ORDER BY rank
        LIMIT ?
    """, (query, int(limit)))
    results = [{"id": r["id"], "content": r["content"], "tags": r["tags"],
                "time": r["created_at"]} for r in c.fetchall()]
    return results

def list_sessions(db, limit=20):
    c = db.cursor()
    c.execute("""
        SELECT s.id, s.created_at, s.updated_at,
               (SELECT COUNT(*) FROM messages WHERE session_id = s.id) as msg_count
        FROM sessions s
        ORDER BY s.updated_at DESC
        LIMIT ?
    """, (int(limit),))
    return [dict(r) for r in c.fetchall()]

def get_session(db, session_id):
    c = db.cursor()
    c.execute("SELECT role, content, created_at FROM messages WHERE session_id = ? ORDER BY id", (session_id,))
    return [dict(r) for r in c.fetchall()]

def get_note(db, note_id):
    c = db.cursor()
    c.execute("SELECT * FROM notes WHERE id = ?", (int(note_id),))
    r = c.fetchone()
    return dict(r) if r else None

def list_skills(db):
    c = db.cursor()
    c.execute("SELECT name, description, version, created_at FROM skills ORDER BY created_at DESC")
    return [dict(r) for r in c.fetchall()]

def delete_session(db, session_id):
    c = db.cursor()
    # Delete FTS entries first
    c.execute("""
        DELETE FROM messages_fts WHERE rowid IN
        (SELECT id FROM messages WHERE session_id = ?)
    """, (session_id,))
    c.execute("DELETE FROM messages WHERE session_id = ?", (session_id,))
    c.execute("DELETE FROM sessions WHERE id = ?", (session_id,))
    db.commit()
    return {"ok": True}

def stats(db):
    c = db.cursor()
    c.execute("SELECT COUNT(*) as c FROM sessions")
    sessions = c.fetchone()["c"]
    c.execute("SELECT COUNT(*) as c FROM messages")
    messages = c.fetchone()["c"]
    c.execute("SELECT COUNT(*) as c FROM notes")
    notes = c.fetchone()["c"]
    c.execute("SELECT COUNT(*) as c FROM skills")
    skills = c.fetchone()["c"]
    return {"sessions": sessions, "messages": messages, "notes": notes, "skills": skills}

COMMANDS = {
    "init": init,
    "store_session": store_session,
    "store_message": store_message,
    "store_note": store_note,
    "store_skill": store_skill,
    "search": search,
    "recall": recall,
    "list_sessions": list_sessions,
    "get_session": get_session,
    "get_note": get_note,
    "list_skills": list_skills,
    "delete_session": delete_session,
    "stats": stats,
}

def main():
    if len(sys.argv) < 3:
        print("Usage: sqlite_bridge.py <db_path> <command>")
        sys.exit(1)

    db_path = sys.argv[1]
    command = sys.argv[2]
    args = sys.argv[3:]

    # Read additional args from stdin if needed
    if not args:
        stdin_data = sys.stdin.read().strip()
        if stdin_data:
            args = stdin_data.split("\n")

    db = get_db(db_path)
    func = COMMANDS.get(command)
    if not func:
        print(json.dumps({"error": f"Unknown command: {command}"}))
        sys.exit(1)

    try:
        result = func(db, *args)
        print(json.dumps(result))
    except Exception as e:
        print(json.dumps({"error": str(e)}))
        sys.exit(1)

if __name__ == "__main__":
    main()
