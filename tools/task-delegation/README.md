# Paired Android development tasks

The debug build accepts tasks from an authorized ADB host using the app's
private mailbox and existing Codex app-server. The release build has no task
intake. At admission the app must be visible and the handset unlocked.

Build with the runtime preparation described in the project README, then run
`./gradlew assembleDebug`. Use the same signing identity for in-place debug
updates. The upstream app ID is `dev.mobilecodex.app`. A debug build signed
with a different certificate cannot replace an installed release in place.

1. Generate a dedicated P-256 private key on the host with
   `openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -out paired-host.pem`.
   Keep it protected and export only the public key with
   `openssl pkey -in paired-host.pem -pubout -outform DER | openssl base64 -A`.
2. On the handset, open **Settings → Tool → ADB task intake → Pair development
   host**. Paste the Base64 public key, compare the displayed SHA-256 fingerprint
   against its DER bytes, and confirm on the handset.
3. Select an available default Codex model. To grant the paired request phone
   tools, first connect Mobile Codex's Android Accessibility service and turn on
   **Allow full control for the paired host** under the same settings card.
   This switch starts off and is separate from enrollment. Submit
   the signed request with an explicit control mode.

```sh
python3 tools/task-delegation/bridge_host.py --serial DEVICE --package dev.mobilecodex.app --id REQUEST_ID --prompt-file task.txt --host-key paired-host.pem --full-phone-control
python3 tools/task-delegation/bridge_host.py --serial DEVICE --package dev.mobilecodex.app --id REQUEST_ID --status
```

Use a fresh 32-character lowercase hexadecimal ID for each new task. Use
`--no-full-phone-control` to withhold phone tools. Full-control mode applies
the app-server's Allow All approval policy to the dedicated delegated turn.
Turning the switch off revokes a running full-control task. The handset Stop overlay revokes control and requests interruption of that
turn. The admission challenge is short-lived and consumed on acceptance.

Submitted means the mailbox received the file. Running means the app
correlated a turn. Completed means the correlated turn ended successfully.
Query the same ID after an uncertain result. Verify side effects independently.
Use the native enrollment dialog to revoke a paired host. Active enrollment is
session-scoped, and an app process restart ends its active intake.
