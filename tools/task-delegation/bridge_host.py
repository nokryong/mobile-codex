#!/usr/bin/env python3
"""taskmailbox.py — submit a task request to an Android app-private mailbox via adb."""
import argparse, base64, json, re, shlex, subprocess, sys, time
from pathlib import Path

from host_task_proof import sign_prompt

MAX_PROMPT_BYTES = 4096
MAX_REQUEST_BYTES = 16 * 1024
MAX_RESULT_BYTES = 16 * 1024
ALLOWED_STATUS = ("running", "rejected", "completed", "failed", "interrupted", "uncertain")
MAX_STATUS_LEN = 16
HEX32 = re.compile(r"^[0-9a-f]{32}$")
SERIAL_RE = re.compile(r"^[A-Za-z0-9._-]{1,64}$")
PKG_RE = re.compile(r"^[a-z][a-z0-9_]*(?:\.[a-z][a-z0-9_]*){1,4}$")

# Fixed remote scripts (no caller-supplied commands; id passed as positional sh arg).
REMOTE_SUBMIT = (
    'umask 077; d=files/delegation/inbox; target="$d/$1.json"; lock="$d/.$1.publish"; '
    'mkdir "$lock" || exit 4; stage=""; '
    """trap 'test -z "$stage" || rm -f -- "$stage"; rmdir -- "$lock"' EXIT; """
    'test ! -e "$target" || exit 4; '
    'stage=$(mktemp "$d/.$1.XXXXXX") || exit 3; '
    'cat > "$stage" || exit 3; '
    'mv -nT -- "$stage" "$target" || exit 3; '
    'test ! -e "$stage" || exit 4; '
    'printf PUBLISHED'
)
REMOTE_STATUS = 'file="files/delegation/results/$1.json"; test -f "$file" || exit 5; head -c 16385 "$file"'
REMOTE_CHALLENGE = 'file="files/delegation/challenge.json"; test -f "$file" || exit 5; head -c 1025 "$file"'
ALLOWED_REASONS = {"queued", "disabled", "consent_required", "busy", "stale", "invalid", "stopped", "interrupted"}


def fail(msg, code):
    print(f"status: failed\nreason: {msg}", file=sys.stderr)
    sys.exit(code)


def adb(serial, package, script, rid, stdin=None, timeout=8):
    remote = shlex.join(["run-as", package, "sh", "-c", script, "sh", rid])
    argv = ["adb", "-s", serial, "shell", "-T", remote]
    return subprocess.run(argv, input=stdin, capture_output=True, timeout=timeout)


def read_receipt(payload, expected_id):
    if len(payload) > MAX_RESULT_BYTES:
        fail("receipt too large", 1)
    try:
        obj = json.loads(payload.decode("utf-8", "strict"))
    except (UnicodeDecodeError, ValueError):
        fail("malformed receipt", 1)
    if not isinstance(obj, dict) or type(obj.get("version")) is not int or obj.get("version") != 1 or obj.get("id") != expected_id:
        fail("receipt id/version mismatch", 1)
    status = obj.get("status")
    if not isinstance(status, str) or len(status) > MAX_STATUS_LEN or status not in ALLOWED_STATUS:
        fail("invalid status value", 1)
    print(f"status: {status}")
    reason = obj.get("reason")
    if isinstance(reason, str) and reason in ALLOWED_REASONS:
        print(f"reason: {reason}")
    return 0


def signed_request(args, prompt_text):
    try:
        response = adb(args.serial, args.package, REMOTE_CHALLENGE, args.id)
        if response.returncode or len(response.stdout) > 1024:
            fail("handset has no current signing challenge", 1)
        state = json.loads(response.stdout.decode("utf-8", "strict"))
        if not isinstance(state, dict) or set(state) != {"enrollmentId", "challenge", "expiryMs"}:
            fail("invalid handset challenge", 1)
        challenge = base64.b64decode(state["challenge"], validate=True)
        proof = sign_prompt(Path(args.host_key), state["enrollmentId"], challenge,
                            prompt_text, args.full_phone_control, state["expiryMs"])
    except (ValueError, TypeError, OSError, RuntimeError, subprocess.SubprocessError):
        fail("unable to prepare signed request", 1)
    return {"version": 2, "id": args.id, "prompt": prompt_text,
            "fullPhoneControl": args.full_phone_control,
            "proof": base64.b64encode(proof).decode("ascii")}


def main():
    ap = argparse.ArgumentParser(description="Android task mailbox submitter")
    ap.add_argument("--serial", required=True)
    ap.add_argument("--package", required=True)
    ap.add_argument("--id", required=True, help="32 lowercase hex chars")
    ap.add_argument("--prompt-file")
    ap.add_argument("--host-key", help="path to the local key enrolled on the handset")
    ap.add_argument("--full-phone-control", action=argparse.BooleanOptionalAction,
                    default=None, help="explicit phone-control mode for a signed request")
    ap.add_argument("--status", action="store_true", help="read-only status check, no submit")
    args = ap.parse_args()

    if not SERIAL_RE.fullmatch(args.serial):
        fail("invalid serial", 2)
    if not PKG_RE.fullmatch(args.package):
        fail("invalid package", 2)
    if not HEX32.fullmatch(args.id):
        fail("invalid request id", 2)

    if bool(args.host_key) != (args.full_phone_control is not None):
        fail("--host-key requires an explicit phone-control choice and vice versa", 2)
    if args.status and (args.prompt_file or args.host_key):
        fail("--status and --prompt-file are mutually exclusive", 2)
    if args.status:
        try:
            proc = adb(args.serial, args.package, REMOTE_STATUS, args.id)
        except (subprocess.SubprocessError, OSError):
            fail("transport error", 1)
        if proc.returncode != 0:
            fail("status read failed", 1)
        return read_receipt(proc.stdout, args.id)

    if not args.prompt_file:
        fail("--prompt-file required", 2)
    try:
        with open(args.prompt_file, "rb") as fh:
            prompt = fh.read(MAX_PROMPT_BYTES + 1)
    except OSError:
        fail("cannot read prompt file", 2)
    if len(prompt) > MAX_PROMPT_BYTES:
        fail("prompt too large", 2)
    try:
        prompt_text = prompt.decode("utf-8", "strict")
    except UnicodeDecodeError:
        fail("prompt not valid UTF-8", 2)
    if not prompt_text.strip():
        fail("empty prompt", 2)

    request = signed_request(args, prompt_text) if args.host_key else {
        "version": 1, "id": args.id, "createdAtMs": int(time.time() * 1000), "prompt": prompt_text,
    }
    payload = json.dumps(request, ensure_ascii=False, separators=(",", ":")).encode("utf-8")

    if len(payload) > MAX_REQUEST_BYTES:
        fail("encoded request too large", 2)

    try:
        proc = adb(args.serial, args.package, REMOTE_SUBMIT, args.id, stdin=payload)
    except (subprocess.SubprocessError, OSError):
        fail("uncertain: transport error; no retry", 1)
    # Never auto-retry publication on uncertain transport.
    if proc.returncode != 0 or proc.stdout.strip() != b"PUBLISHED":
        code = {3: "remote write failed", 4: "already published"}.get(proc.returncode,
                                                                      "uncertain submit; no retry")
        fail(code, 1)
    print("status: submitted")
    print(f"id: {args.id}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
