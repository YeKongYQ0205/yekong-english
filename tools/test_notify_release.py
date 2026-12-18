import contextlib
import hashlib
import http.client
import io
import json
import os
import unittest
from unittest.mock import MagicMock, patch

import notify_release as notify


TAG = "v1.10.1"
NAME = f"yekong-english-{TAG}.apk"
REPO = "YeKongYQ0205/yekong-english"
RELEASES = f"https://api.github.com/repos/{REPO}/releases"
RAW = f"https://raw.githubusercontent.com/{REPO}/refs/tags"
CHECKSUM_URL = f"https://github.com/{REPO}/releases/download/{TAG}/{NAME}.sha256"
CHECKSUM = ("a" * 64 + f"  {NAME}\n").encode()
PREVIOUS = "v1.9"


def build_file(tag, code):
    return f'    versionCode = {code}\n    versionName = "{tag}"\n'.encode()


def release():
    def asset(name):
        return {
            "name": name,
            "state": "uploaded",
            "size": len(CHECKSUM) if name.endswith(".sha256") else 128,
            "digest": "sha256:" + (hashlib.sha256(CHECKSUM).hexdigest() if name.endswith(".sha256") else "a" * 64),
            "browser_download_url": f"https://github.com/{REPO}/releases/download/{TAG}/{name}",
        }

    return {
        "tag_name": TAG,
        "draft": False,
        "prerelease": False,
        "body": "This must not appear in push messages",
        "assets": [asset(NAME), asset(NAME + ".sha256")],
    }


