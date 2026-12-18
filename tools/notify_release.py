"""核对最新正式版。仅在显式传入 --send 时向极光发送 Android 自定义消息。"""

import argparse
import base64
import hashlib
import http.client
import json
import os
import re
import sys
import time
import urllib.parse
import urllib.request

REPOSITORY = "YeKongYQ0205/yekong-english"
RELEASES = f"https://api.github.com/repos/{REPOSITORY}/releases"
LATEST = f"{RELEASES}/latest"
PUSH = "https://api.jpush.cn/v3/push"
TAG = re.compile(r"v[0-9]{1,9}\.[0-9]{1,9}(?:\.[0-9]{1,9})?")
MAX_RESPONSE = 512 * 1024
USER_AGENT = "Yekong-English-Release"
STORAGE = {"release-assets.githubusercontent.com", "objects.githubusercontent.com",
           "github-releases.githubusercontent.com"}


class ReleaseIssue(Exception):
    """只包含适合输出到工作流日志的诊断。"""


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


class AssetRedirect(urllib.request.HTTPRedirectHandler):
    max_redirections = 3

    def redirect_request(self, req, fp, code, msg, hdrs, newurl):
        target = urllib.parse.urlsplit(newurl)
        if (target.scheme == "https" and target.netloc.removesuffix(":443") in STORAGE
                and req.get_method() == "GET"):
            # 每一跳都创建匿名请求，不继承原请求头。
            return urllib.request.Request(newurl, headers={"User-Agent": USER_AGENT})
        return None


def read_response(request, limit, redirects=NoRedirect):
    with urllib.request.build_opener(redirects).open(request, timeout=20) as response:
        if response.status != 200:
            raise ValueError("Unexpected status")
        body = response.read(limit + 1)
        if len(body) > limit:
            raise ValueError("Response too large")
        return body


def request_json(url, *, payload=None, authorization=None, expected=dict):
    headers = {"User-Agent": USER_AGENT, "Accept": "application/json"}
    if authorization:
        headers["Authorization"] = authorization
        headers["Content-Type"] = "application/json"
    else:
        headers["X-GitHub-Api-Version"] = "2022-11-28"
    data = json.dumps(payload).encode() if payload else None
    request = urllib.request.Request(url, data=data, headers=headers)
    # 禁止将鉴权头随重定向转发到其他地址。
    result = json.loads(read_response(request, MAX_RESPONSE))
    if not isinstance(result, expected):
        raise ValueError("Unexpected response")
    return result


def version_parts(tag):
    # 与手机客户端 isNewer 一致，v1.3 和 v1.3.0 是同一版本。
    if not isinstance(tag, str) or not TAG.fullmatch(tag):
        raise ReleaseIssue("正式发布的标签格式错误，无法核对版本。")
    major, minor, *patch = tag[1:].split(".")
    return int(major), int(minor), int(patch[0]) if patch else 0


def tagged_code(tag):
    version_parts(tag)
    # 只读取正式 Git 标签下的配置文本，不执行标签中的任何代码。
    url = f"https://raw.githubusercontent.com/{REPOSITORY}/refs/tags/{tag}/app/build.gradle.kts"
    source = read_response(urllib.request.Request(url, headers={"User-Agent": USER_AGENT}), 128 * 1024)
    text = source.decode("utf-8")
    names = re.findall(r'(?m)^[ \t]*versionName\s*=\s*"([^"\r\n]+)"[ \t]*(?://.*)?\r?$', text)
    codes = re.findall(r'(?m)^[ \t]*versionCode\s*=\s*([0-9]+)[ \t]*(?://.*)?\r?$', text)
    if names != [tag] or len(codes) != 1 or int(codes[0]) <= 0:
        raise ReleaseIssue(f"无法从 {tag} 标签核对唯一的 versionName 和 versionCode。")
    return int(codes[0])


def previous_tag(current):
    # 发布后 /latest 已指向本次发布。从近期发布中排除当前标签、草稿和预发布。
    page = 1
    while True:
        history = request_json(f"{RELEASES}?per_page=20&page={page}", expected=list)
        stable = [r.get("tag_name") for r in history if r.get("draft") is False
                  and r.get("prerelease") is False and r.get("tag_name") != current]
        if stable:
            return max(stable, key=version_parts)
        if len(history) < 20:
            raise ReleaseIssue("未找到可用于核对的上一正式发布。")
        page += 1


def check_upgrade(tag, code, previous):
    if version_parts(tag) <= version_parts(previous):
        raise ReleaseIssue(f"versionName 必须高于上一正式版 {previous}。")
    old_code = tagged_code(previous)
    if type(code) is not int or code <= old_code:
        raise ReleaseIssue(f"versionCode 必须大于 {previous} 的版本码 {old_code}。")


