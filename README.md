# Mobile Codex

**English** · [한국어](README.ko.md)

Run Codex on Android, invite Claude or Gemini to the conversation, and review changes in the same project. The APK bundles the Codex app-server, Git, Python and Node.js. You can work directly on your device without a separate PC server or a Termux installation.

**0.6.9** · ARM64 · Android 10+ · [nokryong](https://github.com/nokryong)

[Download the APK](https://github.com/nokryong/mobile-codex/releases/latest) · [0.6.9 release notes](docs/releases/0.6.9.md#english) · [Builds](https://github.com/nokryong/mobile-codex/actions/workflows/android.yml) · [Report an issue](https://github.com/nokryong/mobile-codex/issues)

> Mobile Codex is an independent client. OpenAI does not publish this app. Codex requests require internet access and a compatible account. File and command tools run on your device.

## What’s new in 0.6.9

Expected queue, steer and empty chat title refusals no longer replace actionable I/O diagnostics. Reports distinguish startup stages and coarse action families, while retaining login RPC classification, explicit consent, privacy and compatibility with earlier reports. The original device-specific causes remain unconfirmed.

## What’s new in 0.6.8

When Codex acknowledges a sign-in cancellation, the matching expected cancellation result no longer overwrites an actionable diagnostic with a false sign-in failure. Other sign-in failures remain reportable.

## What’s new in 0.6.7

Stale chat requests and invalid attachment IDs are distinguished from real I/O failures; missing stored attachment originals are classified as storage failures. Missing Codex threads are recovered only under safe conditions, preserving existing local chat history.

## What’s new in 0.6.6

Sign-in diagnostics now distinguish cancellation, code expiry, HTTP polling failures, rate limits, server errors and token exchange failures without including raw error messages or account information. Unknown causes remain unknown.

## What’s new in 0.6.5

Retrying Codex sign-in clears the previous attempt’s message. When the app can identify an older login result, it won’t let that result interrupt the current attempt. Codex requests now time out even if the connection stalls while sending them.

## What’s new in 0.6.4

Short Codex requests are removed from the pending queue at their deadline, and timeout diagnostics keep the measured wait. Empty messages, overlong text, and missing mention files still show the same prompts without overwriting genuine I/O diagnostics.

## What’s new in 0.6.3

File and size limits and requests from a previous screen still show their usual messages without overwriting an earlier diagnostic. A closed Codex connection is recorded separately from a general I/O error.

## What’s new in 0.6.2

Chat, the sidebar, files and tools now share CodePet desktop’s visual style. Open **Settings → General** to preview and select System, Light or Dark. [Preview the interface](docs/ui-design-system.md)

## What’s new in 0.6.1

Choose **Add project → Connect internal storage root** to work across folders in one project. When you delete an empty folder, the file tool checks that it is still empty at deletion time.

## What’s new in 0.6.0

<p>
  <img width="32%" alt="Saved replies with notes and highlighted search matches" src="docs/images/0.6.0/en-saved.png" />
  <img width="32%" alt="Side-by-side Git comparison with changed text highlighted" src="docs/images/0.6.0/en-review.png" />
  <img width="32%" alt="Monthly call counts by agent on this device" src="docs/images/0.6.0/en-summary.png" />
</p>

*Packaged interface shown with an example project and simulated activity.*

- **Pick up a discussion.** Find a decision across saved chats, jump to the original message, or quote a bookmark note into your draft. Pin active chats and archive the rest.
- **Control the next turn.** Pause a group queue, edit or reorder messages, then resume. Tap a participant’s name above a reply to mention them without replacing your draft.
- **Follow a change.** Find a line by file content, inspect it in the editor, and compare the changes side by side. Use Find in the terminal to revisit test output.
- **Check activity.** Filter a chat’s calls and tool steps, or compare recorded calls across the device by week or month.

This release also fixes an issue that could lose the end of a streaming reply when renaming a chat. The [design review](docs/codepet-review-0.6.0.md) explains how features from [CodePet](https://github.com/nokryong/CodePet) fit the Android app.

## Install and update

1. Use an **ARM64 device running Android 10 or later** with an up-to-date Android System WebView. Open the [official release](https://github.com/nokryong/mobile-codex/releases/latest) and download the file ending in `-arm64.apk`.
2. For a manual integrity check, download the matching `.apk.sha256` file. In the same folder, run `sha256sum -c mobile-codex-0.6.9-arm64.apk.sha256` or compare the output of `Get-FileHash .\mobile-codex-0.6.9-arm64.apk -Algorithm SHA256` with the published digest.
3. Open the APK and follow Android’s prompt. Android may ask you to allow installs from the app opening the APK. Keep device protections enabled. If Android blocks the file or reports a signature mismatch, verify the source and the installed build before proceeding.

**Already installed?** Update over the existing app. Uninstalling removes internal chats, sign-in data and recovery copies. Starting with 0.5.2, the official source is checked on app open or resume at most once every six hours. Automatic downloads use unmetered Wi-Fi. Custom sources require a manual check. Open **Settings → Updates** to check, download, cancel, view release notes or begin installation. Android asks you to confirm installation.

The updater checks the package, version, SHA-256 and signing certificate. Old test builds may use incompatible keys. The application ID has been `dev.mobilecodex.app` since 0.1.7. See [update and signing details](docs/app-updates.md).

## Start a project

1. Choose **Connect your ChatGPT account** and finish device sign-in in the browser. You can reopen saved chats offline.
2. Start a **general chat** in the app-private Codex folder, or choose **Add project** and select a folder. Expand the project to see its chats. If access expires, reconnect the folder. Unlinking a project moves its chats to general history and leaves the folder intact.
   - To organize folders across the phone, choose **Add project → Connect internal storage root**. If prompted, allow device file access, then select the option again and confirm. Agents may read or change personal files in shared storage. Android still protects private folders belonging to other apps.
3. Choose a model, reasoning effort, file access and an approval mode. For shell access to shared device files, review **Settings → Tools → Allow device file access**. Grant only the access your task needs.
4. Use **+** for attachments and agents, `@` for participants, files and apps, and `$` for skills. **Settings → General → Language** changes interface labels without translating your files or chat history.

The quota ring opens **Settings → Account**. ChatGPT credentials are stored separately in app-private storage. **Saved conversations are shared across accounts on this installation** and remain visible when signed out. Switching accounts does not isolate the local chat history. For sign-in errors, review any optional diagnostic report before posting it to a public GitHub issue.

## Work with conversations

| Goal | How to do it |
| --- | --- |
| Find a decision | Open **Search chats** or use `Ctrl/Cmd+K`. Search titles, messages and notes. Choose a project or chat scope. Open a result to read nearby messages, return to the results or jump to the latest reply. |
| Keep a note | Bookmark a message, then choose **Search chats → Saved → Add note**. Notes stay local unless you explicitly quote them into a message and send it. Quotes are capped at 2,000 characters. |
| Follow up later | Choose **Add to list** on a saved message. Open **To do** in the sidebar to see what remains. **Mark done** keeps the bookmark and note. Archiving a chat hides its to-do items until you restore it. |
| Organize chats | Use a chat’s **⋯** menu to rename, fork, pin, archive or export. **Archive** is reversible. Deletion can also remove the original Codex thread when connected. Restore an archived chat from **Search chats → Archive**. |
| Export a transcript | Choose **Export as Markdown** and a destination in Android. The export contains the full local text, speakers, available timestamps and attachment names. Notes, file contents and credentials stored separately by the app are excluded. Check the conversation itself for secrets before sharing. |
| Manage queued work | During a group turn, send text to the queue. Pause automatic delivery, tap the count above the composer and edit or move a queued message. Resume explicitly. After an interruption, check uncertain deliveries before sending again. |
| Inspect activity | **Tools → Activity** shows recorded calls and recent tool steps for this open chat. New calls link back to their replies. **Device stats** compares seven-day windows or this month with the same period last month. |

Activity totals use up to 200 recent calls per conversation, including archived chats across accounts. Concurrent durations overlap. For remaining quota, open **Settings → Account**. Token billing depends on the provider.

### Invite agents

Add Claude or Gemini (Antigravity) from **+ → Invite agents**. They read the conversation so far. Without a participant mention, everyone can respond concurrently. Use `@codex`, `@claude`, `@gemini` or `@all` to address participants. A mention inside quoted text or a code block does not select a recipient.

Use **Participants** to set models, reasoning and permissions. Project mutations run one participant at a time. **Stop** cancels active group replies and pending calls. Claude and Antigravity require the optional Linux environment and provider sign-in under **Settings → Account**. Available options depend on each provider. See [invited agents](docs/invited-agents.md) for setup, permissions and device checks.

### Shortcuts and preferences

Swipe from the left edge on a phone or use `Ctrl/Cmd+B` to toggle the sidebar. `Ctrl/Cmd+Shift+O` starts a chat and `/` focuses the composer when you are outside a text field. Choose Fast only on supported models. You can configure provider defaults, aliases and a compatible local model profile, or add a [usage widget](docs/usage-widgets.md) to your home screen.

## Files, code and tools

- **Search and edit.** In **Files**, type a name or a relative path such as `src/sync.js`. In **File content**, press Search to scan supported UTF-8 files up to 256 KiB in the selected workspace. Select a hit to open its line. An unsaved draft or a changed file prevents jumping to an outdated match.
- **Search limits.** Content search skips common dependency, build and metadata directories and some configuration files. A scan is limited to 3,000 entries, a 12 MiB read budget, 100 matching lines and a 45-second time budget checked between reads. A document provider can take longer to return a file. The editor supports UTF-8 files up to 1 MiB.
- **Review changes.** Under **Tools → Changes**, compare Git files against HEAD in unified or side-by-side view. Tap a changed line number to draft a comment. Review individual hunks before staging, unstaging or reverting them. The project menu can create a Git worktree in a registered empty folder.
- **Compare worktrees.** Register two linked local checkouts from the same repository. In the source project, open **Changes → Compare with**. Compare the source HEAD with the other working folder. The list flags paths that also have local edits in the source, so you can review potential overlap. This view leaves files and staging untouched.
- **Read code and output.** Toggle wrapping on a code block and copy its original text. Use `Ctrl/Cmd+F` in the editor or terminal, then the arrows or `F3` and `Shift+F3` to navigate. Find searches only terminal output. Running commands can accept interactive input.
- **Recover files.** Document tools make recovery copies before supported edits and for deleted files up to 32 MiB. Whole folders and arbitrary shell changes may be unrecoverable.
- **Transfer project information.** Export and import project IDs, names and merge history as JSON, then bind each project to a local folder. The transfer excludes source files, chats, credentials and running tasks.
- **Extend the workspace.** Open **Tools → Plugins · Skills · MCP** to browse plugins, connect servers or import a folder containing `SKILL.md`. Review included scripts before using them. Android must be able to run any stdio command in `config.toml`.

## Voice, Linux and device features

### Codex Live

Tap the Live waveform to speak with Codex, give project instructions and hear results. You can mute the microphone, choose a voice and language, or end the call from the notification. Ending voice leaves an active task running. Use speech or the normal composer to start a task. Text entered inside Live can receive a spoken acknowledgement without starting work.

Live uses the bundled engine by default. After installing Linux, you can select **Use Linux Codex for Live**. The setting is preserved if startup fails. Optional Android speech recognition may use the network. Offline playback is available for Linux Live. See [voice and device checks](docs/voice-input.md).

### Optional Linux development environment

Open **Settings → Tools → Linux environment** to download and install Arch Linux ARM on demand, then turn on **Use Linux environment**. The root filesystem is a separate download of about 152 MB. The installer checks free space and download integrity, and offers cancellation and retry.

When enabled, text chat can use the official OpenAI Linux ARM64 Codex CLI with your existing ChatGPT account. The app checks CLI downloads against their SHA-512 integrity metadata, verifies that the app-server initializes, and switches runtimes when idle. Refreshing the model list queries the selected runtime. Live voice uses the bundled Android engine by default. To use the official Linux model catalogue in Live, turn on **Use Linux Codex for Live** after enabling the Linux environment. If the selected Linux engine cannot start, the voice session shows the error. The bundled engine can still handle text chat when Linux is unavailable.

The app terminal runs Linux commands. Codex can use `mc-linux -- /bin/bash -lc 'command'` through its normal shell tool and approval flow. The current project is mounted at `/workspace`. Linux packages and the guest home remain in app-private storage. Removing Linux deletes that environment while preserving connected project folders. See [Linux setup](docs/linux-runtime.md#설치와-사용).

### Phone controls and floating chat

In **Settings → Tools → Phone controls**, connect the accessibility service, explicitly enable controls, and start a **new chat**. Use the on-screen stop button to disable controls. They are disabled after the app process restarts.

Android 10 supports reading screen elements; Android 11+ also supports screenshots. **Screen content and images used for a task are sent to the AI service and may remain in chat history.** Accessibility permission alone does not start automation.

With the service connected, **Open floating chat** lets you chat over other apps. Floating dictation still uses the device’s separate recognition screen. Main-chat dictation stays inside the composer: tap the microphone, speak, choose **Done** or **Cancel**, review the resulting draft, then send it yourself. It never sends automatically.

Recognition uses the device’s configured speech service, which may use external servers. It is not the ChatGPT app’s speech backend; accuracy, supported languages, silence detection, and offline availability depend on that service. The app does not retain audio files. See [dictation](docs/voice-input.md), [phone controls](docs/phone-use.md), and [floating chat](docs/floating-and-changes.md).

### Images, instructions, and tools

- Generated images appear in a gallery with individual original-file downloads. Generation availability depends on the runtime and account.
- Custom instructions are saved to Codex’s global instruction file and read from the next request.
- Chat character icons can be disabled in General settings without affecting attached/generated images.
- **Local character packs:** In **Settings → General**, choose one `character-packs` root folder in the app. `Documents/MobileCodex/character-packs` is only an example; create a pack beneath the selected root, refresh the list, then select the pack. Refresh after file changes, and reselect the root if permission is lost. Each pack maps the 32 built-in state keys through `mapping.json`; PNG and WebP files must be at most 4 MiB and 2048 px on each side. See the [complete 32-state example](docs/examples/character-pack-default/README.md).
- **Settings → Tools → Check tools** verifies bundled tool execution without requiring sign-in.

## Android limitations

Device-specific behavior depends on Android, WebView, and permissions. See [verification](docs/verification.md) and the [device checklist](docs/device-validation.md) for automated checks and physical-device coverage.

- **File access:** Android permissions apply. Full file access is not root and cannot access other apps’ private data or protected system areas. Cloud document providers use document tools rather than ordinary shell paths.
- **Approvals:** Choose **Ask**, **Auto review**, or **Allow all** beside the model in the chat composer. Auto review routes approval requests to Codex's risk reviewer; task file access remains a separate setting.
- **Task permissions:** The Android port does not provide the desktop command sandbox; the OS boundary for shell commands is the Android app’s permissions.
- **Command compatibility:** Python, JavaScript, and Android-compatible packages are supported. A compiler, JDK, Perl, and SSH client are not bundled. The optional Linux environment supports additional ARM64 Linux tools installed inside it; Windows/x86 executables, kernel services, and all desktop software are not supported.
- **Storage:** Shared storage can restrict execution and symbolic links. App-internal paths work better for npm installations and Git operations. General chats use an internal working folder.
- **Editing and recovery:** The built-in editor supports UTF-8 text up to 1 MiB. Document tools copy files before modification and deleted files up to 32 MiB, but cannot recover every shell change or entire deleted directory. These editor limits do not restrict ordinary Codex tools or shell commands.
- **Terminal:** Supports interactive process input and streaming text output. It is not a full-screen terminal emulator. Git commits and scheduled automation do not have dedicated screens.
- **Background work:** A foreground service helps keep tasks running, but device battery management can still interrupt them.

## Releases and checks

The [Android workflow](https://github.com/nokryong/mobile-codex/actions/workflows/android.yml) publishes a new version from `main` after the checks, build and original signing certificate verification succeed. Alpha builds are prereleases. Published assets are immutable. For the next release, increment `versionName` and `versionCode` and add the bilingual notes under [docs/releases](docs/releases/). Those notes ship inside the APK and appear on GitHub.

Use the public [Releases page](https://github.com/nokryong/mobile-codex/releases) for installation. The `ui-check-reports` and `android-check-reports` Actions artifacts hold diagnostics for seven days. Only a manual `apk_only` run produces a `mobile-codex-test-apk` artifact. These artifacts require GitHub sign-in.

Recent releases introduced [verified update prefetching](docs/releases/0.5.2.md), [Linux Live audio and recovery](docs/releases/0.5.1.md), the [Live character fix](docs/releases/0.4.9.md), [Linux Live and translation fixes](docs/releases/0.4.8.md) and [Python and Linux setup fixes](docs/releases/0.4.7.md). Thanks to [WikiSteve](https://github.com/WikiSteve) and [nightshadecf](https://github.com/nightshadecf) for their contributions.

<details>
<summary>Earlier chat, Git, skills and image screens</summary>

<p>
  <img width="24%" alt="General chat" src="https://github.com/user-attachments/assets/14dd8782-58eb-4784-96bc-aaa190adfa87" />
  <img width="24%" alt="Git clone" src="https://github.com/user-attachments/assets/84b311d7-c584-4107-a09e-07862b11797d" />
  <img width="24%" alt="Skill selection" src="https://github.com/user-attachments/assets/e2ca66de-9ac6-4044-89c5-4daf41c8e308" />
  <img width="24%" alt="Image generation" src="https://github.com/user-attachments/assets/7beb3213-9051-4fc8-9051-40ff5fc45a5a" />
</p>

</details>

## Build from source

Build on Linux or a WSL Linux filesystem to exercise the POSIX path and symbolic link tests. Install JDK 17, Android SDK Platform 35, Build Tools 35.0.0, NDK 28.2.13676358, Python 3, and Node.js 22.23.4 (see .nvmrc). Set `ANDROID_HOME` to your SDK directory.

```sh
python3 tools/prepare_runtime.py
python3 -m pip install -r tools/requirements-devtools.txt
python3 tools/build_native.py --ndk "$ANDROID_HOME/ndk/28.2.13676358"
python3 tools/prepare_devtools.py
npm ci --ignore-scripts
npm test
npm run test:project-transfer
npx playwright install --with-deps chromium
npm run test:layout
python3 -m unittest discover -s tests -p 'test_*.py'
./gradlew assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

<details>
<summary>Signing and physical-device tests</summary>

For a local build, provide `MOBILE_CODEX_KEYSTORE` (absolute path), `MOBILE_CODEX_KEY_ALIAS`, `MOBILE_CODEX_STORE_PASSWORD`, and `MOBILE_CODEX_KEY_PASSWORD` to use your own signing key. Otherwise, Gradle uses its local debug key. Keep keys and passwords outside the repository and use the same key for future updates.

CI uses the `MOBILE_CODEX_SIGNING_JSON` repository secret and a pinned expected certificate. Forks must configure their own key/certificate; repository copies do not inherit secrets. Never commit a signing key. See [release setup](docs/app-updates.md).

With an ARM64 device attached:

```sh
./gradlew connectedDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Runtime tests use an isolated test home rather than your sign-in files. An x86 Linux CI build does not prove that Android ARM64 processes work on a physical device.

</details>

## Documentation and provenance

Additional technical documents are currently mostly in Korean.

| Document | Topic |
| --- | --- |
| [Input and attachments](docs/input-protocol.md) | File/app mentions, skills, and attachment storage |
| [Android developer tools](docs/android-devtools.md) | Python, Node.js, Git, packaging, and limitations |
| [Optional Linux environment](docs/linux-runtime.md) | On-demand installation, shell usage, and compatibility |
| [Git runtime fix](docs/git-runtime-fix.md) | Shared-library loading and verification |
| [Updates and releases](docs/app-updates.md) | APK checks, signing compatibility, and publication |
| [Localization](docs/localization.md) | UI translations and adding languages |
| [Third-party notices](THIRD_PARTY_NOTICES.md) | Component sources and licenses |

The runtime uses [`@mmmbuto/codex-cli-termux@0.162.1-termux.1`](https://github.com/DioNanos/codex-termux/tree/v0.162.1-termux.1) with the [Live voice patch](tools/runtime-patches/README.md). The UI connects through the [Codex app-server JSON-RPC protocol](https://github.com/openai/codex/tree/main/codex-rs/app-server). Android native executables are bundled directly in the APK; the Termux app is not installed.

With the optional Linux environment enabled, text chat checks for the official OpenAI Linux ARM64 CLI. The app verifies the package and tests the app-server before switching at an idle boundary. Both runtimes use the existing GPT account. Live voice uses the bundled runtime by default and can opt in to the official Linux runtime. Text chat uses the bundled runtime when Linux is disabled.

Versions and checksums are pinned in [`runtime-lock.json`](tools/runtime-lock.json) and [`devtools-lock.json`](tools/devtools-lock.json). Preparation scripts include Android packaging changes to executable names and library references. Original LICENSE/NOTICE files are retained in the APK; corresponding developer-tool sources accompany releases. Preserve these notices and sources when redistributing.

Authentication data stays in app-private storage and is excluded from Android backup/device transfer. Personal settings, logs, signing keys, credentials, and build outputs are not committed.

## License and contributions

Original Mobile Codex code and original artwork are licensed under **[GPL-3.0-only](LICENSE)**. Copyright © 2026 nokryong and contributors. Third-party components retain their own licenses; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). This license does not grant rights to third-party trademarks.

Bug reports, patches, and translation improvements are welcome. Contributions to the original project code are provided under GPL-3.0-only. Please report your device model, Android version, app version, reproduction steps, and logs with credentials and personal content removed.
