# Debug Android task intake

Use this host helper to submit a task to the Mobile Codex development app already running on an authorized ADB device. The app uses its existing Engine and app-server and opens a dedicated chat. The app-private mailbox requires an unlocked handset, a visible Mobile Codex activity at admission, Phone control consent, and a separate session-only opt-in under **Settings → Tool → ADB task intake**. Select the default Codex model before enabling intake. The release build has no intake.

Prepare the bundled runtime using the [development build instructions](../../docs/linux-voice-testing.md). Build the development APK with `./gradlew -PlinuxVoice=true assembleDebug testDebugUnitTest`. Use the existing signing identity and `adb install -r` to update the development package in place. Keep the previous signed APK for rollback.

Generate a fresh 32-character lowercase hexadecimal request ID and retain it. Keep the task prompt in a private local file.

```sh
python3 tools/task-delegation/bridge_host.py --serial DEVICE --package dev.mobilecodex.app.linuxvoice --id REQUEST_ID --prompt-file task.txt
python3 tools/task-delegation/bridge_host.py --serial DEVICE --package dev.mobilecodex.app.linuxvoice --id REQUEST_ID --status
```

Submitted means the request file reached the mailbox. Running means the Engine bound an app-server turn. Completed means that exact turn reached terminal completion. Verify real side effects independently. An uncertain submission or result is a reason to query the same ID. A repeated ID does not run another turn. Do not use a new ID to replay uncertain work.

Use the visible Stop Phone Control overlay or turn off task intake after work. The development APK was smoke-tested on S20 FE and S25 Ultra with GPT‑6.2 Sol. A submitted task opened the assigned dialer on each phone and returned a matching completed receipt. Both retained the original receipt on a duplicate request and stopped accepting new requests after Stop. Active-turn interruption and locked-device operation still require handset checks.
