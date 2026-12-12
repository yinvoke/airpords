#!/usr/bin/env python3
"""把一个文件传到蓝奏云，最后一行打印分享链接。

蓝奏云没有公开的接口，这里走的是网页版自己用的那几个地址（2026-12 实测可用）：
  - 上传     POST https://pc.woozooo.com/html5up.php   multipart，task=1
  - 列文件   POST https://pc.woozooo.com/doupload.php  task=5
  - 分享信息 POST https://pc.woozooo.com/doupload.php  task=22（文件） / task=18（文件夹）
没登录时它们都返回 {"zt":9,"info":"login not"}。

登录凭的是浏览器里的 Cookie，脚本不碰账号密码：
  1. 浏览器登录 https://pc.woozooo.com ，开发者工具里找到 Cookie 的 phpdisk_info
  2. 复制它的值，然后从剪贴板存进钥匙串（值不会出现在命令历史里）：
       security add-generic-password -U -s "AirPords Lanzou" -a phpdisk_info -w "$(pbpaste)"
     不要用 security 自己的输入提示来粘贴：它最多只收 128 个字符，这个 Cookie 比那长，会被截断。
  Cookie 会过期（一般几周），提示登录失效时照上面重存一次。

传到哪个文件夹：--folder，或环境变量 LANZOU_FOLDER_ID，或 local.properties 里的 lanzou.folderId；
都没有就传到根目录。文件夹 ID 是网页版地址栏里 folder_id= 后面的数字。

只用标准库，系统自带的 python3 就能跑。
"""
import argparse
import json
import mimetypes
import os
import subprocess
import sys
import urllib.error
import urllib.request
import uuid
from pathlib import Path
from urllib.parse import urlencode

