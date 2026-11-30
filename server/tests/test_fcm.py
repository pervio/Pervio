"""FCM relay/SSH registration regression tests; no real credentials/network."""
import contextlib
import importlib.machinery
import importlib.util
import io
import json
import os
from pathlib import Path
import stat
import tempfile
import threading
import unittest
from unittest.mock import patch
import urllib.error
import urllib.request

ROOT = Path(__file__).resolve().parents[1]


def load(name, path):
    loader = importlib.machinery.SourceFileLoader(name, str(path))
    spec = importlib.util.spec_from_loader(name, loader)
    mod = importlib.util.module_from_spec(spec)
    loader.exec_module(mod)
    return mod


gateway = load("fcm_test_gateway", ROOT / "gateway/pervio-push-gateway.py")
fcm = gateway.fcm
push = load("fcm_test_push", ROOT / "bin/pervio-push")
TOKEN = "AbCdEf0123456789_-:ThisIsOnlyAFakeToken"
# pervio-push's paths under the person's home, other than the FCM ones each test points at its own directory.
PINNED = ("TOKENS_DIR", "BARE_TOKENS_DIR", "LA_TOKENS_DIR", "APNS_DIR", "GATEWAY_FILE")


class FcmTest(unittest.TestCase):
    def setUp(self):
        fcm._hits.clear()
        fcm._global.clear()
        self.tmp = tempfile.TemporaryDirectory()
        self.old = push.FCM_TOKENS_DIR
        push.FCM_TOKENS_DIR = self.tmp.name
        # Every other place pervio-push keeps phones, keys and its relay's address is this test's own as well:
        # a send here used to look through the real ~/.pervio/push/tokens for the iPhones this computer knows.
        self.home = tempfile.TemporaryDirectory()
        self.pinned = {name: getattr(push, name) for name in PINNED}
        for name in PINNED:
            setattr(push, name, os.path.join(self.home.name, name.lower()))

    def tearDown(self):
        import shutil
        shutil.rmtree(push.fcm_full_dir(), ignore_errors=True)
        push.FCM_TOKENS_DIR = self.old
        for name, was in self.pinned.items():
            setattr(push, name, was)
        self.home.cleanup()
        self.tmp.cleanup()

    def register(self, device="phone-1", token=TOKEN, mode=None):
        with patch("sys.stdin", io.StringIO(token)):
            return push.register_fcm(["--device", device] + (["--mode", mode] if mode else []))

    def test_case_sensitive_token_and_validation(self):
        self.assertTrue(fcm.valid_token(TOKEN))
        for bad in [None, [], 0, "", "x" * 2049, TOKEN + "\n", TOKEN + "/../", TOKEN + " "]:
            self.assertFalse(fcm.valid_token(bad))

    def test_fixed_project_payload_and_no_private_content(self):
        request = fcm.message(TOKEN)
        self.assertEqual(request["token"], TOKEN)
        self.assertEqual(request["android"]["restricted_package_name"], "app.pervio")
        self.assertEqual(request["android"]["notification"]["body_loc_key"], "push_status_updated")
        self.assertNotIn("data", request)
        self.assertNotIn("topic", request)
        self.assertNotIn("body", request["notification"])

    def test_registration_permissions_and_rotation(self):
        self.assertEqual(self.register(), 0)
        path = Path(self.tmp.name) / "phone-1"
        self.assertEqual(stat.S_IMODE(path.stat().st_mode), 0o600)
        self.assertEqual(path.read_text(), TOKEN)
        self.assertEqual(self.register(token=TOKEN + "New"), 0)
        self.assertEqual(path.read_text(), TOKEN + "New")
        self.assertEqual(len(list(Path(self.tmp.name).iterdir())), 1)

    def test_registration_rejects_traversal_and_oversize(self):
        for device in ["..", "../escape", "/tmp/escape", "a;echo hi", "", "a" * 129]:
            self.assertEqual(self.register(device=device), 2)
        self.assertEqual(self.register(token="x" * 2049), 2)
        self.assertFalse(list(Path(self.tmp.name).iterdir()))

    def test_device_scope_and_unregister(self):
        self.register()
        self.register("phone-2", TOKEN + "2")
        self.assertEqual(len(push.fcm_tokens()), 2)
        self.assertEqual([t for _, t in push.fcm_tokens("phone-2")], [TOKEN + "2"])
        self.assertEqual(self.register(token="off"), 0)
        self.assertFalse(push.fcm_tokens("phone-1"))
        self.assertEqual(len(push.fcm_tokens("phone-2")), 1)

    def test_symlink_ignored(self):
        (Path(self.tmp.name) / "phone-1").symlink_to("/etc/passwd")
        self.assertEqual(push.fcm_tokens(), [])

    def test_dry_run_never_sends_and_never_prints_token(self):
        self.register()
        output = io.StringIO()
        with patch.object(push.subprocess, "run") as send, contextlib.redirect_stderr(output):
            push.send_fcm("phone-1", dry=True)
            send.assert_not_called()
        self.assertNotIn(TOKEN, output.getvalue())

    def test_token_is_on_stdin_not_argv_and_content_is_generic(self):
        self.register()
        with patch.object(push, "gateway_url", return_value="https://push.pervio.dev"), \
             patch.object(push.subprocess, "run") as run:
            run.return_value.stdout = b'{"ok":true}'
            push.cmd_send(["--device", "phone-1", "--title", "secret project", "--body", "secret conversation"])
            args, kwargs = run.call_args
            self.assertNotIn(TOKEN, " ".join(args[0]))
            self.assertEqual(json.loads(kwargs["input"]), {"token": TOKEN})
            self.assertNotIn(b"secret", kwargs["input"])

    def test_only_unregistered_deletes_token(self):
        self.register()
        with patch.object(push, "gateway_url", return_value="https://push.pervio.dev"), \
             patch.object(push.subprocess, "run") as run:
            for reason in ["PERMISSION_DENIED", "UNAUTHENTICATED", "INVALID_ARGUMENT"]:
                run.return_value.stdout = json.dumps({"ok": False, "errorCode": reason}).encode()
                push.send_fcm("phone-1")
                self.assertEqual(len(push.fcm_tokens()), 1)
            run.return_value.stdout = b'{"ok":false,"errorCode":"UNREGISTERED"}'
            push.send_fcm("phone-1")
            self.assertFalse(push.fcm_tokens())

    # ---- the three choices (2026-11-27): the thread a tap opens, and words only for "full"

    def test_a_phone_files_its_choice_and_one_choice_replaces_the_other(self):
        self.assertEqual(self.register(mode="full"), 0)
        full = Path(push.fcm_full_dir()) / "phone-1"
        self.assertEqual(full.read_text(), TOKEN)
        self.assertEqual(stat.S_IMODE(full.stat().st_mode), 0o600)
        self.assertTrue(push.fcm_is_full(push.fcm_tokens("phone-1")[0][0]))
        # Back to the fixed sentence: out of the full directory, into the old one.
        self.assertEqual(self.register(mode="nocontent"), 0)
        self.assertFalse(full.exists())
        self.assertFalse(push.fcm_is_full(push.fcm_tokens("phone-1")[0][0]))
        # A phone that names no choice is where it always was: the fixed sentence.
        self.register(mode="full")
        self.assertEqual(self.register(), 0)
        self.assertFalse(full.exists())
        self.assertEqual(len(push.fcm_tokens("phone-1")), 1)
        # Off takes it out of both, whichever it was in.
        self.register(mode="full")
        self.assertEqual(self.register(token="off"), 0)
        self.assertEqual(push.fcm_tokens(), [])
        for bad in [["--device", "phone-1", "--mode", "loud"], ["--device", "phone-1", "--mode"], ["--mode", "full", "--device", "phone-1"]]:
            with patch("sys.stdin", io.StringIO(TOKEN)):
                self.assertEqual(push.register_fcm(bad), 2)

    def test_what_each_phone_is_sent(self):
        self.register("quiet")
        self.register("loud", TOKEN + "L", mode="full")
        sent = {}
        def run(cmd, input, **kw):
            req = json.loads(input)
            sent[req["token"]] = req
            out = type("P", (), {})()
            out.stdout = b'{"ok":true}'
            return out
        # Only this test's own phones: the iPhones this computer really knows are not asked about (and nothing reaches them —
        # every request goes through the replaced subprocess.run).
        with patch.object(push, "gateway_url", return_value="https://push.pervio.dev"), patch.object(push.subprocess, "run", side_effect=run), \
             patch.object(push, "apns_recipients", return_value=[]), patch.object(push, "find_key", return_value=None):
            push.cmd_send(["--title", "secret project", "--body", "the task\x07 said\nthis", "--thread", "pervio-run-0123456789ab"])
        # The fixed sentence, and the thread a tap opens: none of the words.
        self.assertEqual(sent[TOKEN], {"token": TOKEN, "thread": "pervio-run-0123456789ab"})
        # Full: the words as well, plain.
        self.assertEqual(sent[TOKEN + "L"], {"token": TOKEN + "L", "thread": "pervio-run-0123456789ab", "title": "secret project", "body": "the task  said\nthis"})
        # Cut to what a notification shows; a thread that is not of the fixed shape is not sent at all.
        req = push.fcm_request(TOKEN, True, "t" * 500, "b" * 900, "pervio-run-x; rm -rf /")
        self.assertEqual((len(req["title"]), len(req["body"])), (120, 300))
        self.assertNotIn("thread", req)
        self.assertEqual(push.fcm_request(TOKEN, True, "only a title", "", ""), {"token": TOKEN, "body": "only a title"})
        self.assertEqual(push.fcm_request(TOKEN, False, "t", "b", "pervio-wf-abc"), {"token": TOKEN, "thread": "pervio-wf-abc"})

    def test_a_relay_not_yet_updated_still_delivers_the_fixed_sentence(self):
        self.register(mode="full")
        calls = []
        def run(cmd, input, **kw):
            req = json.loads(input)
            calls.append(req)
            out = type("P", (), {})()
            out.stdout = b'{"ok":false,"error":"invalid request"}' if len(req) > 1 else b'{"ok":true}'
            return out
        with patch.object(push, "gateway_url", return_value="https://push.pervio.dev"), patch.object(push.subprocess, "run", side_effect=run):
            push.send_fcm("phone-1", title="t", body="b", thread="pervio-run-abc")
        self.assertEqual(calls[-1], {"token": TOKEN})
        self.assertEqual(len(calls), 2)
        self.assertEqual(len(push.fcm_tokens()), 1, "a refusal of the shape never deletes the phone")

    def test_the_relay_builds_what_it_is_asked_and_nothing_else(self):
        plain = fcm.message(TOKEN, thread="pervio-run-abc")
        self.assertEqual(plain["data"], {"thread": "pervio-run-abc"})
        self.assertEqual(plain["android"]["notification"]["body_loc_key"], "push_status_updated")
        self.assertNotIn("body", plain["notification"])
        full = fcm.message(TOKEN, thread="pervio-wf-1", title="site", body="tidy the header")
        self.assertEqual(full["notification"], {"title": "site", "body": "tidy the header"})
        self.assertNotIn("body_loc_key", full["android"]["notification"])
        for good in ["pervio-run-0123456789ab", "pervio-wf-wf1a2b", "pervio-group-9aa7eacf05c9", "pervio-digest", "pervio-approve"]:
            self.assertTrue(fcm.valid_thread(good), good)
        for bad in ["", "run-1", "pervio-run-", "pervio-RUN-1", "pervio-run-a/b", "pervio-run-a b", "pervio-run-" + "a" * 65, None, 5]:
            self.assertFalse(fcm.valid_thread(bad), bad)
        self.assertTrue(fcm.valid_text("a\nb", 10)); self.assertFalse(fcm.valid_text("a\x1b[31m", 20)); self.assertFalse(fcm.valid_text("x" * 11, 10)); self.assertFalse(fcm.valid_text("", 10))

    def test_rate_limits_and_expiry(self):
        self.assertEqual(sum(fcm.rate_ok("source", TOKEN, now=10000) for _ in range(125)), 120)
        self.assertTrue(fcm.rate_ok("source", TOKEN, now=14000))

    def test_auth_exchange_uses_expected_project(self):
        key = Path(self.tmp.name) / "key.json"
        key.write_text(json.dumps({"type": "service_account", "project_id": "wrong-project"}))
        with patch.object(fcm, "CREDENTIALS", str(key)), patch.object(fcm, "_access", ("", 0)), \
             patch.object(fcm.subprocess, "run") as sign:
            with self.assertRaises(ValueError):
                fcm.access_token()
            sign.assert_not_called()

    def test_upstream_errors_are_redacted(self):
        upstream = {"error": {"status": "INVALID_ARGUMENT", "message": TOKEN,
                    "details": [{"@type": "type.googleapis.com/google.firebase.fcm.v1.FcmError",
                                 "errorCode": "UNREGISTERED"}]}}
        with patch.object(fcm, "access_token", return_value="credential"), \
             patch.object(fcm, "_post", return_value=(404, upstream)) as post:
            self.assertEqual(fcm.send(TOKEN), (404, "UNREGISTERED"))
            self.assertEqual(post.call_args.args[0],
                             "https://fcm.googleapis.com/v1/projects/pervio-b0351/messages:send")

    def test_http_routes_and_no_cross_platform_dispatch(self):
        server = gateway.Server(("127.0.0.1", 0), gateway.Handler)
        worker = threading.Thread(target=server.serve_forever, daemon=True)
        worker.start()
        base = "http://127.0.0.1:%d" % server.server_port
        def post(payload):
            req = urllib.request.Request(base + "/v1/fcm/push", json.dumps(payload).encode(),
                                         {"Content-Type": "application/json"})
            try:
                with urllib.request.urlopen(req) as response:
                    return response.status, json.load(response)
            except urllib.error.HTTPError as error:
                try:
                    return error.code, json.load(error)
                finally:
                    error.close()
        try:
            with patch.object(fcm, "ready", return_value=True), \
                 patch.object(fcm, "send", return_value=(200, "")) as send, \
                 patch.object(gateway, "curl_send") as apns:
                for invalid in [None, [], {}, {"token": TOKEN, "topic": "evil"}, {"token": TOKEN, "payload": {}},
                                {"token": TOKEN, "thread": "not a thread"}, {"token": TOKEN, "title": "a title alone"},
                                {"token": TOKEN, "body": "x" * 301}, {"token": TOKEN, "body": "bell\x07"}, {"thread": "pervio-run-abc"},
                                {"token": TOKEN, "body": "b", "url": "https://evil"}]:
                    self.assertEqual(post(invalid)[0], 400, invalid)
                send.assert_not_called()
                self.assertEqual(post({"token": TOKEN})[0], 200)
                send.assert_called_once_with(TOKEN, thread="", title="", body="")
                self.assertEqual(post({"token": TOKEN, "thread": "pervio-run-abc", "title": "site", "body": "done"})[0], 200)
                self.assertEqual(send.call_args, ((TOKEN,), {"thread": "pervio-run-abc", "title": "site", "body": "done"}))
                apns.assert_not_called()
            with patch.object(fcm, "ready", return_value=False):
                self.assertEqual(post({"token": TOKEN})[0], 503)
        finally:
            server.shutdown()
            server.server_close()
            worker.join()


if __name__ == "__main__":
    unittest.main()