def check_build(tag, path):
    with open(path, encoding="utf-8") as metadata:
        build = json.load(metadata)
    element, = build["elements"]
    if build["applicationId"] != "io.github.wordbar" or element["versionName"] != tag:
        raise ReleaseIssue("构建产物的包名或版本名与正式发布要求不一致。")
    latest = request_json(LATEST)
    if latest.get("draft") is not False or latest.get("prerelease") is not False:
        raise ReleaseIssue("未能确认上一正式发布。")
    check_upgrade(tag, element["versionCode"], latest["tag_name"])


def uploaded_asset(release, name, limit):
    matches = [a for a in release.get("assets", []) if a.get("name") == name]
    if len(matches) != 1:
        return None
    asset = matches[0]
    url = f"https://github.com/{REPOSITORY}/releases/download/{release['tag_name']}/{name}"
    size = asset.get("size")
    if (asset.get("state") != "uploaded" or asset.get("browser_download_url") != url
            or type(size) is not int or not 0 < size <= limit):
        return None
    return asset


def ready(release, tag):
    if (not TAG.fullmatch(tag) or release.get("draft") is not False
            or release.get("prerelease") is not False or release.get("tag_name") != tag):
        return False
    filename = f"yekong-english-{tag}.apk"
    apk = uploaded_asset(release, filename, 256 * 1024 * 1024)
    checksum = uploaded_asset(release, filename + ".sha256", 1024)
    if not apk or not checksum or checksum["size"] < 64 + 1 + len(filename):
        return False
    digest = apk.get("digest") or ""
    if not re.fullmatch(r"sha256:[0-9a-fA-F]{64}", digest):
        return False

    # 与客户端核对相同的单行内容。只下载校验文件，不下载 APK。
    request = urllib.request.Request(checksum["browser_download_url"], headers={"User-Agent": USER_AGENT})
    body = read_response(request, 1024, AssetRedirect)
    if len(body) != checksum["size"]:
        return False
    if checksum.get("digest") and checksum["digest"].lower() != "sha256:" + hashlib.sha256(body).hexdigest():
        return False
    parts = re.split(rb"[ \t]+", body.strip(), maxsplit=1)
    return len(parts) == 2 and parts[1] == filename.encode() and parts[0].lower() == digest[7:].lower().encode()


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("tag", help="正式版标签，如 v1.4")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--send", action="store_true", help="向此极光应用的 Android 设备发送版本提示")
    mode.add_argument("--check-build", metavar="FILE", help="发布前核对 Gradle output-metadata.json 和上一正式版")
    parser.add_argument("--wait", action="store_true", help="等待 GitHub 发布信息和文件可用")
    args = parser.parse_args(argv)
    if not TAG.fullmatch(args.tag) or os.getenv("GITHUB_REPOSITORY", REPOSITORY) != REPOSITORY:
        print("仓库或正式版标签不符合要求。", file=sys.stderr)
        return 1
    if args.send:
        key = os.getenv("JPUSH_APP_KEY", "").strip()
        secret = os.getenv("JPUSH_MASTER_SECRET", "").strip()
        if not re.fullmatch(r"[a-fA-F0-9]{24}", key) or not secret:
            print("请先完成极光推送配置。", file=sys.stderr)
            return 1

    try:
        if args.check_build:
            check_build(args.tag, args.check_build)
            print(f"{args.tag} 构建版本核对通过。")
            return 0

        # 只重试只读请求。发布事件可能早于资产上传完成或 /latest 缓存刷新。
        attempts = 12 if args.wait else 1
        for attempt in range(attempts):
            try:
                if ready(request_json(LATEST), args.tag):
                    break
            except (OSError, http.client.HTTPException, ValueError, TypeError, AttributeError):
                pass
            if attempt + 1 < attempts:
                time.sleep(10)
        else:
            raise ReleaseIssue("最新正式版、APK 或 .sha256 内容未通过核对，未发送推送。")
        check_upgrade(args.tag, tagged_code(args.tag), previous_tag(args.tag))
    except ReleaseIssue as error:
        print(error, file=sys.stderr)
        return 1
    except (OSError, http.client.HTTPException, ValueError, TypeError, KeyError, AttributeError):
        print("无法读取构建信息或 GitHub 正式发布历史，已停止版本核对。", file=sys.stderr)
        return 1

    if not args.send:
        print(f"{args.tag} 发布信息核对通过，仅检查，未发送推送。")
        return 0

    payload = {
        "platform": ["android"],
        "audience": "all",
        "message": {"msg_content": f"yekong-release:{args.tag}"},
        "options": {"time_to_live": 86400},
    }
    basic = base64.b64encode(f"{key}:{secret}".encode()).decode("ascii")
    try:
        result = request_json(PUSH, payload=payload, authorization=f"Basic {basic}")
        if not result.get("msg_id") or "error" in result:
            raise ValueError("No receipt")
    except (OSError, http.client.HTTPException, ValueError):
        # 不回显请求、凭据、响应体或异常详情。超时后先核对极光记录，以免重复群发。
        print("未取得极光受理回执，请先在极光控制台核对推送记录。", file=sys.stderr)
        return 1
    print(f"极光已受理 {args.tag} 版本提醒。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
