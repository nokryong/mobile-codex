#!/usr/bin/env python3
"""test_taskmailbox.py — unittest suite for taskmailbox CLI."""
import io, json, shlex, subprocess, sys, tempfile, unittest
from pathlib import Path
from contextlib import redirect_stdout, redirect_stderr
from unittest import mock
import bridge_host as tm


def run_main(argv):
    with mock.patch.object(sys, "argv", ["taskmailbox"] + argv):
        out, err = io.StringIO(), io.StringIO()
        code = 0
        with redirect_stdout(out), redirect_stderr(err):
            try:
                code = tm.main()
            except SystemExit as e:
                code = e.code
    return code, out.getvalue(), err.getvalue()


GOOD_ID = "a" * 32
SER, PKG = "emulator-5554", "com.example.app"


TEST_DIR = tempfile.TemporaryDirectory(prefix="bridge-host-test-", dir=Path(__file__).parent)

def prompt_file(text="do the thing"):
    with tempfile.NamedTemporaryFile(delete=False, suffix=".txt", dir=TEST_DIR.name) as fh:
        fh.write(text.encode("utf-8"))
        return fh.name


class ArgsTests(unittest.TestCase):
    @mock.patch("bridge_host.subprocess.run")
    def test_bad_serial_and_package_rejected_before_subprocess(self, run):
        run.side_effect = AssertionError("must not reach adb")
        for serial, package in [("a b", PKG), (";rm -rf", PKG), (SER, "com.evil';sh"),
                                (SER, "Com.Bad"), (SER, "a"), (SER, ".com.x")]:
            code, _, err = run_main(["--serial", serial, "--package", package,
                                     "--id", GOOD_ID, "--prompt-file", prompt_file()])
            self.assertEqual(code, 2, err)
        for bad_id in ["A" * 32, "g" * 32, "abc"]:
            code, _, _ = run_main(["--serial", SER, "--package", PKG,
                                   "--id", bad_id, "--prompt-file", prompt_file()])
            self.assertEqual(code, 2)

    @mock.patch("bridge_host.subprocess.run")
    def test_prompt_size_and_utf8(self, run):
        run.side_effect = AssertionError("must not reach adb")
        big = prompt_file("x" * 4097)
        code, _, _ = run_main(["--serial", SER, "--package", PKG, "--id", GOOD_ID,
                               "--prompt-file", big])
        self.assertEqual(code, 2)
        with tempfile.NamedTemporaryFile(delete=False, suffix=".bin", dir=TEST_DIR.name) as fh:
            fh.write(b"\xff\xfe\x00bad")
            badpath = fh.name
        code, _, _ = run_main(["--serial", SER, "--package", PKG, "--id", GOOD_ID,
                               "--prompt-file", badpath])
        self.assertEqual(code, 2)
        code, _, _ = run_main(["--serial", SER, "--package", PKG, "--id", GOOD_ID])
        self.assertEqual(code, 2)


class SignedRequestTests(unittest.TestCase):
    def args(self):
        return ["--serial", SER, "--package", PKG, "--id", GOOD_ID,
                "--prompt-file", prompt_file(), "--host-key", "/fixture/private.pem"]

    @mock.patch("bridge_host.sign_prompt", return_value=b"fixture-proof")
    @mock.patch("bridge_host.adb")
    def test_signed_request_binds_device_expiry_and_false_flag(self, adb, sign):
        state = {"enrollmentId": "phone", "challenge": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                 "expiryMs": 1796568843056}
        adb.side_effect = [
            subprocess.CompletedProcess([], 0, json.dumps(state).encode(), b""),
            subprocess.CompletedProcess([], 0, b"PUBLISHED", b""),
        ]
        code, _, err = run_main(self.args())
        self.assertEqual(code, 0, err)
        sign.assert_called_once_with(Path("/fixture/private.pem"), "phone", bytes(32),
                                     "do the thing", state["expiryMs"])
        packet = json.loads(adb.call_args.kwargs["stdin"])
        self.assertEqual(packet["version"], 2)
        self.assertIs(packet["fullPhoneControl"], False)
        self.assertNotIn("createdAtMs", packet)

    @mock.patch("bridge_host.adb")
    def test_phone_control_option_is_unavailable(self, adb):
        adb.side_effect = AssertionError("must not reach adb")
        for option in ("--full-phone-control", "--no-full-phone-control"):
            code, _, _ = run_main(self.args() + [option])
            self.assertEqual(code, 2)

    @mock.patch("bridge_host.subprocess.run")
    def test_signed_proof_always_encodes_false_flag(self, run):
        run.return_value = subprocess.CompletedProcess([], 0, b"\x30" * 70, b"")
        proof = tm.sign_prompt(Path("/fixture/private.pem"), "phone", bytes(32), "do the thing", 1796568843056)
        flag_offset = 1 + (1 + len(b"SUBMIT_TASK")) + (1 + len(b"phone")) + (1 + 32) + (1 + 32)
        self.assertEqual(proof[flag_offset], 0)
        canonical = run.call_args.kwargs["input"].split(b"\n")
        self.assertEqual(canonical[5], b"0")

    @mock.patch("bridge_host.adb")
    def test_missing_challenge_does_not_publish_unsigned_fallback(self, adb):
        adb.return_value = subprocess.CompletedProcess([], 5, b"", b"")
        code, _, err = run_main(self.args())
        self.assertEqual(code, 1)
        self.assertIn("no current signing challenge", err)
        adb.assert_called_once()
        self.assertEqual(adb.call_args.args[2], tm.REMOTE_CHALLENGE)


