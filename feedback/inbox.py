"""AirPords local feedback inbox. Python 3.9+ with Pillow."""
import argparse
import base64
from io import BytesIO
from PIL import Image
import json
import os
import re
import sqlite3
import threading
from contextlib import closing
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from uuid import UUID

from mailer import GROUPS, Mailbox, classify, run_worker

DEFAULT_DB = Path.home() / ".local" / "share" / "airpords" / "feedback.sqlite3"
IMAGE_LIMIT = 1024 * 1024
LIMIT = 5 * 1024 * 1024
STATES = ("待处理", "跟进中", "已归档")


def init_db(path):
    path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    with closing(sqlite3.connect(path)) as db:
        db.execute("""CREATE TABLE IF NOT EXISTS feedback (
            id TEXT PRIMARY KEY, received TEXT DEFAULT CURRENT_TIMESTAMP,
            description TEXT NOT NULL, device TEXT NOT NULL, logs TEXT NOT NULL)""")
        if "contact" not in {row[1] for row in db.execute("PRAGMA table_info(feedback)")}:
            db.execute("ALTER TABLE feedback ADD COLUMN contact TEXT NOT NULL DEFAULT ''")
        db.execute("""CREATE TABLE IF NOT EXISTS feedback_images (
            id TEXT NOT NULL, position INTEGER NOT NULL, jpeg BLOB NOT NULL,
            PRIMARY KEY(id, position))""")
        db.execute("""CREATE TABLE IF NOT EXISTS tracking (
            id TEXT PRIMARY KEY, status TEXT NOT NULL)""")
        db.execute("""CREATE TABLE IF NOT EXISTS mail_queue (
            id TEXT PRIMARY KEY, recipient TEXT NOT NULL,
            attempts INTEGER NOT NULL DEFAULT 0, next_attempt INTEGER NOT NULL DEFAULT 0)""")


