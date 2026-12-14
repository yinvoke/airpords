#!/usr/bin/env bash
# 发布一个正式版：打包 → 核对签名 → GitHub Release → 蓝奏云。
#
# 用法（在项目根目录）：
#   scripts/release.sh              发布 app/build.gradle.kts 里写的那个版本
#   scripts/release.sh --dry-run    只打包和核对，不对外发布任何东西
#   scripts/release.sh --reuse-apk  不重新打包，用 dist/ 里已经打好的那个（上传中途失败后重跑时用）
#   scripts/release.sh --skip-lanzou / --yes
#
# 发版前要做的：
#   1. 改 app/build.gradle.kts 的 versionCode / versionName，提交并推送到 main
#   2. 写好 dist/release-notes-<版本>.md（就是 GitHub Release 的说明，App 里「发现新版本」显示的也是它）
#
# 这台机器上需要有：
#   - 签名密钥库 ~/.config/airpords/airpords-release.p12（或 AIRPORDS_KEYSTORE 指到别处）
#   - 它的密码：钥匙串条目「AirPords Release Signing」（或 AIRPORDS_KEYSTORE_PASSWORD）
#   - 登录好的 gh
#   - 蓝奏云的登录信息，见 scripts/lanzou-upload.py 开头；没配就只发 GitHub
set -euo pipefail
cd "$(dirname "$0")/.."

# 正式签名证书的 SHA-256。每个版本都必须是这一张，换了证书用户就没法覆盖安装
RELEASE_CERT="7b360130fe543e59da56edb043810a820a75d343c83ec5429bc6fe2570e925c6"
REPO="yinvoke/airpords"
KEYCHAIN_SIGNING="AirPords Release Signing"

DRY=0; REUSE=0; LANZOU=1; YES=0
for a in "$@"; do
  case "$a" in
    --dry-run) DRY=1 ;;
    --reuse-apk) REUSE=1 ;;
    --skip-lanzou) LANZOU=0 ;;
    --yes) YES=1 ;;
    -h|--help) sed -n '2,18p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "不认识的参数：$a" >&2; exit 2 ;;
  esac
done

step() { printf '\n\033[1m▸ %s\033[0m\n' "$*"; }
die() { printf '\033[31m✗ %s\033[0m\n' "$*" >&2; exit 1; }
ok() { printf '  ✓ %s\n' "$*"; }

# ───────── 版本和前置检查 ─────────
step "检查"
VERSION=$(sed -n 's/^ *versionName *= *"\(.*\)".*/\1/p' app/build.gradle.kts | head -1)
[ -n "$VERSION" ] || die "没从 app/build.gradle.kts 里读到 versionName"
TAG="v$VERSION"
APK="dist/AirPords-$VERSION.apk"
NOTES="dist/release-notes-$VERSION.md"
ok "版本 ${VERSION}（标签 ${TAG}）"

[ "$(git rev-parse --abbrev-ref HEAD)" = "main" ] || die "当前不在 main 分支"
[ -z "$(git status --porcelain --untracked-files=no)" ] || die "有没提交的改动，先提交"
git fetch -q origin --tags --force
[ "$(git rev-parse HEAD)" = "$(git rev-parse origin/main)" ] || die "本地 main 和 origin/main 不一致，先推送或拉取"
ok "main 已推送，工作区干净"

HEAD_SHA=$(git rev-parse HEAD)
if git rev-parse -q --verify "refs/tags/$TAG" >/dev/null; then
  [ "$(git rev-parse "$TAG^{commit}")" = "$HEAD_SHA" ] || die "标签 $TAG 已经打在别的提交上了。是忘了改版本号吗？"
  ok "标签 $TAG 已存在，就在当前提交上"
else
  ok "标签 $TAG 还没有，发布时创建"
fi
[ -s "$NOTES" ] || die "缺少更新说明 $NOTES"
ok "更新说明 $NOTES"

# gh：环境变量里的 GITHUB_TOKEN 失效时，改用钥匙串里的登录
GH=(gh)
if ! gh auth status >/dev/null 2>&1; then
  if env -u GITHUB_TOKEN -u GH_TOKEN gh auth status >/dev/null 2>&1; then
    GH=(env -u GITHUB_TOKEN -u GH_TOKEN gh)
  else
    die "gh 没登录，先运行 gh auth login"
  fi
fi
ok "gh 已登录"

if [ -z "${JAVA_HOME:-}" ] && [ -d /opt/homebrew/opt/openjdk@17 ]; then export JAVA_HOME=/opt/homebrew/opt/openjdk@17; fi
SDK="${ANDROID_HOME:-}"
[ -n "$SDK" ] || SDK=$(sed -n 's/^sdk\.dir=//p' local.properties 2>/dev/null | head -1)
[ -n "$SDK" ] || SDK="$HOME/Library/Android/sdk"
BT=$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -1)
[ -x "$BT/apksigner" ] && [ -x "$BT/aapt2" ] || die "没找到 Android build-tools（在 $SDK/build-tools 下找的）"

