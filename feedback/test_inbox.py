import base64
import http.client
from io import BytesIO
from PIL import Image
import json
import sqlite3
import os
import smtplib
from unittest.mock import patch
from email import policy
from email.parser import BytesParser
import tempfile
import threading
import unittest
from contextlib import closing
from pathlib import Path
from uuid import uuid4

import inbox
from mailer import Mailbox, deliver_one, classify, configured_recipient

BOX = Mailbox("smtp.example.test", 465, "sender@example.test", "test-only",
              "sender@example.test", "owner@example.test")


class InboxTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.db = Path(tmp.name) / "test.sqlite3"
        inbox.init_db(self.db)
        server = inbox.InboxServer(("127.0.0.1", 0), inbox.Receiver)
        server.db_path = self.db
        self.server = server
        self.port = server.server_port
        threading.Thread(target=server.serve_forever, args=(0.02,), daemon=True).start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        self.report = dict(id=str(uuid4()), description="切换模式无反应", device="Android 17", logs="+50ms LINK_UP")

    def request(self, body, method="POST", path="/v1/feedback", content_type="application/json"):
        with closing(http.client.HTTPConnection("127.0.0.1", self.port, timeout=3)) as client:
            client.request(method, path, body, {"Content-Type": content_type})
            response = client.getresponse()
            self.assertEqual(response.read(), b"")
            return response.status, response.getheader("X-Feedback-Id")

    def test_retry_and_read_isolation(self):
        raw = json.dumps(self.report, ensure_ascii=False).encode()
        self.assertEqual(self.request(raw), (201, self.report["id"]))
        self.assertEqual(self.request(raw), (200, self.report["id"]))
        self.assertEqual(self.request(json.dumps({**self.report, "logs": ""})), (409, None))
        self.assertEqual(self.request(b"", method="GET"), (405, None))
        self.assertEqual(self.request(raw, path="/list"), (404, None))
        with closing(sqlite3.connect(self.db)) as db:
            self.assertEqual(db.execute("SELECT id,description,device,logs FROM feedback").fetchall(),
                             [tuple(self.report.values())])

    def test_description_only(self):
        self.assertEqual(self.request(json.dumps({**self.report, "device": "", "logs": ""}))[0], 201)

    def test_mail_opt_in_and_retry(self):
        raw = json.dumps(self.report)
        self.assertEqual(self.request(raw)[0], 201)
        self.assertFalse(deliver_one(self.db, BOX))
        self.server.recipient = BOX.recipient
        self.assertEqual(self.request(raw)[0], 200)
        self.assertFalse(deliver_one(self.db, BOX))  # 启用邮件后不补发历史反馈
        uid = str(uuid4())
        raw = json.dumps({**self.report, "id": uid, "description": "连接失败\r\nBcc: x@example.test"})
        self.assertEqual(self.request(raw)[0], 201)
        with patch("mailer.smtplib.SMTP_SSL") as factory:
            smtp = factory.return_value
            smtp.send_message.side_effect = smtplib.SMTPException("test failure")
            with patch("mailer.time.time", return_value=1000), patch("sys.stderr"):
                self.assertTrue(deliver_one(self.db, BOX))
                self.assertFalse(deliver_one(self.db, BOX))
            smtp.send_message.side_effect = None
            self.assertTrue(deliver_one(self.db, BOX))
            self.assertEqual(self.request(raw)[0], 200)
            self.assertFalse(deliver_one(self.db, BOX))
            self.assertEqual(smtp.send_message.call_count, 2)
            smtp.login.assert_called_with(BOX.user, BOX.password)
            args, kwargs = smtp.send_message.call_args
            self.assertEqual(kwargs["to_addrs"], [BOX.recipient])
            mail = BytesParser(policy=policy.default).parsebytes(args[0].as_bytes())
            self.assertIn(uid[:8].upper(), mail["Subject"])
            self.assertIsNone(mail["Bcc"])
            self.assertIsNone(mail["Reply-To"])
            self.assertIn("连接失败", mail.get_body().get_content())
            self.assertIn(self.report["device"], mail.get_body().get_content())
            attachment, = mail.iter_attachments()
            self.assertEqual(attachment.get_content().strip(), self.report["logs"])

    def test_contact_is_only_a_reply_address(self):
        self.server.recipient = BOX.recipient
        contact = "user.test+pods@example.co.uk"
        raw = json.dumps({**self.report, "contact": contact})
        self.assertEqual(self.request(raw)[0], 201)
        self.assertEqual(self.request(raw)[0], 200)
        self.assertEqual(self.request(json.dumps(self.report))[0], 409)
        with patch("mailer.smtplib.SMTP_SSL") as factory:
            self.assertTrue(deliver_one(self.db, BOX))
            args, kwargs = factory.return_value.send_message.call_args
            self.assertEqual(kwargs, dict(from_addr=BOX.sender, to_addrs=[BOX.recipient]))
            mail = BytesParser(policy=policy.default).parsebytes(args[0].as_bytes())
            self.assertEqual(mail["From"], BOX.sender)
            self.assertEqual(mail["To"], BOX.recipient)
            self.assertEqual(mail["Reply-To"], contact)
            self.assertIn(contact, mail.get_body().get_content())
            self.assertNotIn(contact, mail["Subject"])

    def test_invalid_contact(self):
        for value in [None, ["x@example.test"], "a", "a@b", "a@-b.co", "a..b@c.d", "a@b.",
                      "u@a.b\r\nCc: u@b.c", "u@a.b,u@c.d", "a" * 65 + "@b.co", "a@b.c\n"]:
            self.assertEqual(self.request(json.dumps({**self.report, "contact": value}))[0], 400)
        self.assertEqual(self.request(json.dumps({**self.report, "contact": ""}))[0], 201)

    def test_old_reports_migrate_without_contact(self):
        legacy = self.db.parent / "old.sqlite3"
        with closing(sqlite3.connect(legacy)) as db, db:
            db.execute("CREATE TABLE feedback(id TEXT PRIMARY KEY, received TEXT, description TEXT, device TEXT, logs TEXT)")
            db.execute("INSERT INTO feedback(id,description,device,logs) VALUES (?,?,?,?)", tuple(self.report.values()))
        inbox.init_db(legacy)
        inbox.init_db(legacy)
        self.server.db_path = legacy
        self.assertEqual(self.request(json.dumps(self.report))[0], 200)

    def test_mail_description_only(self):
        self.server.recipient = BOX.recipient
        self.assertEqual(self.request(json.dumps({**self.report, "device": "", "logs": ""}))[0], 201)
        with patch("mailer.smtplib.SMTP") as factory:
            smtp = factory.return_value
            self.assertTrue(deliver_one(self.db, Mailbox(BOX.host, 587, BOX.user, BOX.password,
                                                        BOX.sender, BOX.recipient)))
            self.assertEqual([call[0] for call in smtp.method_calls], ["starttls", "login", "send_message", "close"])
            mail = smtp.send_message.call_args[0][0]
            self.assertFalse(mail.is_multipart())
            self.assertNotIn("设备信息", mail.get_content())
            self.assertNotIn("诊断日志", mail.get_content())

    def test_cannot_select_recipient_in_request(self):
        self.assertEqual(self.request(json.dumps({**self.report, "to": "other@example.test"}))[0], 400)
        with patch.dict(os.environ, {"AIRPORDS_SMTP_USER": BOX.user,
                                     "AIRPORDS_MAIL_TO": "a@example.test,b@example.test"}, clear=True):
            with self.assertRaisesRegex(ValueError, "single email"):
                Mailbox.from_env()

    def test_categories_and_local_recipient(self):
        for description, group in [
            ("蓝牙连上了，应用没连上", "连接识别"), ("首次识别模式慢", "降噪模式"),
            ("Bluetooth connected but ANC is not working", "降噪模式"),
            ("电量更新慢", "电量显示"), ("没有弹窗", "弹窗通知"),
            ("打开应用就闪退", "闪退卡顿"), ("建议支持新耳机", "功能建议"), ("?", "其他")
        ]:
            self.assertEqual(classify(description, ""), group)
        self.assertEqual(classify("?", "+900ms MODE_UNCONFIRMED 4"), "降噪模式")
        self.assertEqual(classify("?", "+3000ms STRENGTH_UNCONFIRMED 4"), "降噪模式")
        self.assertEqual(classify("?", "+2ms STRENGTH_WRITE_FAILED 50"), "降噪模式")
        self.assertEqual(classify("?", "+54ms STRENGTH_CONFIRMED 75"), "其他")
        self.assertEqual(classify("?", "+60ms NO_SOCKET"), "连接识别")
        self.assertEqual(classify("?", "+7ms SERVICE_BLOCKED"), "弹窗通知")
        self.assertEqual(classify("?", "+7ms BLE_SCAN_FAILED 2"), "电量显示")
        self.assertEqual(classify("?", "+7ms NO_DEVICE_DATA"), "连接识别")
        self.assertEqual(classify("?", "+7ms SERVICE_STARTED"), "其他")
        path = self.db.parent / "recipient"
        path.write_text("owner@example.test\n")
        with patch("mailer.RECIPIENT_FILE", path), patch.dict(os.environ, {}, clear=True):
            self.assertEqual(configured_recipient(), BOX.recipient)
            os.environ["AIRPORDS_MAIL_TO"] = "override@example.test"
            self.assertEqual(configured_recipient(), "override@example.test")

    def test_images_order_idempotence_and_mail(self):
        self.server.recipient = BOX.recipient
        files = []
        for color in ("red", "green", "blue"):
            buf = BytesIO()
            Image.new("RGB", (8, 8), color).save(buf, "JPEG")
            files.append(buf.getvalue())
        encoded = [base64.b64encode(data).decode() for data in files]
        raw = json.dumps({**self.report, "images": encoded})
        self.assertEqual(self.request(raw)[0], 201)
        self.assertEqual(self.request(raw)[0], 200)
        self.assertEqual(self.request(json.dumps({**self.report, "images": encoded[::-1]}))[0], 409)
        self.assertEqual(self.request(json.dumps(self.report))[0], 409)
        with patch("mailer.smtplib.SMTP_SSL") as factory:
            self.assertTrue(deliver_one(self.db, BOX))
            self.assertFalse(deliver_one(self.db, BOX))
            message = factory.return_value.send_message.call_args[0][0]
            mail = BytesParser(policy=policy.default).parsebytes(message.as_bytes())
            ref = self.report["id"][:8].upper()
            self.assertEqual(mail["Subject"], f"[AirPords][降噪模式] #{ref}")
            logs, *images = mail.iter_attachments()
            self.assertEqual(logs.get_content().strip(), self.report["logs"])
            self.assertEqual([part.get_content() for part in images], files)
            self.assertEqual([part.get_filename() for part in images],
                             [f"AirPords-{ref}-{i}.jpg" for i in range(1, 4)])

    def test_invalid_images_are_not_stored(self):
        buf = BytesIO()
        Image.new("RGB", (1601, 1)).save(buf, "JPEG")
        for images in [None, "abc", [None], ["!bad!"], ["/9j/2Q=="], ["AA=="] * 4,
                       [base64.b64encode(buf.getvalue()).decode()],
                       ["A" * (4 * ((inbox.IMAGE_LIMIT + 2) // 3) + 4)]]:
            self.assertEqual(self.request(json.dumps({**self.report, "images": images}))[0], 400)
        with closing(sqlite3.connect(self.db)) as db:
            self.assertEqual(db.execute("SELECT COUNT(*) FROM feedback").fetchone()[0], 0)

    def test_rejected_reports(self):
        for changes in [{"id": "invalid"}, {"description": "  "}, {"serial": "extra"}, {"logs": 123},
                        {"description": "a" * 2001}, {"logs": "\ud800"}]:
            self.assertEqual(self.request(json.dumps({**self.report, **changes})), (400, None))
        self.assertEqual(self.request(b"xxx"), (400, None))
        # 只声明过大的长度，服务应在读取请求体之前拒绝。
        with closing(http.client.HTTPConnection("127.0.0.1", self.port, timeout=3)) as client:
            client.request("POST", "/v1/feedback", headers={
                "Content-Type": "application/json", "Content-Length": str(inbox.LIMIT + 1)})
            self.assertEqual(client.getresponse().status, 413)
        self.assertEqual(self.request(b"x", content_type="text/plain"), (415, None))
        with closing(sqlite3.connect(self.db)) as db:
            self.assertEqual(db.execute("SELECT COUNT(*) FROM feedback").fetchone()[0], 0)


if __name__ == "__main__":
    unittest.main()
