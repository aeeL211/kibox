# AGENTS.md

Kibox (`aeeL.kibox`) is an Android multi-space game container. It runs
supported games in isolated spaces and activates per-game mods and optional
components (such as microG for Play Games) that are downloaded at runtime.
The APK stays small: the container engine ships in the APK; mods and
components are downloadable packages.

## Workspace

| Path | Role |
|---|---|
| `app/` | host app: launcher UI, multi-space container, mod runtime, download manager |
| `mods/` | mod sources, one directory per mod; built into downloadable packages |
| `third_party/` | vendored upstream code (Bcore container engine, kihook/ShadowHook) |
| `docs/` | package formats and how-to notes |
| `PLAN.md` | master plan and progress checklist |

`PLAN.md` is the source of truth for what is done and what is next.

## Required skills

Load `clean-code` and `ponytail` before reading or editing code. Pick by area:
`android-dev`, `kotlin-specialist`, `google-kotlin-style` for Android/Kotlin;
`c-pro`, `google-cpp-style` for native; `java-pro`, `google-java-style` for
`Bcore`. Load `verify-and-stop` or `code-review-and-quality` before calling a
change ready. Vendored `third_party/` code keeps its upstream style.

## Rules

### Absolute rules

- Work efficiently: never scan whole directories or the filesystem; read only known paths, grep targeted files, and reuse existing RE/build artifacts in Termux before regenerating them.
- Use subagents for parallel research when a task has independent parts.
- Start working with `edit` as soon as the information is sufficient; do not read the whole repo or write long analyses unless asked.
- Every mod update must bump the mod's `versionCode` and `versionName` in `tools/package_mods.py` (and its packaging test). Never publish changed mod files under an unchanged version.
- Do not re-verify completed subagent findings; implement from their report unless a required detail is missing.
- Build the smallest targeted solution: no unrequested abstractions, refactors, or extra features.
- When a small detail is unclear, pick the simplest assumption and proceed.
- After editing, run only one relevant verification command and report the result briefly.

### General rules

- **Load the relevant skills before every task.** Always load the skills that
  match the area being worked on (see Required skills above) before reading,
  editing, or verifying code; do not skip this because a skill was loaded in an
  earlier session.
- **Follow the ponytail principle.** Write the smallest complete change: use
  the platform, standard library, or an existing dependency (for example
  `org.json`) before writing a custom replacement, delete code instead of
  adding it, and skip speculative abstractions. New non-trivial logic still
  needs a focused test.
- **Never use `---` or `===` separator lines in code comments.** Use plain
  sentences or KDoc paragraphs instead; decorative divider comments are
  forbidden.
- **Do useful work while waiting for CI.** When a workflow is running, use the
  wait to review code, read handoff notes, prepare docs or tests, or verify
  evidence instead of idling. Do not push to the watched branch, because the
  workflow concurrency group cancels the in-progress run; keep local work
  uncommitted or commit locally and push after the run finishes.
- Docs-only updates (`docs/`, `PLAN.md`, `AGENTS.md`) do not wait for CI;
  commit and push them without watching the workflow.
- **Update `PLAN.md` checklists every session.** Tick boxes only with evidence
  (green CI, test result, device log) and add a Progress Log row. Never mark
  work done without proof.
- Chat replies are Indonesian. Code, comments, docs, commit messages, and CI
  text are English.
- While working, briefly report what is being done in Indonesian; keep the
  updates concise.
- Use 1-2 subagents for parallel independent research to speed up work.
- Builds and releases run in GitHub Actions only: no local Gradle, NDK, or
  compiler. Push to `main`, watch the workflow to completion, and ship only
  from a green run. Never commit secrets; release signing uses repository
  secrets.
- The APK contains no mods and no microG. Everything downloadable is fetched
  from the configured public channel, verified (sha256) before use, and
  cached so a reinstall or update reuses existing packages without
  re-downloading them.
- `arm64-v8a` only everywhere, `minSdk 24`, `targetSdk 28` unless the operator
  decides otherwise.
- A game must keep running vanilla when its mod is absent, disabled, or fails;
  mod errors are logged and never crash or block startup.
- Protect user data and isolation: never delete or rewrite space data, clone
  state, settings, or play stats unexpectedly. Host-owned files live outside
  every space.
- Keep the engine in the APK and mods in separate downloadable packages.
  Updates to a mod must never require reinstalling Kibox.
- No old project or upstream branding in the user-facing app; internal engine
  names stay as they are.
- Claude deliverables stay in `/storage/emulated/0/Download/`. Do not copy
  deliverable zips or files into the workspace (`.kibox/`, repo, or plan
  folder); validate from `Download/` and copy only the needed integrated
  files into the repo.
- Read `PLAN.md`, `README.md`, and the relevant code before changing anything.
  Keep diffs minimal, keep `third_party/` changes small and explained, and ask
  the operator when a decision is ambiguous, risky, or destructive.
- Downloads over 30 MB (tools, APKs, binaries, assets), or downloads whose
  size cannot be determined before starting, need the operator's confirmation
  first. Check the device and workspace for an existing local copy before
  downloading anything; never fetch a duplicate of a file already on the
  device.