class ReleaseNotificationTest(unittest.TestCase):
    def setUp(self):
        self.out = io.StringIO()
        for ctx in (contextlib.redirect_stdout(self.out), contextlib.redirect_stderr(self.out)):
            self.enterContext(ctx)
        self.enterContext(patch.dict(os.environ, {}, clear=True))
        self.history = [
            {"tag_name": TAG, "draft": False, "prerelease": False},
            {"tag_name": "v2.0", "draft": False, "prerelease": True},
            {"tag_name": "v3.0", "draft": True, "prerelease": False},
            {"tag_name": PREVIOUS, "draft": False, "prerelease": False},
        ]
        self.urls = {
            f"{RELEASES}/latest": release(),
            f"{RELEASES}?per_page=20&page=1": self.history,
            f"{RAW}/{PREVIOUS}/app/build.gradle.kts": build_file(PREVIOUS, 10),
            f"{RAW}/{TAG}/app/build.gradle.kts": build_file(TAG, 11),
            CHECKSUM_URL: CHECKSUM,
            notify.PUSH: {"msg_id": 123},
        }
        self.requests = []
        builder = self.enterContext(patch.object(notify.urllib.request, "build_opener"))
        builder.return_value.open.side_effect = self.open_url

    def open_url(self, request, timeout):
        self.requests.append(request)
        self.assertIn(request.full_url, self.urls)
        result = self.urls[request.full_url]
        if callable(result):
            result = result()
        if isinstance(result, Exception):
            raise result
        response = MagicMock()
        response.__enter__.return_value = response
        response.status = 200
        body = result if isinstance(result, bytes) else json.dumps(result).encode()
        response.read.side_effect = io.BytesIO(body).read
        return response

    def posts(self):
        return [r for r in self.requests if r.get_method() == "POST"]

    def configure(self):
        os.environ.update(JPUSH_APP_KEY="ab" * 12, JPUSH_MASTER_SECRET="fake-private-test-value")

    def test_dry_run_never_posts_even_with_credentials(self):
        self.configure()
        self.assertEqual(0, notify.main([TAG]))
        self.assertEqual([], self.posts())
        self.assertIn(CHECKSUM_URL, [r.full_url for r in self.requests])
        self.assertTrue(all(not r.has_header("Authorization") for r in self.requests))
        self.assertIn(TAG, self.out.getvalue())

    def test_partial_option_is_not_permission_to_send(self):
        self.configure()
        with self.assertRaises(SystemExit):
            notify.main([TAG, "--s"])
        self.assertEqual([], self.requests)

    def test_sends_only_android_version_hint_to_jpush(self):
        self.configure()
        self.assertEqual(0, notify.main([TAG, "--send"]))
        post, = self.posts()
        self.assertEqual("https://api.jpush.cn/v3/push", post.full_url)
        self.assertTrue(post.get_header("Authorization").startswith("Basic "))
        self.assertTrue(all(not r.has_header("Authorization") for r in self.requests if r is not post))
        payload = json.loads(post.data)
        self.assertEqual(["android"], payload["platform"])
        self.assertEqual("all", payload["audience"])
        self.assertEqual({"msg_content": f"yekong-release:{TAG}"}, payload["message"])
        self.assertNotIn("notification", payload)
        self.assertNotIn("http", json.dumps(payload))
        self.assertNotIn("fake-private", self.out.getvalue())
        self.assertNotIn(post.get_header("Authorization"), self.out.getvalue())

    def test_invalid_and_unpublished_versions_cannot_trigger_push(self):
        self.configure()
        for tag in ("v2", "v1.10-beta", "v1.3;cmd", "v1.0.1.2", "v1234567890.2", "v1.0\n"):
            with self.subTest(tag=tag):
                self.assertNotEqual(0, notify.main([tag, "--send"]))
        self.assertEqual([], self.requests)
        for key, value in (("draft", True), ("prerelease", True), ("tag_name", "v2.0"), ("assets", [])):
            self.requests.clear()
            self.urls[notify.LATEST] = {**release(), key: value}
            self.assertNotEqual(0, notify.main([TAG, "--send"]))
            self.assertEqual([notify.LATEST], [r.full_url for r in self.requests])

    def test_rejects_unavailable_or_non_repository_artifacts(self):
        self.configure()
        for key, value in (
            ("browser_download_url", "https://example.org/test.apk"),
            ("size", 0),
            ("state", "open"),
            ("digest", "sha256:bad"),
            ("name", "other.apk"),
        ):
            self.requests.clear()
            metadata = release()
            metadata["assets"][0][key] = value
            self.urls[notify.LATEST] = metadata
            self.assertNotEqual(0, notify.main([TAG, "--send"]))
            self.assertEqual([notify.LATEST], [r.full_url for r in self.requests])

    def test_bad_companion_file_never_triggers_push_even_if_its_own_digest_is_correct(self):
        self.configure()
        for data in (b"x", CHECKSUM.replace(b"a", b"b", 1), CHECKSUM.replace(b".apk", b".zip"),
                     CHECKSUM * 2, b"\xff" + CHECKSUM):
            with self.subTest(data=data):
                self.urls[CHECKSUM_URL] = data
                self.urls[notify.LATEST]["assets"][1].update(
                    size=len(data), digest="sha256:" + hashlib.sha256(data).hexdigest(),
                )
                self.assertNotEqual(0, notify.main([TAG, "--send"]))
                self.assertEqual([], self.posts())

    def test_rejects_truncated_changed_or_unavailable_checksum(self):
        self.configure()
        for data in (CHECKSUM.rstrip(), CHECKSUM.replace(b"  ", b" \t"),
                     b"x" * 1025, OSError("temporary private url")):
            self.urls[CHECKSUM_URL] = data
            self.assertNotEqual(0, notify.main([TAG, "--send"]))
            self.assertEqual([], self.posts())
        self.assertNotIn("temporary private url", self.out.getvalue())

    def test_accepts_crlf_and_uppercase_hash_in_companion(self):
        data = ("A" * 64 + f"\t{NAME}\r\n").encode()
        self.urls[CHECKSUM_URL] = data
        self.urls[notify.LATEST]["assets"][1].update(size=len(data), digest=None)
        self.assertEqual(0, notify.main([TAG]))

    def test_looks_past_previews_to_find_the_last_stable_build(self):
        self.urls[f"{RELEASES}?per_page=20&page=1"] = [self.history[1]] * 20
        self.urls[f"{RELEASES}?per_page=20&page=2"] = [self.history[-1]]
        self.assertEqual(0, notify.main([TAG]))
        self.urls[f"{RELEASES}?per_page=20&page=2"] = []
        self.assertNotEqual(0, notify.main([TAG]))

    def test_manually_published_tag_must_name_a_newer_build(self):
        self.configure()
        for data in (build_file(TAG, 10), build_file(TAG, 9), build_file("v3.0", 11),
                     b"", build_file(TAG, 11) + b"versionCode = 12\n"):
            with self.subTest(build=data):
                self.urls[f"{RAW}/{TAG}/app/build.gradle.kts"] = data
                self.assertNotEqual(0, notify.main([TAG, "--send"]))
                self.assertEqual([], self.posts())

    def test_manually_marking_an_older_release_latest_is_not_an_upgrade(self):
        self.configure()
        self.history.append({"tag_name": "v1.11", "draft": False, "prerelease": False})
        self.urls[f"{RAW}/v1.11/app/build.gradle.kts"] = build_file("v1.11", 9)
        self.assertNotEqual(0, notify.main([TAG, "--send"]))
        self.assertEqual([], self.posts())

    def check_build(self, tag, code, name=None):
        self.urls[notify.LATEST] = self.history[-1]
        metadata = {"applicationId": "io.github.wordbar", "elements": [
            {"versionCode": code, "versionName": name or tag},
        ]}
        with patch("builtins.open", return_value=io.StringIO(json.dumps(metadata))):
            return notify.main([tag, "--check-build", "output-metadata.json"])

    def test_release_build_must_advance_both_numbers_and_match_the_tag(self):
        self.assertEqual(0, self.check_build("v1.10", 11))
        for version, code in (("v1.9.0", 11), ("v1.09", 11), ("v1.8.9", 11),
                              ("v1.10", 9), ("v1.10", 10), ("v1.10", "11")):
            with self.subTest(tag=version, code=code):
                self.assertNotEqual(0, self.check_build(version, code))
        self.assertNotEqual(0, self.check_build("v1.10", 11, name="v1.11"))
        self.assertEqual([], self.posts())

    def test_release_build_fails_closed_if_previous_tag_cannot_be_verified(self):
        for data in (OSError("private address"), build_file("v1.8", 8), b"versionCode = 8"):
            self.urls[f"{RAW}/{PREVIOUS}/app/build.gradle.kts"] = data
            self.assertNotEqual(0, self.check_build("v1.10", 11))
        self.assertNotIn("private address", self.out.getvalue())

    def test_waits_for_assets_but_does_not_retry_a_post(self):
        self.configure()
        self.urls[notify.LATEST] = iter([{**release(), "assets": []}, release()]).__next__
        self.urls[notify.PUSH] = OSError("fake-private-test-value")
        with patch.object(notify.time, "sleep") as sleep:
            self.assertNotEqual(0, notify.main([TAG, "--send", "--wait"]))
        self.assertEqual(1, len(self.posts()))
        sleep.assert_called_once()
        self.assertNotIn("fake-private", self.out.getvalue())

    def test_missing_configuration_and_api_rejection_never_report_success(self):
        self.assertNotEqual(0, notify.main([TAG, "--send"]))
        self.assertEqual([], self.posts())
        self.configure()
        self.urls[notify.PUSH] = {"error": {"message": "fake-private-test-value"}}
        self.assertNotEqual(0, notify.main([TAG, "--send"]))
        self.assertNotIn("fake-private", self.out.getvalue())

    def test_cannot_send_from_a_fork(self):
        self.configure()
        os.environ["GITHUB_REPOSITORY"] = "someone/fork"
        self.assertNotEqual(0, notify.main([TAG, "--send"]))
        self.assertEqual([], self.requests)

    def test_interrupted_response_does_not_leak_provider_details_or_retry_send(self):
        self.configure()
        self.urls[notify.PUSH] = http.client.BadStatusLine("fake-private-test-value")
        self.assertNotEqual(0, notify.main([TAG, "--send"]))
        self.assertEqual(1, len(self.posts()))
        self.assertNotIn("fake-private", self.out.getvalue())


