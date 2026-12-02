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
| CLI name / alias / pet profiles (1b34c6d, ed389bf) | Per-provider identity and aliases with legacy defaults; don't reinterpret old messages; duplicate aliases rejected. |
| Default model/effort/Fast (bb37355, 64d351c, 17d8682) | Save per-provider defaults, keep existing thread overrides, retain native thread/session when a provider model is temporarily unavailable. Confirm actual CLI capability for Claude Fast. |
| Global CLI instructions (b23acd2) | Extend settings to real Claude/AGY instruction files under provider-specific homes; atomic edits and safe path validation. |
| Safe local links (d38dd4a, fcfd763) | Resolve via SAF/current workspace; no executable launches, no arbitrary path grants. |
| Group steering and queue (6ca3610, b5e220e, 979e6e9) | Engine-owned persistent message queue with target identity, clear turn-bound steering, no duplicate replay, cancel/retry and app restart tests. Preserve lease and approval boundaries. |
| Quota fallback (c7e97c7, 2aef0ee, c47e6e8) | Cross-provider handoff only, opt-in, eligible participants and known quota, explicit attribution, bounded retries, same permission policy, no rerun of side effects. Never delegate from Codex to another Codex identity/account or automatically switch Codex accounts because of quota. |
| Work timers and per-account invocation history (0c4353e, 67321ff) | Extend completed metadata to running/paused timer, account-level counts, Codex timing and per-account diagnostics. |
| Thread forks (00312dc), worktrees (3c0a28e) | Use supported app-server/CLI fork/session APIs; isolate worktree writes; test SAF and native Git environments. |
| Git hunk stage/revert (dd2eb44) | Native patch application with revision/diff validation, read-only guard and confirmation; reject stale hunks. |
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
