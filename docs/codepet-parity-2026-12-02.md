# CodePet parity review (2026-12-02)

Source: [CodePet main](https://github.com/nokryong/CodePet/tree/dd174c8de850da016f3aa5258608a94c24626536), compared with [Mobile-codex 0.4.5 baseline](https://github.com/nokryong/mobile-codex/tree/ba230ee097420c3e80917259c11f4e25449dfbe7).
Implement equivalent behavior rather than copying Electron code or bypassing Android's workspace grants.

## Implemented on this branch
- Enhanced Markdown table alignment, optional edge pipes, inline code pipes, italic/strike text (CodePet 6f7130d). DOM rendering stays text-only.
- Add/revoke nothing automatically: diff-line comments (c47e6e8) append a draft for the current conversation only, and folder changes (67f25a1) reuse the native SAF chooser and stable project key with confirmation.
- Record group reply caller(s) (fc3a127) and invited-agent completed work time excluding approval/writer waiting (0c4353e). Coalesced follow-ups retain all callers. Existing messages without metadata are not relabeled. Codex elapsed time/live timers and history UI are not implemented here.
- Regression tests for table parsing and invited-agent metadata. Full test suite and APK require CI.

## Already present / verify rather than duplicate
- Markdown tables, attachment rendering, image gallery, local file tools, terminal, project list, Git diff, Codex Fast, existing character packs and usage UI.
- Invited Claude/Gemini image attachments (Mobile 0.4.5); account capabilities and project scopes already exist.
- Codex AGENTS.md instructions are already supported.

## Remaining applicable work
| CodePet change | Mobile approach and acceptance requirement |
| --- | --- |
| CLI name / alias / pet profiles (1b34c6d, ed389bf) | Phase 5: global name and ASCII alias defaults copied into new conversations/participants; stable provider IDs and collision checks. |
| Default model/effort/Fast (bb37355, 64d351c, 17d8682) | Phase 5: per-provider defaults, per-chat overrides, missing model preserved. Codex Fast uses advertised service tiers; Claude Fast not implemented without capability support. |
| Global CLI instructions (b23acd2) | Phase 5: edit actual private Linux CLAUDE.md/GEMINI.md, compare revision, atomic save, refresh idle CLI processes. |
| Safe local links (d38dd4a, fcfd763) | Phase 4: Markdown file links, current workspace/SAF resolution, line selection, and safe text/image/folder previews. |
| Group steering and queue (6ca3610, b5e220e, 979e6e9) | Engine-owned persistent message queue with target identity, clear turn-bound steering, no duplicate replay, cancel/retry and app restart tests. Preserve lease and approval boundaries. |
| Quota fallback (c7e97c7, 2aef0ee, c47e6e8) | Cross-provider handoff only, opt-in, eligible participants and known quota, explicit attribution, bounded retries, same permission policy, no rerun of side effects. Never delegate from Codex to another Codex identity/account or automatically switch Codex accounts because of quota. |
| Work timers and per-account invocation history (0c4353e, 67321ff) | Extend completed metadata to running/paused timer, account-level counts, Codex timing and per-account diagnostics. |
| Thread forks (00312dc), worktrees (3c0a28e) | Phase 4: copy local history to a fresh CLI session; explicit registered-empty-folder Git worktree creation. |
| Git hunk stage/revert (dd2eb44) | Phase 4: native Git hunk preview, stage/unstage, backed-up text revert; revision validation and mutation guards. |
| Local model providers (2924010, 0627147, c7e6855) | Stable provider/profile IDs, explicit endpoints and compatible streaming/tool capability. |
| Interactive widgets (6f7130d, dd174c8) | Separate no-native-bridge renderer, deny network/file access and bound execution/resources; handle deletion and slot reuse. Never run generated HTML/JS in privileged app WebView. |
| Character artwork/profiles (e5b39fc, 2adbdbd, 37b3f28) | Phase 2 implements provider-specific emotes and cropped avatars; legacy keys mapped to new artwork, user custom packs preserved. |
| Add-agent button (19e9f02), settings organization (d57cf72), sidebar and quota UI (d6946bd) | Adapt affordances for compact and foldable screens, reuse current mobile dialogs, avoid redundant desktop chrome. |
| AGY auth monitoring (b24dc112), unavailable agents (b5b372f) | Verify polling stops when authorization required; no automatic browser opening, no silent invocation of unavailable participants. |
| Classic emote size (84f0ecb) | Verify existing Mobile optimizer/output against new pack; reduce size without altering custom user assets. |

Windows-specific app/desktop repair, Electron-only renderer management and macOS-specific setup aren't direct mobile ports. Grok removal doesn't apply (not a Mobile provider).

## Phase 3 — chat and agent execution

- Added a durable, text-only, per-thread FIFO for user messages during a group run (20 pending messages, 100 recent enqueue receipts). Queued messages launch after a successful entire group batch, only with the original account, workspace, permissions and participant configuration. Stop/failure/runtime restart or a changed scope pauses the queue; an ambiguous dispatch is retained as uncertain and is never retried automatically. Explicitly resume or remove/copy records in the composer. Existing attachments, skills and project mentions still use the ordinary send path.
- Added an explicit Codex-only immediate steering control that preserves the other active peers. Existing native `chat.steer` behavior remains compatible unless `keepPeers:true` is requested. Claude/Gemini runtimes do not expose a proven in-flight steering API here; their messages use the queue, not an invented steering capability.
- Added live per-participant timers, Codex turn elapsed time, and up to 200 durable recent invocation records per conversation. Codex is grouped by its saved account profile; Claude/Gemini are grouped by provider because the current CLI bridge exposes one connected profile per provider, not independent stable account identities. Invited agent working duration excludes approval/writer waits; Codex displays elapsed turn duration including waits.
- No automatic account switch or quota-triggered delegation is introduced. Cross-provider automatic handoff remains unimplemented: quota/failure receipt and explicit permission/side-effect validation would be required. Desktop per-recipient queue/steering is approximated by mobile's entire-group FIFO, not claimed as identical.
- Added native regression cases and DOM tests; full Android/Node/Playwright runs are required before final merge.

## Mandatory quota delegation boundary (owner instruction)

- Reject Codex → Codex automatic quota handoffs by canonical provider identity, regardless of account key, profile, model, alias or display name. This applies before launch, at a low-quota threshold during execution and after a quota-exhaustion error.
- Never call account-switching APIs from quota handoff, and never use a chain through another provider to continue on a different Codex account. Existing explicit user-initiated account selection remains separate.
- When cross-provider handoff is implemented, eligible invited Claude/Gemini peers may be considered under opt-in settings and existing permissions, only when continuation will not duplicate an uncertain request or side effect. Otherwise stop/pause and surface the quota condition.
- Acceptance tests must cover two different Codex account keys, differing aliases/models, low-quota and exhausted outcomes, and ensure no automatic account switch occurs. CodePet main's `pickDelegate` already filters the Codex-to-Codex pair by provider ID. Mobile-codex currently has no automatic quota delegation; this is a mandatory implementation constraint, not a claim that a new runtime delegation feature has shipped.

## Phase 4 — projects, Git and working tools

- File links open only in the app's existing file browser/editor/image viewer. Relative SAF paths and local absolute paths under the current grant are supported; Markdown line anchors and line suffixes select the text in the editor. Unknown schemes, outside paths, traversal and symbolic links are rejected. Executables are never launched; PDF/media/external open-with actions are not ported.
- Fork a whole conversation or a particular message. The source remains untouched, the new conversation copies display history and agent configuration but never remote session IDs, approval state, live calls, invocation records or queued messages. The new Codex conversation receives a bounded textual reference to copied history on its first turn; historical attachment references remain visible but their contents are not replayed. This is not a native server-side exact-context fork.
- Create a linked Git worktree on a new generated branch at the source HEAD. Select an already registered, separate empty local destination project. No source uncommitted changes are copied; no force checkout, automatic deletion, or implicit storage grants. SAF-only virtual providers are unsupported for Git worktrees. Removing a project remains non-destructive; worktree cleanup is intentionally manual.
- Git changes now support native staged/unstaged hunk previews and opaque, expiring tokens. Stage/unstage mutate only the index. Revert supports existing UTF-8 LF text hunks with exact matching and creates a recovery copy through the existing restore path. Binary, rename, mode-only, new/deleted files and unsupported newline formats do not get a destructive partial-revert action. Repo-root selection, unchanged HEAD and diff, idle engine/terminal, write permission and confirmation are required.
- Local Git command smoke checks covered partial stage, reverse unstage and separate worktree creation. JS syntax and 11 link mapping cases checked. Added four core native tests, one engine fork test and three UI regression tests; full Android/Node test suites remain unexecuted here.

## Phase 5 — settings, local models and widgets

- Separate AI settings tab with provider display-name and optional ASCII mention-alias defaults, model and reasoning effort defaults, and catalog-driven Codex Fast. The default identity is copied to newly created chats/participants; existing transcript names and canonical provider identities remain unchanged. Claude Fast is not inferred or enabled without a verified runtime capability.
- Claude and Antigravity global instructions edit their actual private Linux home files, with size limits, fixed paths, symlink rejection, revision checking and atomic writes. Linux must be installed; idle CLI processes close after a save so subsequent runs load the files.
- Register multiple stable loopback OpenAI-compatible model profiles with /v1 model discovery, explicit labels and a chat-only Local participant. One local profile can be selected per chat. Local completion sends bounded text history, no tools or attachments, with timeouts and no redirects or retry/account fallback. Deleted profiles are not replaced silently. This is non-streaming and still uses Mobile-codex's existing Codex chat/login foundation, not a standalone local-only app.
- Render completed `mobile-widget` JSON fences with calculator/sliders, checklist, choice, and bar chart controls. Bounded schema and fixed arithmetic interpreter, no HTML/JS execution, network, native bridge actions or auto-submit. Preserve local control values during in-process redraws; invalid/incomplete/disabled widgets stay code blocks. Arbitrary CodePet HTML widgets are intentionally not ported into the privileged Android WebView.
- Fixed a composer update/resize recursion introduced in phase 3. Automatic quota delegation remains unimplemented; the owner-mandated prohibition on Codex-to-Codex automatic handoff remains in force.
- JavaScript syntax and 16 pure widget schema/arithmetic cases checked; added provider, local model, alias and widget regression tests. Full Android build and DOM/Node suites still require final validation.

## Quota delegation — implemented after phase 6 review

- The AI settings screen now enables opt-in quota handoff with a 1–50% remaining threshold (default 10%, off by default). Applies to text-only group turns, with the current Codex account and already invited Claude/Gemini participants. Uses fresh provider quota observations (five-minute maximum; expired reset data is unknown), selects the eligible unused cross-provider peer with most remaining quota, and records a visible handoff and caller.
- Before dispatch, a low-quota participant may be replaced. During a running turn, fresh quota events can request cancellation before observed tool/approval activity; replacement requires matching confirmed termination. Explicit quota failures may hand off once if no side effects are possible and termination is confirmed. No replay on transport uncertainty, prior tool/approval activity, stale quota, missing capability or higher permission/approval level. No auto-switching of accounts, no Codex→Codex or same-provider handoff, no chained handoffs. Existing manual switching is unchanged.
- Claude/Gemini quota observations depend on the CLI status/usage checks; active CLI usage is not independently polled mid-turn. Codex receives live rate-limit events. Attachment/skill/mention-bearing turns are excluded to avoid dropping structured input. Local models are not eligible quota delegates. Full tests and build are required before merge.