class TransportTest(unittest.TestCase):
    def test_only_public_github_storage_redirects_are_accepted_for_checksum(self):
        redirect = notify.AssetRedirect()
        request = notify.urllib.request.Request(CHECKSUM_URL)
        domain = "release-assets.githubusercontent.com"
        valid = f"https://{domain}/asset?sig=example"
        next_request = redirect.redirect_request(request, None, 302, "", {}, valid)
        self.assertEqual(valid, next_request.full_url)
        self.assertFalse(next_request.has_header("Authorization"))
        for url in (f"http://{domain}/asset", f"https://{domain}:444/asset",
                    f"https://{domain}.bad.org/asset", f"https://user@{domain}/asset",
                    f"https://{domain}@bad.org/asset", "file:///tmp/file"):
            self.assertIsNone(redirect.redirect_request(request, None, 302, "", {}, url))

    def test_github_is_anonymous_and_authorized_request_cannot_redirect(self):
        with patch.object(notify.urllib.request, "build_opener") as builder:
            response = builder.return_value.open.return_value.__enter__.return_value
            response.status = 200
            response.read.return_value = b"{}"
            notify.request_json(notify.LATEST)
            request = builder.return_value.open.call_args.args[0]
            self.assertFalse(request.has_header("Authorization"))
            self.assertEqual("GET", request.get_method())
            notify.request_json(notify.PUSH, payload={"message": {}}, authorization="Basic dummy")
            request = builder.return_value.open.call_args.args[0]
            self.assertEqual("POST", request.get_method())
            self.assertIsNone(builder.call_args.args[0].redirect_request(
                request, MagicMock(), 302, "Found", {}, "https://example.org/"
            ))

    def test_refuses_oversized_metadata_even_if_it_is_valid_json(self):
        with patch.object(notify.urllib.request, "build_opener") as builder:
            response = builder.return_value.open.return_value.__enter__.return_value
            response.status = 200
            response.read.return_value = b"{}" + b" " * (512 * 1024)
            with self.assertRaises(ValueError):
                notify.request_json(notify.LATEST)


if __name__ == "__main__":
    unittest.main()