class BoundaryTests(unittest.TestCase):
    @mock.patch("bridge_host.subprocess.run")
    def test_uncertain_submit_never_retries(self, run):
        run.return_value = subprocess.CompletedProcess([], returncode=1, stdout=b"", stderr=b"")
        code, _, err = run_main(["--serial", SER, "--package", PKG, "--id", GOOD_ID,
                                 "--prompt-file", prompt_file()])
        self.assertEqual(code, 1)
        self.assertIn("no retry", err)
        self.assertEqual(run.call_count, 1)
        argv = run.call_args.args[0]
        self.assertEqual(argv[0:2], ["adb", "-s"])
        self.assertEqual(argv[2], SER)
        self.assertEqual(argv[3:5], ["shell", "-T"])
        self.assertEqual(shlex.split(argv[-1]), ["run-as", PKG, "sh", "-c", tm.REMOTE_SUBMIT, "sh", GOOD_ID])
        self.assertNotIn("do the thing", argv[-1])

    @mock.patch("bridge_host.subprocess.run")
    def test_wrong_receipt_id_rejected_no_new_submit(self, run):
        wrong = json.dumps({"version": 1, "id": "b" * 32, "status": "running"}).encode()
        run.return_value = subprocess.CompletedProcess([], returncode=0, stdout=wrong, stderr=b"")
        code, _, _ = run_main(["--serial", SER, "--package", PKG, "--id", GOOD_ID, "--status"])
        self.assertEqual(code, 1)
        self.assertEqual(run.call_count, 1)

    @mock.patch("bridge_host.subprocess.run")
    def test_status_ok_and_bad_status_value(self, run):
        good = json.dumps({"version": 1, "id": GOOD_ID, "status": "running",
                           "reason": "queued"}).encode()
        run.return_value = subprocess.CompletedProcess([], returncode=0, stdout=good, stderr=b"")
        code, out, _ = run_main(["--serial", SER, "--package", PKG, "--id", GOOD_ID, "--status"])
        self.assertEqual(code, 0)
        self.assertIn("status: running", out)
        self.assertIn("reason: queued", out)
        bad = json.dumps({"version": 1, "id": GOOD_ID, "status": "weird"}).encode()
        run.return_value = subprocess.CompletedProcess([], returncode=0, stdout=bad, stderr=b"")
        code, _, _ = run_main(["--serial", SER, "--package", PKG, "--id", GOOD_ID, "--status"])
        self.assertEqual(code, 1)

    @mock.patch("bridge_host.subprocess.run")
    def test_submit_success_and_no_clobber_conflict(self, run):
        run.return_value = subprocess.CompletedProcess([], returncode=0,
                                                       stdout=b"PUBLISHED", stderr=b"")
        code, out, _ = run_main(["--serial", SER, "--package", PKG, "--id", GOOD_ID,
                                 "--prompt-file", prompt_file()])
        self.assertEqual(code, 0)
        self.assertIn("status: submitted", out)
        sent = run.call_args.kwargs.get("input")
        req = json.loads(sent.decode())
        self.assertEqual(req["id"], GOOD_ID)
        self.assertEqual(req["version"], 1)
        # prior request exists: ln fails remotely -> exit 4, reported, not retried
        run.return_value = subprocess.CompletedProcess([], returncode=4, stdout=b"", stderr=b"")
        code, _, err = run_main(["--serial", SER, "--package", PKG, "--id", GOOD_ID,
                                 "--prompt-file", prompt_file()])
        self.assertEqual(code, 1)
        self.assertIn("already published", err)
        self.assertEqual(run.call_count, 2)


class RemoteScriptTests(unittest.TestCase):
    def test_payload_is_data_and_duplicate_preserves_first_request(self):
        with tempfile.TemporaryDirectory(dir=TEST_DIR.name) as work:
            root = Path(work)
            inbox = root / "files/delegation/inbox"
            inbox.mkdir(parents=True)
            cmd = ["sh", "-c", tm.REMOTE_SUBMIT, "sh", GOOD_ID]
            payload = b'{"prompt":"$(touch should-not-run); echo injected"}'
            first = subprocess.run(cmd, cwd=root, input=payload, capture_output=True)
            second = subprocess.run(cmd, cwd=root, input=b"replacement", capture_output=True)
            self.assertEqual((first.returncode, first.stdout), (0, b"PUBLISHED"))
            self.assertEqual(second.returncode, 4)
            self.assertEqual((inbox / (GOOD_ID + ".json")).read_bytes(), payload)
            self.assertFalse((root / "should-not-run").exists())
            self.assertEqual(len(list(inbox.iterdir())), 1)


if __name__ == "__main__":
    unittest.main()