def decode_image(encoded):
    if not isinstance(encoded, str) or len(encoded) > 4 * ((IMAGE_LIMIT + 2) // 3):
        raise ValueError()
    data = base64.b64decode(encoded, validate=True)
    if len(data) > IMAGE_LIMIT or not data.endswith(b"\xff\xd9"):
        raise ValueError()
    try:
        with Image.open(BytesIO(data), formats=["JPEG"]) as image:
            if max(image.size) > 1600 or "exif" in image.info:
                raise ValueError()
            image.load()
    except (OSError, SyntaxError, Image.DecompressionBombError) as exc:
        raise ValueError() from exc
    return data


def valid_contact(address):
    local, _, domain = address.partition("@")
    labels = domain.split(".")
    return (len(local) <= 64 and re.fullmatch(r"[A-Za-z0-9_%+-]+(?:\.[A-Za-z0-9_%+-]+)*", local)
            and len(labels) > 1 and all(re.fullmatch(r"[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?", label)
                                        for label in labels))


def validate(raw):
    report = json.loads(raw.decode("utf-8"))
    limits = {"id": 36, "description": 2000, "device": 2048, "logs": 16000, "contact": 254}
    if not isinstance(report, dict):
        raise ValueError()
    report.setdefault("contact", "")
    images = report.pop("images", [])
    if not isinstance(images, list) or len(images) > 3 or report.keys() != limits.keys():
        raise ValueError()
    for key, size in limits.items():
        value = report[key]
        if not isinstance(value, str) or len(value) > size or "\0" in value:
            raise ValueError()
        value.encode("utf-8")
    if report["contact"] and not valid_contact(report["contact"]):
        raise ValueError()
    uid = UUID(report["id"])
    if uid.version != 4 or str(uid) != report["id"] or not report["description"].strip():
        raise ValueError()
    return tuple(report[key] for key in limits), tuple(map(decode_image, images))


def store(path, fields, images, recipient=None):
    with closing(sqlite3.connect(path)) as db, db:
        row = db.execute("INSERT OR IGNORE INTO feedback(id,description,device,logs,contact) VALUES (?,?,?,?,?)", fields)
        if row.rowcount:
            db.executemany("INSERT INTO feedback_images(id,position,jpeg) VALUES (?,?,?)",
                           [(fields[0], i, data) for i, data in enumerate(images, 1)])
            if recipient:
                db.execute("INSERT INTO mail_queue(id,recipient) VALUES (?,?)", (fields[0], recipient))
            return 201
        previous = db.execute("SELECT description,device,logs,contact FROM feedback WHERE id=?", (fields[0],)).fetchone()
        prior_images = tuple(row[0] for row in db.execute(
            "SELECT jpeg FROM feedback_images WHERE id=? ORDER BY position", (fields[0],)))
        return 200 if previous == fields[1:] and prior_images == images else 409


class Receiver(BaseHTTPRequestHandler):
    # 此端口只接收报告。没有查询、下载或静态文件接口。
    def log_message(self, *args):
        pass

    def reply(self, status, uid=None):
        self.send_response(status)
        self.send_header("Content-Length", "0")
        self.send_header("Cache-Control", "no-store")
        if uid:
            self.send_header("X-Feedback-Id", uid)
        self.end_headers()

    def do_GET(self):
        self.reply(405)

    def do_POST(self):
        if self.path != "/v1/feedback":
            return self.reply(404)
        if self.headers.get_content_type() != "application/json":
            return self.reply(415)
        if "Transfer-Encoding" in self.headers or len(self.headers.get_all("Content-Length", [])) != 1:
            return self.reply(400)
        try:
            size = int(self.headers["Content-Length"])
            if not 0 < size <= LIMIT:
                return self.reply(413)
            self.connection.settimeout(10)
            data = self.rfile.read(size)
            if len(data) != size:
                return self.reply(400)
            fields, images = validate(data)
        except (ValueError, RecursionError):
            return self.reply(400)
        try:
            status = store(self.server.db_path, fields, images, self.server.recipient)
        except sqlite3.Error:
            return self.reply(503)
        self.reply(status, fields[0] if status in (200, 201) else None)


class InboxServer(ThreadingHTTPServer):
    recipient = None


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=["serve", "list", "show", "mark"])
    parser.add_argument("reference", nargs="?", help="8-character reference or full UUID for show")
    parser.add_argument("--status", choices=STATES, help="filter list or mark a report")
    parser.add_argument("--group", choices=(*GROUPS, "其他"), help="filter list by mail category")
    parser.add_argument("--export-images", type=Path, help="save images to a new directory with show")
    parser.add_argument("--db", default=DEFAULT_DB, type=Path)
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--mail", action="store_true", help="email new feedback through the configured SMTP account")
    args = parser.parse_args()
    mailbox = None
    if args.mail:
        if args.command != "serve":
            parser.error("--mail is only available for serve")
        try:
            mailbox = Mailbox.from_env()
        except ValueError as exc:
            parser.error(str(exc))
    os.umask(0o077)
    init_db(args.db)
    if args.command == "serve":
        with InboxServer(("127.0.0.1", args.port), Receiver) as server:
            server.db_path = args.db
            stop = threading.Event()
            if mailbox:
                server.recipient = mailbox.recipient
                worker = threading.Thread(target=run_worker, args=(args.db, mailbox, stop), daemon=True)
                worker.start()
            print(f"Listening on http://127.0.0.1:{args.port}/v1/feedback (mail {'on' if mailbox else 'off'})", flush=True)
            try:
                server.serve_forever()
            except KeyboardInterrupt:
                pass
            finally:
                stop.set()
                if mailbox:
                    worker.join(timeout=20)
        return
    with closing(sqlite3.connect(args.db)) as db:
        db.row_factory = sqlite3.Row
        db.create_function("classify", 2, classify)
        query = """SELECT f.*, classify(description,logs) AS category,
                   coalesce(t.status,'待处理') AS state,
                   (SELECT count(*) FROM feedback_images WHERE id=f.id) AS images
                   FROM feedback f LEFT JOIN tracking t ON f.id=t.id"""
        if args.command == "list":
            for row in db.execute(query + """
                WHERE (? IS NULL OR category=?) AND (? IS NULL OR state=?)
                ORDER BY f.rowid DESC LIMIT 100""", (args.group, args.group, args.status, args.status)):
                print(row["id"][:8].upper(), row["category"], row["state"], row["received"], "UTC",
                      f'{row["images"]} 张图', repr(row["description"][:80]))
            return
        ref = (args.reference or "").lower()
        if not re.fullmatch(r"[0-9a-f]{8}|[0-9a-f-]{36}", ref):
            parser.error("show or mark requires a reference")
        rows = db.execute(query + " WHERE f.id LIKE ?", (ref + "%",)).fetchall()
        if len(rows) != 1:
            parser.error("unknown or ambiguous reference, supply the full UUID")
        report = rows[0]
        if args.command == "mark":
            if not args.status:
                parser.error("mark requires --status")
            with db:
                db.execute("INSERT OR REPLACE INTO tracking(id,status) VALUES(?,?)", (report["id"], args.status))
            print(ref.upper(), args.status)
            return
        for key, value in dict(report).items():
            print(key, "=", "".join(c if c.isprintable() or c == "\n" else "?" for c in str(value)))
        if args.export_images and report["images"]:
            args.export_images.mkdir(mode=0o700, parents=True, exist_ok=False)
            for pos, jpeg in db.execute("SELECT position,jpeg FROM feedback_images WHERE id=?", (report["id"],)):
                with (args.export_images / f"AirPords-{ref[:8].upper()}-{pos}.jpg").open("xb") as file:
                    file.write(jpeg)


if __name__ == "__main__":
    main()