BASE = os.environ.get("LANZOU_BASE_URL", "https://pc.woozooo.com").rstrip("/")
KEYCHAIN_SERVICE = "AirPords Lanzou"
MAX_SIZE = 100 * 1024 * 1024
UA = ("Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
ROOT = Path(__file__).resolve().parent.parent


def say(msg):
    print(msg, file=sys.stderr)


def die(msg):
    say("蓝奏云：" + msg)
    sys.exit(1)


def load_cookie():
    raw = os.environ.get("LANZOU_COOKIE", "")
    if not raw and sys.platform == "darwin":
        r = subprocess.run(["security", "find-generic-password", "-s", KEYCHAIN_SERVICE, "-w"],
                           capture_output=True, text=True)
        if r.returncode == 0:
            raw = r.stdout
    raw = " ".join(raw.split())
    if raw.lower().startswith("cookie:"):
        raw = raw[7:].strip()
    if not raw:
        die("还没有登录信息。按脚本开头的说明把 phpdisk_info 存进钥匙串（条目名 %s）。" % KEYCHAIN_SERVICE)
    # 可以只存 phpdisk_info 的值，也可以把整段 Cookie 贴进去
    return raw if "phpdisk_info=" in raw else "phpdisk_info=" + raw


def load_folder(arg):
    folder = arg or os.environ.get("LANZOU_FOLDER_ID", "")
    props = ROOT / "local.properties"
    if not folder and props.is_file():
        for line in props.read_text(encoding="utf-8", errors="replace").splitlines():
            key, _, value = line.partition("=")
            if key.strip() == "lanzou.folderId":
                folder = value.strip()
    folder = folder or "-1"
    if not folder.lstrip("-").isdigit():
        die("文件夹 ID 应该是数字，现在是 %r" % folder)
    return folder


class Lanzou:
    def __init__(self, cookie, folder):
        self.cookie = cookie
        self.folder = folder

    def _request(self, path, body, content_type, timeout):
        req = urllib.request.Request(BASE + path, data=body, method="POST", headers={
            "User-Agent": UA,
            "Accept": "*/*",
            "Accept-Language": "zh-CN,zh;q=0.9",
            "Origin": BASE,
            "Referer": BASE + "/mydisk.php?item=files&action=index",
            "Content-Type": content_type,
            "Cookie": "%s; folder_id_c=%s" % (self.cookie, self.folder),
        })
        try:
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                text = resp.read().decode("utf-8", errors="replace")
        except urllib.error.HTTPError as e:
            die("%s 返回 HTTP %s" % (path, e.code))
        except (urllib.error.URLError, OSError) as e:
            die("连不上 %s：%s" % (BASE, getattr(e, "reason", e)))
        try:
            data = json.loads(text)
        except ValueError:
            die("%s 返回的不是预期的格式，接口可能改了：%s" % (path, text[:200]))
        if not isinstance(data, dict):
            die("%s 返回的不是预期的格式，接口可能改了：%s" % (path, text[:200]))
        if str(data.get("zt")) == "9" or data.get("info") == "login not":
            die("登录已失效。重新在浏览器登录，把新的 phpdisk_info 存进钥匙串（条目名 %s）。" % KEYCHAIN_SERVICE)
        return data

    def call(self, **fields):
        body = urlencode(fields).encode()
        return self._request("/doupload.php", body, "application/x-www-form-urlencoded", 30)

    def files(self):
        """当前文件夹里的文件，翻页到取完为止"""
        out = []
        for page in range(1, 51):
            rows = self.call(task=5, folder_id=self.folder, pg=page).get("text")
            if not isinstance(rows, list) or not rows:
                break
            out += [r for r in rows if isinstance(r, dict)]
        return out

    def upload(self, path, name):
        data = path.read_bytes()
        mime = mimetypes.guess_type(name)[0] or "application/octet-stream"
        if name.lower().endswith(".apk"):
            mime = "application/vnd.android.package-archive"
        boundary = "----AirPords" + uuid.uuid4().hex
        parts = []
        # 字段和网页版上传时发的一样；文件夹用新旧两个名字各带一份
        for key, value in [("task", "1"), ("vie", "2"), ("ve", "2"), ("id", "WU_FILE_0"), ("name", name),
                           ("type", mime), ("size", str(len(data))),
                           ("folder_id", self.folder), ("folder_id_bb_n", self.folder)]:
            parts.append(('--%s\r\nContent-Disposition: form-data; name="%s"\r\n\r\n%s\r\n'
                          % (boundary, key, value)).encode())
        parts.append(('--%s\r\nContent-Disposition: form-data; name="upload_file"; filename="%s"\r\n'
                      'Content-Type: %s\r\n\r\n' % (boundary, name, mime)).encode())
        parts += [data, ("\r\n--%s--\r\n" % boundary).encode()]
        res = self._request("/html5up.php", b"".join(parts), "multipart/form-data; boundary=" + boundary, 600)
        rows = res.get("text")
        if str(res.get("zt")) != "1" or not isinstance(rows, list) or not rows or not isinstance(rows[0], dict):
            die("上传失败：%s" % (res.get("info") or res))
        return rows[0]

    def share(self, row):
        """文件的分享链接和提取码。上传的返回里通常已经带了，查不到再问一次。"""
        link = _link(row)
        pwd = ""
        info = self.call(task=22, file_id=row.get("id", "")).get("info")
        if isinstance(info, dict):
            link = _link(info) or link
            if str(info.get("onof")) == "1":
                pwd = str(info.get("pwd") or "")
        return link, pwd

    def folder_share(self):
        if self.folder == "-1":
            return "", ""
        info = self.call(task=18, folder_id=self.folder).get("info")
        if not isinstance(info, dict):
            return "", ""
        pwd = str(info.get("pwd") or "") if str(info.get("onof")) == "1" else ""
        return str(info.get("new_url") or ""), pwd


def _link(d):
    host, fid = str(d.get("is_newd") or "").rstrip("/"), str(d.get("f_id") or "")
    return "%s/%s" % (host, fid) if host.startswith("https://") and fid else ""


def main():
    ap = argparse.ArgumentParser(description="把文件传到蓝奏云，最后一行打印分享链接")
    ap.add_argument("file", nargs="?", help="要上传的文件")
    ap.add_argument("--folder", help="蓝奏云文件夹 ID，默认读 LANZOU_FOLDER_ID 或 local.properties 的 lanzou.folderId")
    ap.add_argument("--check", action="store_true", help="只检查登录是否有效，不上传")
    ap.add_argument("--force", action="store_true", help="文件夹里已有同名文件也再传一份")
    args = ap.parse_args()

    lz = Lanzou(load_cookie(), load_folder(args.folder))
    where = "根目录" if lz.folder == "-1" else "文件夹 %s " % lz.folder

    if args.check:
        n = len(lz.files())
        say("蓝奏云：登录有效，%s里有 %d 个文件" % (where, n))
        url, pwd = lz.folder_share()
        if url:
            say("蓝奏云：文件夹分享链接 %s%s" % (url, "（提取码 %s）" % pwd if pwd else ""))
        return
    if not args.file:
        ap.error("缺少要上传的文件")

    path = Path(args.file)
    if not path.is_file():
        die("找不到文件 %s" % path)
    if path.stat().st_size > MAX_SIZE:
        die("%s 超过蓝奏云 100 MB 的单文件上限" % path.name)

    row = None
    if not args.force:
        row = next((r for r in lz.files() if r.get("name_all") == path.name), None)
        if row:
            say("蓝奏云：%s里已经有 %s，不重复上传（要再传一份加 --force）" % (where, path.name))
    if row is None:
        say("蓝奏云：正在把 %s 传到%s…" % (path.name, where))
        row = lz.upload(path, path.name)
        say("蓝奏云：上传成功")

    link, pwd = lz.share(row)
    if not link:
        die("文件已经在网盘里，但没拿到分享链接，请到网页版查看")
    if pwd:
        say("蓝奏云：这个文件设了提取码 %s，想让人直接下载要到网页版把它关掉" % pwd)
    url, fpwd = lz.folder_share()
    if url:
        say("蓝奏云：文件夹分享链接 %s%s" % (url, "（提取码 %s）" % fpwd if fpwd else ""))
    print(link)


if __name__ == "__main__":
    main()
