"""Encode and sign a Mobile Codex host task proof without contacting a device."""

import base64
import hashlib
import os
from pathlib import Path
import re
import struct
import subprocess

VERSION = 1
ACTION = b"SUBMIT_TASK"


def sign_prompt(
    private_key: Path,
    enrollment_id: str,
    challenge: bytes,
    prompt: str,
    full_phone_control: bool,
    expiry_ms: int,
) -> bytes:
    if not re.fullmatch(r"[A-Za-z0-9._-]{1,128}", enrollment_id):
        raise ValueError("Invalid enrollment ID")
    if not isinstance(challenge, bytes) or len(challenge) != 32:
        raise ValueError("Challenge must contain 32 bytes")
    if type(full_phone_control) is not bool:
        raise TypeError("fullPhoneControl must be a Boolean")
    if type(expiry_ms) is not int or not 0 < expiry_ms < 1 << 63:
        raise ValueError("Invalid expiry")
    prompt_bytes = prompt.encode("utf-8")
    if not prompt.strip() or len(prompt_bytes) > 4096:
        raise ValueError("Invalid prompt size")
    digest = hashlib.sha256(prompt_bytes).digest()
    nonce = os.urandom(32)
    enrollment = enrollment_id.encode("ascii")
    flag = int(full_phone_control)
    canonical = b"\n".join((
        str(VERSION).encode(), ACTION, enrollment, base64.b64encode(challenge),
        base64.b64encode(nonce), str(flag).encode(), base64.b64encode(digest),
        str(expiry_ms).encode(), b"",
    ))
    result = subprocess.run(
        ["openssl", "dgst", "-sha256", "-sign", str(private_key)],
        input=canonical, capture_output=True, timeout=10, check=False,
    )
    if result.returncode or not 0 < len(result.stdout) <= 256:
        raise RuntimeError("Unable to sign with the host key")
    proof = bytearray([VERSION])
    for field in (ACTION, enrollment, challenge, nonce):
        proof.extend(bytes([len(field)]) + field)
    proof.extend(bytes([flag, len(digest)]) + digest)
    proof.extend(struct.pack(">qH", expiry_ms, len(result.stdout)) + result.stdout)
    return bytes(proof)
