"""Optional server-side delivery to one fixed mailbox. The Android client has no credentials."""
import os
import re
import smtplib
import sqlite3
import ssl
import sys
import time
from contextlib import closing
from dataclasses import dataclass, field
from email.message import EmailMessage
from email.utils import formatdate
from pathlib import Path


RECIPIENT_FILE = Path.home() / ".config" / "airpords" / "feedback-recipient"


def configured_recipient():
    address = os.getenv("AIRPORDS_MAIL_TO")
    if address is None:
        try:
            address = RECIPIENT_FILE.read_text(encoding="utf-8").strip()
        except FileNotFoundError:
            raise ValueError("Missing AIRPORDS_MAIL_TO or feedback-recipient") from None
    if not re.fullmatch(r"[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+", address):
        raise ValueError("MAIL_TO must be a single email address")
    return address


# 匹配具体症状优先于泛指的“蓝牙已连接”。只输出固定标签，不把用户文字带入邮件头。
GROUPS = {
    "闪退卡顿": r"闪退|崩溃|卡死|应用无响应|打不开应用|\b(crash(?:es|ed|ing)?|freez(?:e|es|ing)|hangs?|anr)\b",
    "功能建议": r"建议|希望增加|希望支持|能否增加|能不能加|功能请求|feature request|suggestion|please add",
    "降噪模式": r"降噪|通透|自适应|切换模式|模式切换|识别模式|模式识别|\b(anc|transparency|adaptive|modes?)\b|noise cancel",
    "弹窗通知": r"弹窗|通知|后台|自启动|悬浮窗|pop[- ]?up|notification|background",
    "电量显示": r"电量|电池|充电盒|充电仓|充电舱|battery|batteries|charging case",
    "连接识别": r"连接|未连|连不上|没连|断连|断开|配对|蓝牙|识别|找不到耳机|connect|pairing|bluetooth|not detected",
}


def classify(description, logs):
    for group, pattern in GROUPS.items():
        if re.search(pattern, description, re.IGNORECASE):
            return group
    # 仅在描述没有线索时参考最近的失败事件，正常握手和状态上报不参与分类。
    for line in reversed(logs.splitlines()):
        match = re.fullmatch(r"\+\d+ms (MODE_UNCONFIRMED|MODE_UNAVAILABLE|STRENGTH_UNCONFIRMED|STRENGTH_WRITE_FAILED|SOCKET_FAILED|SOCKET_TIMEOUT|NO_SOCKET|CONNECT_FAILED|NO_DEVICE_DATA|BLE_SCAN_FAILED|SERVICE_BLOCKED|SERVICE_START_FAILED|POPUP_FAILED|NOTIFICATION_BLOCKED|LOW_BATTERY_BLOCKED)(?: \d+)?", line)
        if match:
            if match[1].startswith(("MODE_", "STRENGTH_")):
                return "降噪模式"
            if match[1].startswith(("SERVICE_", "POPUP_", "NOTIFICATION_", "LOW_")):
                return "弹窗通知"
            return "电量显示" if match[1].startswith("BLE_") else "连接识别"
    return "其他"


@dataclass(frozen=True)
class Mailbox:
    host: str
    port: int
    user: str
    password: str = field(repr=False)
    sender: str
    recipient: str

    @classmethod
    def from_env(cls):
        def required(key):
            name = "AIRPORDS_" + key
            value = os.environ.get(name)
            if not value or not value.strip():
                raise ValueError(f"Missing {name}")
            return value

        user = required("SMTP_USER")
        sender = os.getenv("AIRPORDS_MAIL_FROM", user)
        recipient = configured_recipient()
        if not re.fullmatch(r"[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+", sender):
            raise ValueError("MAIL_FROM must be a single email address")
        port = os.getenv("AIRPORDS_SMTP_PORT", "465")
        if port not in {"465", "587"}:
            raise ValueError("AIRPORDS_SMTP_PORT must be 465 or 587")
        return cls(required("SMTP_HOST"), int(port), user, required("SMTP_PASSWORD"), sender, recipient)

    def send(self, report):
        message = build_message(report, self.sender, self.recipient)
        context = ssl.create_default_context()
        if self.port == 465:
            smtp = smtplib.SMTP_SSL(self.host, self.port, timeout=15, context=context)
        else:
            smtp = smtplib.SMTP(self.host, self.port, timeout=15)
        try:
            if self.port != 465:
                smtp.starttls(context=context)
            smtp.login(self.user, self.password)
            smtp.send_message(message, from_addr=self.sender, to_addrs=[self.recipient])
        finally:
            smtp.close()


def build_message(report, sender, recipient):
    uid, received, description, device, logs, contact, images = report
    ref = uid[:8].upper()
    message = EmailMessage()
    message["From"] = sender
    message["To"] = recipient
    message["Date"] = formatdate(usegmt=True)
    message["Message-ID"] = f"<airpords-{uid}@{sender.split('@')[1]}>"
    group = classify(description, logs)
    message["Subject"] = f"[AirPords][{group}] #{ref}"
    text = f"{group}  ·  反馈编号 {ref}  ·  {received} UTC\n\n问题描述\n{description}"
    if contact:
        message["Reply-To"] = contact
        text += f"\n\n联系邮箱（用户填写，未经验证）\n{contact}"
    if device:
        text += f"\n\n设备信息\n{device}"
    if logs:
        text += "\n\n诊断日志见附件。"
    if images:
        text += f"\n\n附图 {len(images)} 张。"
    message.set_content(text, cte="base64")
    if logs:
        message.add_attachment(logs, subtype="plain", charset="utf-8", cte="base64",
                               filename=f"AirPords-{ref}.txt")
    for i, data in enumerate(images, 1):
        message.add_attachment(data, maintype="image", subtype="jpeg", filename=f"AirPords-{ref}-{i}.jpg")
    return message


def deliver_one(path, mailbox):
    now = int(time.time())
    with closing(sqlite3.connect(path)) as db:
        with db:
            db.execute("BEGIN IMMEDIATE")
            row = db.execute("""SELECT f.id, f.received, f.description, f.device, f.logs, f.contact, q.attempts
                FROM mail_queue q JOIN feedback f ON f.id = q.id
                WHERE q.next_attempt <= ? AND q.recipient = ?
                ORDER BY q.next_attempt, q.rowid LIMIT 1""", (now, mailbox.recipient)).fetchone()
            if row is None:
                return False
            # 发送时不锁住反馈表。进程中断后，未完成的邮件可以重新发送。
            db.execute("UPDATE mail_queue SET next_attempt=? WHERE id=?", (now + 300, row[0]))
        try:
            images = tuple(item[0] for item in db.execute(
                "SELECT jpeg FROM feedback_images WHERE id=? ORDER BY position", (row[0],)))
            mailbox.send((*row[:-1], images))
        except (OSError, ValueError, smtplib.SMTPException) as exc:
            delay = min(3600, 60 * 2 ** min(row[-1], 6))
            with db:
                db.execute("UPDATE mail_queue SET attempts=attempts+1, next_attempt=? WHERE id=?",
                           (int(time.time()) + delay, row[0]))
            print(f"Mail {row[0][:8]} failed ({type(exc).__name__}), retry in {delay}s", file=sys.stderr)
        else:
            with db:
                db.execute("DELETE FROM mail_queue WHERE id=?", (row[0],))
        return True


def run_worker(path, mailbox, stop):
    while not stop.is_set():
        try:
            sent = deliver_one(path, mailbox)
        except sqlite3.Error:
            print("Mail queue unavailable, retrying", file=sys.stderr)
            sent = False
        stop.wait(2 if sent else 5)
