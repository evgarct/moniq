# Spec-driven development (Spec Kit)

Moniq uses [GitHub Spec Kit](https://github.com/github/spec-kit) (`specify-cli` v1.4.5) for larger features. These are features where the owner wants a written spec, plan and task list before code. Small fixes and UI polish keep the normal workflow from `AGENTS.md`.

## What is installed

| Path | What it holds |
| --- | --- |
| `.claude/skills/speckit-*/SKILL.md` | The nine Spec Kit skills for Claude Code. They are installed with `disable-model-invocation: true`, so they run only when someone types the command. They never trigger on their own during ordinary work |
| `.specify/memory/constitution.md` | The project constitution, which every spec and plan is checked against. It must mirror the existing rules (`AGENTS.md`, `docs/design.md`, `.claude/skills/fintech-handbook`), not invent new ones |
| `.specify/templates/` | Spec, plan, tasks, checklist and constitution templates |
| `.specify/scripts/powershell/` | Helper scripts the skills call (PowerShell, since the repo is developed on Windows) |
| `specs/<NNN-feature>/` | One folder per feature: `spec.md`, `plan.md`, `tasks.md`, `checklists/`, created by the skills |

`.specify/feature.json` (the active feature pointer) is machine-local and gitignored by `.specify/.gitignore`.

## Workflow

1. `/speckit-constitution`: once, and again whenever `AGENTS.md` or `docs/design.md` changes meaningfully.
2. `/speckit-specify <what and why>`: user-facing behaviour only, no tech choices.
3. `/speckit-clarify`: resolve open questions with the owner before planning.
4. `/speckit-plan`: technical design. It must name the Storybook stories, the `next-intl` keys, the Supabase migrations (isolated-test-first) and the fintech-handbook rules that apply.
5. `/speckit-checklist`: requirements quality.
6. `/speckit-tasks`: ordered tasks. Storybook-first for UI, migrations before code that needs them.
7. `/speckit-analyze`: read-only consistency check across spec, plan and tasks. Fix everything it reports.
8. **Owner review.** Show the spec, plan and tasks with the folder path. No code until the owner says go.
9. `/speckit-implement`: executes the tasks on a feature branch from fresh `origin/main`.
10. `/speckit-converge`: repeat with implement until it reports `Converged`.

Each feature still ends the usual way: docs updated, `tsc` + `npm run build` + the relevant tests, a PR with the spec folder included, green CI, and no open review threads before merge.

## Starting a feature

One feature means one branch, one `specs/<NNN-name>/` folder and one PR. The constitution update is always its own PR.

- **Through the Orca bot (default).** The owner writes the idea in the chat of the bot «Спекуля архитектор», or another agent hands it over:
  `orca orchestration send --to "bot:Спекуля архитектор" --type handoff --subject "<feature>" --body-file <brief.md>`
  The bot runs the steps above and stops at clarify and at the owner review. Its rules live in `~/.orca/bots/<bot>/SOUL.md` and point back to this file. If the two disagree, this file wins.
- **Directly in a Claude Code session.** Type the commands above one by one. They are manual-only, so nothing starts on its own.
- **Phone builds** of an Android feature go through the bot «Гравик курьер».

## Upgrading

`uv tool upgrade specify-cli`. Then, on a branch, run `specify init --here --force --non-interactive --integration claude --script ps --integration-options="--no-model-invocation"` and review the diff. The constitution and `specs/` are preserved, but templates and skills are replaced.