# ───────── 打包 ─────────
if [ "$REUSE" = 1 ]; then
  step "沿用已有安装包"
  [ -f "$APK" ] || die "没有 ${APK}，去掉 --reuse-apk 重新打包"
else
  step "打包"
  export AIRPORDS_KEYSTORE="${AIRPORDS_KEYSTORE:-$HOME/.config/airpords/airpords-release.p12}"
  [ -f "$AIRPORDS_KEYSTORE" ] || die "找不到签名密钥库 $AIRPORDS_KEYSTORE"
  if [ -z "${AIRPORDS_KEYSTORE_PASSWORD:-}" ]; then
    AIRPORDS_KEYSTORE_PASSWORD=$(security find-generic-password -s "$KEYCHAIN_SIGNING" -w 2>/dev/null) \
      || die "钥匙串里没有「${KEYCHAIN_SIGNING}」，也没设置 AIRPORDS_KEYSTORE_PASSWORD"
    export AIRPORDS_KEYSTORE_PASSWORD
  fi
  ./gradlew -q :app:testDebugUnitTest :app:assembleRelease
  unset AIRPORDS_KEYSTORE_PASSWORD
  mkdir -p dist
  cp app/build/outputs/apk/release/app-release.apk "$APK"
  ok "单元测试通过，已打出 $APK"
fi

# ───────── 核对 ─────────
step "核对安装包"
CERT=$("$BT/apksigner" verify --print-certs "$APK" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')
[ "$CERT" = "$RELEASE_CERT" ] || die "签名证书不对：${CERT:-读不到}。不是正式密钥签的，不能发"
ok "签名证书是正式的那一张"
BADGING=$("$BT/aapt2" dump badging "$APK")
BADGING=${BADGING%%$'\n'*}
case "$BADGING" in
  *"name='com.yin.podsdroid'"*"versionName='$VERSION'"*) ok "包名和版本号对得上（${VERSION}）" ;;
  *) die "安装包里的包名或版本号不对：$BADGING" ;;
esac
SHA=$(shasum -a 256 "$APK" | cut -d' ' -f1)
ok "SHA-256 $SHA"

if [ "$DRY" = 1 ]; then
  step "演练到此为止，什么都没发布"
  exit 0
fi

# ───────── 发布 ─────────
if [ "$YES" != 1 ]; then
  printf '\n把 AirPords %s 发布到 GitHub%s？[y/N] ' "$VERSION" "$([ "$LANZOU" = 1 ] && echo ' 和蓝奏云')"
  read -r answer </dev/tty
  case "$answer" in y|Y|yes) ;; *) echo "已取消"; exit 1 ;; esac
fi

step "GitHub"
if ! git rev-parse -q --verify "refs/tags/$TAG" >/dev/null; then git tag "$TAG"; fi
git push -q origin "refs/tags/$TAG"
ok "标签 $TAG 已推送"
if "${GH[@]}" release view "$TAG" --repo "$REPO" >/dev/null 2>&1; then
  "${GH[@]}" release upload "$TAG" "$APK" --repo "$REPO" --clobber
  "${GH[@]}" release edit "$TAG" --repo "$REPO" --title "AirPords $VERSION" --notes-file "$NOTES" --draft=false --latest >/dev/null
else
  "${GH[@]}" release create "$TAG" "$APK" --repo "$REPO" --verify-tag --title "AirPords $VERSION" --notes-file "$NOTES" --latest >/dev/null
fi
GH_URL="https://github.com/$REPO/releases/download/$TAG/AirPords-$VERSION.apk"
REMOTE_SHA=$(curl -fsSL -m 180 "$GH_URL" | shasum -a 256 | cut -d' ' -f1)
[ "$REMOTE_SHA" = "$SHA" ] || die "GitHub 上的安装包和本地的不一样（${REMOTE_SHA}）"
ok "已发布，线上文件和本地一致"

LZ_URL=""
if [ "$LANZOU" = 1 ]; then
  step "蓝奏云"
  if LZ_URL=$(python3 scripts/lanzou-upload.py "$APK"); then
    ok "$LZ_URL"
  else
    printf '\033[33m  ! 蓝奏云没传上去，GitHub 那边已经发好了。处理完后单独补传：\033[0m\n    scripts/lanzou-upload.py %s\n' "$APK"
  fi
fi

step "完成：AirPords $VERSION"
echo "  GitHub  https://github.com/$REPO/releases/tag/$TAG"
[ -z "$LZ_URL" ] || echo "  蓝奏云  $LZ_URL"
