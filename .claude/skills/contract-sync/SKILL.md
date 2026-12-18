---
name: contract-sync
description: Check what the other Momentum maintainers changed that this platform must follow — pending sync/ entries, API contract changes since last acknowledged, contract commits on origin/master — and work through them. Use at session start when the sync report lists anything, after every git pull/merge/rebase, and when the user says "sync", "what's new", "any API updates", or /contract-sync.
---

# Contract sync

1. Run `python3 tools/sync-check.py` (role from `MOMENTUM_ROLE`; pass `--role backend|apple|android`
   if unset — ask the user which they are only if neither the env nor `git config user.name` says).
2. Tell the user, in a short list, what is pending and who it came from, before doing anything else.
   Lead with breaking contract changes (`-` removed endpoints/schemas) and items blocking a teammate's PR.
3. If the report says commits are on `origin/master` but not on this branch, suggest merging or
   rebasing first; do not do it without the user's say-so.
4. For each item the user wants handled now:
   - Read the `sync/` entry and the commit that introduced it (`git log -p -- api/openapi.yaml` for
     contract items).
   - **backend**: implement every new or changed operation (the build fails until you do), add or
     update the integration test, keep the response inside the schema.
   - **apple**: `ios/Tools/generate-api-client.sh`, adapt the `Data/` adapter, keep view models free
     of generated types, build the affected scheme.
   - **android**: regenerate the Kotlin client, adapt `data/`, build `app`/`wear`.
   - Feature or design items: follow `.claude/skills/design-parity/SKILL.md`.
   - If the item is user-visible, update its line and your platform's column in `feature_list.md`.
   - Flip only your own platform's status (`in-progress` while working, `done` in the PR that
     finishes it) and add a dated **Log** line. Never change another platform's status.
5. A contract change with no `sync/` entry is still yours to check: diff it, and if it needs work on
   another platform, add the missing entry (author = the commit's author).
6. When the user has seen the report, run `python3 tools/sync-check.py --ack` so the next session
   starts from here. Pending `sync/` entries keep showing until their status changes; ack does not
   hide them.
