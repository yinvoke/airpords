"""Count published AirPords APK downloads on GitHub and Lanzou."""
import argparse
import json
import os
import re
import runpy
import subprocess
from datetime import datetime, timedelta, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RELEASES = "repos/yinvoke/airpords/releases"
APK = re.compile(r"AirPords-(\d+\.\d+\.\d+)\.apk")
CST = timezone(timedelta(hours=8))


def github_assets():
    page = 1
    while True:
        cmd = ["gh", "api", "--hostname", "github.com", f"{RELEASES}?per_page=100&page={page}"]
        response = subprocess.run(cmd, capture_output=True, timeout=45)
        if response.returncode and ("GITHUB_TOKEN" in os.environ or "GH_TOKEN" in os.environ):
            # Same fallback as release.sh when an exported token has expired.
            env = {k: v for k, v in os.environ.items() if k not in {"GITHUB_TOKEN", "GH_TOKEN"}}
            response = subprocess.run(cmd, env=env, capture_output=True, timeout=45)
        if response.returncode:
            raise ValueError("无法读取 GitHub Releases，请检查 gh 登录和网络")
        releases = json.loads(response.stdout)
        if not isinstance(releases, list):
            raise ValueError("GitHub 返回的版本列表无效")
        for release in releases:
            if not release["draft"] and not release["prerelease"]:
                yield from release["assets"]
        if len(releases) < 100:
            return
        page += 1


def lanzou_files(client):
    for page in range(1, 51):
        data = client.call(task=5, folder_id=client.folder, pg=page)
        rows = data.get("text")
        if str(data.get("zt")) != "1" or not isinstance(rows, list):
            raise ValueError("蓝奏云文件列表读取失败")
        if not rows:
            return
        yield from rows
    raise ValueError("蓝奏云分页未结束，无法确认总数")


def counts(rows, name_key, count_key):
    result = {}
    seen = set()
    for row in rows:
        match = APK.fullmatch(row[name_key])
        if not match:
            continue
        file_id = str(row["id"])
        if file_id in seen:
            continue
        seen.add(file_id)
        version = match.group(1)
        value = str(row[count_key])
        if not re.fullmatch(r"[0-9]+", value):
            raise ValueError(f"{version} 的下载数无效")
        result[version] = result.get(version, 0) + int(value)
    if not result:
        raise ValueError("未找到正式版 APK，保留上次统计")
    return result


def report(github, lanzou, date):
    gh, lz = sum(github.values()), sum(lanzou.values())
    lines = [
        "# AirPords APK 下载统计 · Downloads",
        "",
        f"统计日期 · As of {date} (UTC+8)",
        "",
        "| 版本 · Version | GitHub | 蓝奏云 · Lanzou | 合计 · Total |",
        "|---|---:|---:|---:|",
    ]
    versions = sorted(github.keys() | lanzou.keys(),
                      key=lambda v: tuple(map(int, v.split("."))), reverse=True)
    for v in versions:
        total = github.get(v, 0) + lanzou.get(v, 0)
        lines.append(f"| {v} | {github.get(v, '—')} | {lanzou.get(v, '—')} | {total} |")
    lines += [
        f"| **合计 · Total** | **{gh}** | **{lz}** | **{gh + lz}** |",
        "",
        "仅统计正式版 APK 的下载次数，重复下载也会计入。— 表示该渠道没有对应文件。",
        "",
        "Counts include repeat downloads of release APKs. A dash means no file was listed on that channel.",
    ]
    return "\n".join(lines) + "\n"


def badge(github, lanzou, date):
    total = github + lanzou
    right = 12 + len(str(total)) * 7
    width = 70 + right
    label = f"Downloads as of {date}: {total} (GitHub {github}, Lanzou {lanzou})"
    return f'''<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="20" role="img" aria-label="{label}">
  <title>{label}</title>
  <clipPath id="bounds"><rect width="{width}" height="20" rx="3"/></clipPath>
  <g clip-path="url(#bounds)">
    <rect width="70" height="20" fill="#555"/>
    <rect x="70" width="{right}" height="20" fill="#c45100"/>
  </g>
  <g font-family="Verdana,DejaVu Sans,sans-serif" font-size="11" fill="white" text-anchor="middle">
    <text x="35" y="14">downloads</text>
    <text x="{70 + right / 2}" y="14">{total}</text>
  </g>
</svg>
'''


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--write", action="store_true", help="更新下载徽章和统计表")
    args = parser.parse_args()
    # Reuse the uploader's local folder and login without uploading any files.
    mirror = runpy.run_path(str(ROOT / "scripts/lanzou-upload.py"))
    client = mirror["Lanzou"](mirror["load_cookie"](), mirror["load_folder"](None))
    gh = counts(github_assets(), "name", "download_count")
    lz = counts(lanzou_files(client), "name_all", "downs")
    date = datetime.now(CST).date().isoformat()
    summary = report(gh, lz, date)
    print(summary, end="")
    if args.write:
        image = badge(sum(gh.values()), sum(lz.values()), date)
        (ROOT / "docs/downloads.md").write_text(summary, encoding="utf-8")
        (ROOT / "design/readme/downloads.svg").write_text(image, encoding="utf-8")


if __name__ == "__main__":
    try:
        main()
    except (KeyError, TypeError, ValueError, OSError, subprocess.TimeoutExpired) as error:
        raise SystemExit(f"无法更新下载统计，{error}") from None
