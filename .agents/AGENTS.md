<!-- BEGIN:nextjs-agent-rules -->
# This is NOT the Next.js you know

This version has breaking changes ? APIs, conventions, and file structure may all differ from your training data. Read the relevant guide in `node_modules/next/dist/docs/` before writing any code. Heed deprecation notices.
<!-- END:nextjs-agent-rules -->

# UI Design System

The canonical UI reference is `stories/foundations/ui-playbook.stories.tsx`. Read it before building any new screen. The Balance page (`Pages/Balance` in Storybook) is the gold standard of the full system in action.

## No cards. No chips. Ever.

This is the single most important visual rule in Moniq. It applies to every new page without exception — including settings screens, inbox views, and admin-style pages. There is no "this is a settings page so cards are fine" exemption.

**No card-per-item layout.** Do not wrap individual list items, transactions, accounts, or categories in their own bordered/shadowed card. Items live as rows inside a shared Surface. A card is for a major content region — not for a repeating data unit.

**No chips or pills for metadata.** Do not render category names, account types, statuses, or tags as `<Badge>`, pill, or rounded chip elements. Show this information as plain `type-body-12` text (muted) next to or below the primary label. If a status must be visually distinct, use color on the text only — not a filled or bordered container.

**No icon badges.** All icons in this app — account type icons, category icons, status icons — must be raw inline outline marks rendered directly via `CategoryIcon` or a Lucide component. Never wrap any icon in a colored circle, square, rounded container, or chip background, regardless of context (tiles, rows, panels, grids).

Wrong: every transaction row is its own rounded card with border and shadow.
Wrong: category shown as `<span class="bg-blue-100 text-blue-700 rounded-full px-2">Food</span>`.
Wrong: account type shown as a filled pill "CASH" or "CREDIT".
Right: a flat row with icon + label + muted sub-text + right-aligned amount.
Right: category shown as plain muted text below the transaction title.

## Core visual identity
- **Warm neutrals carry everything.** Use `bg-background` (#fafaf7), `bg-card` (#f0f0eb), `bg-secondary` (#e5e4df). Avoid bright brand color fills on surfaces.
- **The `Surface` component** is the only approved container primitive. Three tones: `canvas` (base workspace), `panel` (primary work area, default), `floating` (tools, popovers). Never replicate its styles inline.
- **Surface composition**: Inside a `Surface`, use `SurfaceHeader`, `SurfaceEyebrow`, `SurfaceTitle`, and `SurfaceDescription` for section headings before adding feature-local heading markup.
- **Typography**: Use the four heading classes (`type-h1`–`type-h4` for serif editorial, `type-h5`–`type-h6` for UI), `type-body-14`, `type-body-12`. Do not use arbitrary font sizes like `text-[15px]`.
- **Radius**: Always use `radius-tight` / `radius-control` / `radius-surface` / `radius-floating`. Do not write `rounded-2xl`, `rounded-3xl`, or any arbitrary `rounded-[Xpx]` value outside the Surface component.
- **Shadows**: Only the Surface component introduces shadow. Do not add `shadow-*` or `box-shadow` values on other elements.
- **Dark mode color-scheme**: Inside the `.dark` selector (e.g. in globals.css), always define `color-scheme: dark;` so that third-party UI library variables utilizing CSS `light-dark()` correctly resolve to their dark mode variants.

## Building a new screen
1. Wrap the page content in the inner content area — no new shell wrappers.
2. Open with a `Surface tone="panel" padding="lg"` containing the section header: eyebrow (ALL-CAPS 12px tracked) + `type-h2` heading + optional `type-body-14` subtext.
3. Use `gap-6` or `gap-8` between top-level Surface blocks. Use `gap-4`–`gap-5` inside a Surface. Use `gap-1`–`gap-3` between rows.
4. For any screen listing items with a detail/register view, use the two-panel grid: `grid-cols-[280px_minmax(0,1fr)]`. Left = inventory, right = register/detail.
5. Every list or register needs an `EmptyState` component.

## Rows and lists
- Row hover: `hover:bg-secondary/50`. Never use border-based hover states.
- Account/category icons: Lucide outline icons at `h-[18px] w-[18px]` with `strokeWidth={1.75}` and `text-muted-foreground`. No filled icons, no bordered chips.
- Amounts: always use `MoneyAmount`. Use `tabular-nums` class. Hero balances: `text-[32px] font-semibold`. Row amounts: `text-sm font-medium tabular-nums`.
- Do not repeat group context (type label, currency label) inside the row if the group heading already provides it.
- For compact read-only key/value metadata inside sheets or review panels, use `DetailField` and `DetailFieldGrid`. Do not recreate rounded label/value blocks locally.

## Buttons and actions
- Primary action: default `Button` (black fill). One per surface.
- Secondary: `Button variant="outline"`. Escape/cancel paths only.
- Ghost: `Button variant="ghost"`. In-row or low-emphasis actions.
- Never use bright colors (`bg-blue-*`, `bg-indigo-*`, etc.) for buttons. Use the token system.
- Icon-only buttons require `aria-label` and a Tooltip.
- Shared interactive controls must provide at least a 44px target below `lg` and 40px at desktop widths.

## Design guard
- Run `npm run check:design-system` before completing UI work. Runtime product UI must use semantic warm-neutral tokens, Moniq radius tokens, and opaque mobile surfaces.
- Raw palettes are allowed only inside explicitly documented data-visualization or committed workspace scenes. Do not use them for ordinary controls, navigation, forms, or statuses.

## Colors for data
- Do not use Tailwind semantic colors (blue, green, indigo) for income/expense or category highlights.
- Use `chart-1` (#cc785c) through `chart-5` (#40403e) for data visualization.
- Use `text-destructive` for negative/expense amounts and error states.

## Full-bleed page views
- Pages that fill the entire `main` area (Budget, Balance, Calendar) must NOT wrap their content in `Surface` — that creates a visible card box around the whole page. Use raw `<div>` or `<section>` elements directly on the background, exactly as `AccountsView` does.
- Pages that own a full-height layout (viewport-fitting with internal section scrolls) must NOT use `PageContainer` — render the view directly from the route `page.tsx` so the view controls its own padding and `h-full` structure. `PageContainer` is only for simple padded-scroll pages.

## Storybook & Visual Workflow
- **All visual/UI development is Storybook-first:** Any visual change, layout refinement, color adjustment, or new component creation must be done and verified in Storybook first before integration.
- Every new screen, stateful component, panel, or modal must get a story in `stories/pages/` or `features/**/components/` covering all possible states (empty, error, loading, populated).
- **Automated Accessibility (a11y) Checks:** Storybook is integrated with `axe-core` and Vitest. Storybook tests run automatically in a headless browser and will fail if there are accessibility violations. Always verify accessibility using the Storybook Accessibility addon panel or CLI.
- **UI Generation & Prototyping:** Leverage Storybook to prototype and generate new UI. Create isolated mock stories first, and only integrate them into the app router once the design, styling, and interactions are fully verified in Storybook.
- Foundation stories in `stories/foundations/` (like Design Language) are references only — do not modify them to fix UI bugs. Fix the component instead.
- Story `play` functions must not query inside portalled content (Sheet, Dialog, Popover) from the root canvas.
- Storybook stories for full-height page views must use `<div className="h-screen">` (no padding) as the wrapper so the viewport-fitting layout renders correctly in the canvas.

# Repo Workflow Rules

- **Spec Kit & Orca bots (`bot:Спекуля архитектор`, `Гравик курьер`)**: Spec Kit (`.specify/`, `.claude/skills/speckit-*`, `specs/`) is for larger features the owner wants specified first; see `docs/spec-driven-development.md`. Default entry is handing off the feature brief to the Orca bot `bot:Спекуля архитектор` (`orca orchestration send --to "bot:Спекуля архитектор" --type handoff --subject "<feature>" --body-file <brief.md>`), and Android phone builds go through `Гравик курьер`. The Claude Code speckit skills are manual-only (`disable-model-invocation`): never start the speckit flow for an ordinary fix or UI tweak. The constitution must mirror `AGENTS.md`, `docs/design.md` and the fintech handbook rather than add rules of its own, and every spec-driven feature still ends with the normal docs, verification, PR and merge gates.
- Before starting any work in this repo (feature, fix, migration, MCP tool, or UI that shows or mutates money), invoke the `fintech-handbook` skill (`.claude/skills/fintech-handbook/SKILL.md`, distilled from https://w.pitula.me/fintech-engineering-handbook), state which of its rules apply, and re-check its pre-merge checklist before opening the PR.
- After completing meaningful work in this repo, invoke the `instruction-retrospective` skill to review execution problems and update durable instructions.

- Database changes are isolated-test-first: rebuild every migration twice on local Supabase in CI, seed synthetic personas, verify schema/RLS/grants/tenant isolation, then manually promote the exact verified commit. Never use production as the first migration target.
- Local CI and optional staging databases contain synthetic personas only. Seed scripts must refuse production targets and may accept localhost only with an explicit `local-*` staging ref.
- UI pull requests must change a focused Storybook story before application integration; CI enforces this through `npm run check:storybook-first`.
- Keep the Vercel function region next to the database: `vercel.json` pins `dub1` beside the Supabase project in `eu-west-1`. Moving either side without the other puts an ocean on every database round trip (snapshot p50 was 7-9 s from `iad1`); compare `performance_events` before and after any region change.
- Before upgrading Next.js or its SWC package on Windows, stop active app and Storybook processes that can lock native binaries. Do not run `npm audit fix --omit=dev` in a development checkout because npm removes the installed dev dependency tree.
- Finance data is online only: the React Query snapshot (`financeSnapshotQueryKey`) is the single source of truth. PowerSync, the local SQLite replica and the offline command queue were removed; do not reintroduce a device-side replica without first measuring `performance_events` for the backend latency it would hide.

- This repo is developed directly on Windows/PowerShell. Do not use WSL for normal project commands unless the user explicitly asks for it.
- When starting a new feature in this repo, first update from the latest remote `main`, then create a fresh feature branch from that current base.
- Before starting implementation, branching, or opening/updating a PR in this repo, run `git fetch origin` and verify the intended base against the freshly fetched `origin/main`. Do not rely on a pre-existing `main...origin/main` status line without fetching first.
- Before producing an implementation plan for new feature work in this repo, run `git fetch origin` and inspect the relevant files on `origin/main`. If related functionality already exists on the fetched base, call that out in the plan and frame the work as reuse/extension instead of a greenfield build.
- Before editing files for new reviewable implementation work in this repo, create/switch to a fresh feature branch from the fetched `origin/main`. Do not start coding on an old topic branch unless the user explicitly asks to update that open PR branch.
- Before opening a PR in this repo, update the relevant documentation first, then prepare the PR.
- After completing reviewable work in this repo, create a pull request unless the user explicitly says not to.
- Do not send a final response for reviewable implementation work in this repo until the pull request exists, or until a concrete blocker to creating it has been reported.
- After finishing implementation work, always run the full suite of local verification checks before pushing to origin. This includes running `npm run check:storybook-first`, `npm run lint`, TypeScript compilation checks (`npm exec -- tsc --noEmit`), unit tests (`npm run test:unit`), Storybook tests (`npm run test-storybook`), and the Next.js production build (`npm run build`). Do not push code that has not passed all these checks locally.
- Run Storybook tests with `npm run test-storybook` directly; this Vitest-backed command does not support Jest's `--runInBand` option.
- In Storybook stories or Vitest tests, avoid using static mock dates that will eventually expire relative to the real current date; use dynamic future dates or mock the system clock to prevent tests from failing as time passes.
- For wallet, allocation, and other finance-state mutations in this repo, keep invariants in pure domain helpers and cover them with node-level tests. Do not leave critical create/edit/delete rules only inside React component handlers.
- In this repo, deterministic reversible mutations are optimistic by default: update the relevant query cache and close validated forms immediately, persist in the background, then reconcile or roll back with a localized toast. Do not await the backend response to dismiss a form.
- Treat file parsing/upload, authentication, and external integration calls as explicit blocking exceptions because their result cannot be predicted locally. During mutation audits, classify every remaining awaited submit or `mutateAsync` call as an intentional exception or convert it to the optimistic action layer.
- For finance runtime code in this repo, do not import mock wallet or transaction snapshots into app pages or live data hooks. Mocks are only for stories, tests, and isolated fixtures once a domain slice has moved to Supabase.
- Cross-domain mutations that affect `financeSnapshotQueryKey` must route finance updates through the shared `FinanceMutationCoordinator`; do not let a second coordinator write that cache. When one backend operation spans multiple mutation queues, start it only after every affected queue reaches that command.
- For finance analytics in this repo, never aggregate category or cashflow totals across currencies into one number. Keep category trees, summaries, and reports split by wallet/transaction currency.
- For investment or other market-data refresh fixes, verify required production secrets, run the deployed refresh, and confirm fresh rows in the linked database before reporting the bug fixed. Provider fallbacks must use persisted instrument metadata for fields omitted by shorter responses, and any missing active symbol must make the refresh fail rather than return a silent success.
- For UI work in this repo, do not hand-roll components or interaction patterns when the project UI library or approved component libraries already provide a suitable primitive. Compose from the library first and treat custom UI as the fallback only when no library option fits.
- The primary component library in this repo is `shadcn/ui`. For layout or structural UI changes, use the `shadcn` CLI and existing `components/ui` primitives first. Only build custom UI when the task is explicitly bespoke or the library does not provide the needed pattern.
- For UI work in this repo that touches `shadcn/ui` components, registries, presets, or `components.json`, use the installed `shadcn` skill first.
- In this repo, build UI through the design system by default: reuse theme tokens, `components/ui` primitives, and existing composition patterns before introducing any new layout or visual pattern.
- In this repo, when iterating on stateful UI primitives such as date pickers, popovers, calendars, dropdowns, or sheets, create and maintain an isolated Storybook story that opens directly into the interaction state needed for review. Use that focused story as the primary verification surface before adjusting the screen-level integration.
- In this repo, when fixing visual alignment or spacing issues, inspect the actual box geometry, line-height, and spacing in DevTools before changing classes, and re-check the same elements after the patch. Do not rely on repeated blind 1px nudges without geometry inspection.
- In this repo, when refining sheet-based or row-based forms, make spacing and ordering changes in shared layout wrappers or section structure first. Do not solve rhythm issues by repeatedly overriding control-level text size, radius, hover, or focus styles inside the form file.
- In this repo, when adding or changing controls inside transaction/account/category forms, first inspect the existing shared form primitives and Storybook examples. Implement the control through shared wrappers or extend the primitive layer; only add feature-local markup/classes after explicitly confirming no existing primitive fits.
- In this repo, when labeling custom controls such as `Select`, `ToggleGroup`, or other non-native widgets inside `components/ui/field`, do not leave a bare `FieldLabel` without a native target. Use `FieldTitle` for section-style labels or wire an explicit accessible association.
- In this repo, `components/ui/toggle-group` is backed by Base UI and uses array-valued `value`/`onValueChange` even for single-choice groups. Adapt scalar form state to `[value]` at the UI boundary instead of changing domain form state to arrays.
- For any visual/UI design, redesign, polish, critique, audit, or interface implementation work in this repo, use the installed `impeccable` skill first, then apply the Moniq design-system rules and `shadcn` workflow as the repo-specific authority.
- For UI work in this repo, use `chrome-devtools` against the verified local preview when available to inspect live layout, interaction states, console errors, and network behavior before concluding a visual fix is correct. Do not rely only on static screenshots when the issue involves hover, focus, selection, auth redirects, or runtime rendering. For screenshots specifically, always prefer `mcp__chrome-devtools__take_screenshot` (instant, no access grant needed) over `mcp__computer-use__screenshot`. If devtools MCP returns "already running", try calling the tool anyway — it often works despite the error; if it returns a black screen, call `navigate_page` first.
- This repo intentionally uses one mobile layout for every viewport below `1024px`. Tailwind `sm` and `md` breakpoints are normalized to `lg` in `app/globals.css`; do not introduce intermediate tablet layout variants unless the product breakpoint strategy is explicitly changed.
- For Playwright E2E, UI smoke, authenticated browser-flow, or visual browser verification work in this repo, use the installed QASkills Playwright E2E instruction pack at `C:\Users\PC\.gemini\config\instructions\playwright-e2e\SKILL.md` when it is available. Apply its user-centric selector and isolation guidance, but keep Moniq-specific preview, seeded-auth, Windows/PowerShell, and Storybook rules authoritative when they differ.
- In this repo, do not sign off a Storybook or UI fix until the touched story/page has been opened in DevTools and checked for console errors introduced by the change, especially hydration warnings, nested interactive elements, and `next-intl` environment fallbacks.
- In this repo, when checking Storybook console output for a touched story, prefer the isolated `iframe.html?id=<story-id>&viewMode=story` URL in DevTools so Storybook manager/addon console noise is not mistaken for component runtime issues.
- In this repo, if both browser verification paths (`chrome-devtools` and Playwright/browser backend) are unavailable, stop presenting UI work as visually verified. Call out the browser-tool outage explicitly, switch to code-only verification, and avoid long iterative pixel-tuning until a live browser path is restored.
- In this repo, charts built with `lightweight-charts` must keep the TradingView attribution logo enabled unless the project has a license that explicitly permits removing it.
- In this repo, when a Storybook story renders through a portal-backed primitive such as `Sheet`, `Dialog`, `Popover`, or `DropdownMenu`, do not write `play` assertions that search only inside the story canvas. Target the portalled surface explicitly or omit the `play` check, otherwise Storybook will report false runtime failures against working UI.
- In this repo, portal-backed fullscreen overlays must apply iOS safe-area insets in the shared overlay primitive because they do not inherit `.mobile-shell` padding. Keep a mobile Storybook state that simulates a non-zero inset and asserts that dismissal controls remain below it.
- In this repo, client-side form schemas should treat account, category, allocation, and similar relational IDs as opaque strings unless the exact UUID format is itself the feature under test. Keep strict persistence-format validation in API/domain layers so Storybook fixtures and local mocks do not break UI rendering.
- In this repo, all user-facing copy must go through `next-intl`: keep messages in `messages/{locale}.json`, use `useTranslations`/`getTranslations`, and do not introduce new hardcoded UI text in JSX.
- Hard rule: no new human-readable string literals may be added to runtime UI without a localization key. This includes JSX children, `aria-label`, `title`, `placeholder`, tooltip text, empty states, form validation messages, toast/status copy, metadata, and API error messages surfaced to users. For Storybook, demo fixture names may stay literal only when they are data examples; any visible component copy or reusable story text must use the same localization path as the component.
- Before finishing UI/API work that adds or changes copy, grep the touched files for literal English/Russian user text and move it into `messages/{locale}.json` plus `messages/en.d.json.ts`. Protocol constants, route paths, enum values, CSS classes, MIME types, and schema identifiers are the only allowed unlocalized string literals.
- Localization audits in this repo must include template literals and hand-built HTML/metadata, not only JSX text and JSX attributes.
- In this repo, localized navigation must use the wrappers from `@/i18n/navigation` instead of raw `next/link` or `next/navigation` APIs in user-facing route transitions.
- In this repo, when locale routing and auth/session middleware both apply, compose them in the root `proxy.ts` and keep login/dashboard redirects locale-aware. Do not leave a second middleware path that redirects to bare `/login` or `/dashboard`.
- In this repo, if API routes return user-facing error messages to the UI, localize those messages from the request locale instead of returning hardcoded English fallbacks.
- In this repo, when consolidating or removing a user-facing route, keep the old pathname as a redirect to the new canonical route and preserve existing query parameters so deep links and sheet-opening flows keep working.
- In this repo, keep translations in `messages/{locale}.json` grouped by stable namespaces such as `common`, `navigation`, `auth`, `accounts`, `transactions`, and `categories`. Add new copy to an existing namespace when it fits before creating a new top-level group.
- In this repo, translation keys must be stable identifiers like `view.title`, `form.fields.name`, or `common.errors.wallet.create`. Do not use visible text as a translation key.
- In this repo, server components and server helpers must use `getTranslations` or request-scoped translators; client components must use `useTranslations`. Do not bypass `next-intl` with ad-hoc locale conditionals in component code.
- In this repo, when adding pluralized, conditional, or count-based copy, use ICU messages in the locale JSON files instead of assembling grammar in TypeScript.
- In this repo, after editing `messages/{locale}.json`, validate the edited JSON files explicitly before reporting success. Do not assume a small manual patch preserved the namespace structure that `next-intl` expects.
- In this repo, after adding new top-level namespaces or navigation keys to `messages/en.json`, also update `messages/en.d.json.ts` with the same additions — TypeScript reads the `.d.json.ts` declaration file, not the JSON directly, so new keys are invisible to the type checker until the declaration is updated.
- In this repo, when adding or changing `tsconfig` path aliases, keep `vitest.unit.config.ts` aliases in sync so unit tests resolve the same imports as Next.js builds.
- When a feature needs to display the app's own public URL (MCP config snippets, OAuth callback URIs, webhook setup instructions), read it from `process.env.NEXT_PUBLIC_APP_URL` — never hardcode a placeholder like `your-domain`. The env var is set in `.env.local` and Vercel.
- When changing the canonical app domain, update the Vercel production `NEXT_PUBLIC_APP_URL`, keep the legacy host as a permanent path/query-preserving redirect, and verify both OAuth discovery documents plus the MCP `WWW-Authenticate` resource URL after deployment.
- Keep local MCP runtime logs such as `mcp-server.log` and `mcp-server-error.log` excluded from Git and Vercel deploy bundles; these files can grow large enough to block deployment uploads.
- Keep ChatGPT MCP widget templates in dedicated modules rather than embedding duplicate HTML in the route. Widget-enabled tools must declare matching output schemas, render human-readable names instead of UUIDs, and use the MCP Apps `ui/notifications/tool-result` bridge with `window.openai` only as a compatibility fallback. Before committing widget HTML, source every visible label from the request-scoped `next-intl` translator and test all report groups, including income and uncategorized data.
- For MCP API routes that authenticate with Moniq bearer API keys rather than a Supabase user session, keep tenant resolution inside SECURITY DEFINER RPCs by passing the API key hash or another non-user-controlled credential. Do not expose RPCs that trust caller-supplied `user_id`, and do not switch local MCP runtime paths to require `SUPABASE_SERVICE_ROLE_KEY` unless that env is verified in this repo.
- In this repo, when a new overlay mode or sheet behavior is needed in more than one place, extend the shared `components/ui` primitive instead of forcing it with consumer-side class overrides against an unrelated variant.
- For Supabase schema changes in this repo, prefer the current schema as the source of truth. Do not add backward-compatibility fallbacks for obsolete columns, RPC signatures, or rows unless the user explicitly asks for a migration window; deleting or reshaping old data is acceptable when it keeps the schema clean.
- This repo uses the linked remote Supabase project as the development database. When schema changes are required, apply the repo migrations to the linked remote immediately instead of deferring them to a separate local database flow.
- In a fresh worktree of this repo, do not assume Supabase link metadata exists just because another sibling checkout is linked. Before running `npx supabase db push`, verify `supabase/.temp/project-ref` exists in that exact worktree, or re-link/copy the metadata first.
- If `npx supabase db push` reports remote migration versions missing from the local migrations directory, do not run migration repair blindly. Run `npx supabase migration list`, report the missing remote version, and stop unless the user explicitly approves reconciling migration history.
- After applying migrations to the linked Supabase project, verify remote objects with `supabase db query --linked`; plain `supabase db query` targets the local database and can fail when local Postgres is not running.
- When a migration redefines an existing RPC, derive it from the latest repository definition, compare the complete return contract before applying it, and invoke representative remote calls for every major branch such as `include_context = false` and `include_context = true`; function-text and grant checks alone do not catch missing CTE columns or regressed response shapes.
- After adding MCP SECURITY DEFINER RPC helpers, verify direct execute grants with `has_function_privilege` and explicitly revoke helper functions from `public`, `anon`, and `authenticated`; only the intended key-hash wrapper RPCs should be executable by MCP roles.
- After completing meaningful work in this repo, invoke the `instruction-retrospective` skill to review execution problems and update durable instructions.
- For this repo, do not reuse an already running `next start` preview after source changes. Rebuild with `npm run build`, restart the preview process, and then verify the reported app URL by HTTP before claiming the local preview is current.
- For this repo, run `npm run test:e2e:pwa` against a production `next start` preview after `npm run build`; the dev preview is not an authoritative service-worker/PWA verification surface.
- For this repo, `npm run preview:live` must reuse healthy dev servers on `http://localhost:3008` and `http://localhost:6008` so HMR, authentication, and the current browser page remain intact. Use `npm run preview:refresh` only when a server is stale, broken, or a clean restart is explicitly needed. Do not rotate ports.
- During a manual UI iteration session, keep one existing in-app browser tab on the user's current authenticated route. Do not open replacement tabs, navigate back to login, or restart healthy previews after ordinary source edits; rely on HMR and refresh the current page only when necessary.
- In this repo, the app shell sets `body` and `main` to `overflow-hidden`. Every scrollable page view must add `overflow-y-auto` to its own outermost container (the root element returned by the page or top-level view component). Do not rely on the shell to scroll; do not set `h-full` without a matching `overflow-y-auto` on the same element.
- In this repo, `proxy.ts` must export the middleware handler as a named `proxy` export in addition to default: `export async function proxy(...)` + `export default proxy`. Turbopack's middleware template resolves `mod.proxy` for proxy files; a default-only export causes a silent `adapterFn is not a function` error on every request.
- If the app shows hydration mismatches or old styling after recent edits, treat a stale `.next` build or stale `next start` process as the first debugging target before changing React code.
- If App Router files are moved or renamed in this repo and TypeScript still reports `.next/*/validator` imports for the old paths, clear `.next` before treating it as a code bug.
- If local Next dev/preview tooling rewrites tracked `next-env.d.ts` from `.next/types/routes.d.ts` to `.next/dev/types/routes.d.ts`, restore the tracked import before finishing unless the task intentionally changes Next type generation.
- In the final response, always include:
  - the PR link, if a PR exists
  - the local app URL, only after verifying it via HTTP
  - the local Storybook URL, only if Storybook exists and has been verified via HTTP
- If a PR does not exist yet, say that explicitly instead of implying one exists.
- If Storybook is not configured yet, say that explicitly instead of implying one exists.

# Windows Environment

- Do not attempt `npm install -g supabase` — the Supabase CLI rejects global npm installs. On Windows, download the binary from GitHub releases, extract with `tar -xzf`, and move `supabase.exe` to `C:\Users\PC\bin\` which is already in PATH.
- The `claude` CLI is not on the bash PATH. Its full path is `C:\Users\PC\AppData\Roaming\Claude\claude-code\2.1.101\claude.exe`. Use this path or invoke via PowerShell when running `claude` commands in scripts.
- `supabase login` requires a TTY and will fail in non-interactive shells. Always use `supabase login --token <token>` or set `SUPABASE_ACCESS_TOKEN` env var. The login token is the personal access token from supabase.com/dashboard/account/tokens — it is different from the project anon key.
- Running `npm run dev` or `npm run storybook` with `&` in Git Bash does not keep the process alive after the shell exits. Use `start cmd /k "npm run ..."` to open a persistent terminal window, or run with `run_in_background: true` and read the output file.
- If `npm run preview:live` fails on Windows with `spawn ...\node_modules\.bin\next ENOENT`, start the same stable previews with `npm.cmd run dev -- --hostname 0.0.0.0 --port 3008` and `npm.cmd run storybook -- --host 0.0.0.0 --port 6008`, then verify both URLs with `curl.exe -I`.
- If full `npm run lint` scans untracked `.claude/worktrees/**/.next/**` output and reports generated-bundle errors, rerun ESLint with `.claude/**` ignored and report any remaining source-tree errors separately.
- For authenticated local UI verification in this repo, run `npm run preview:live`, verify the app URL with HTTP, then run `npm run test:e2e:auth`. For a write-path smoke test, run `npm run test:e2e:add-transaction`; it uses the same seeded user and creates a transaction through the real UI. The auth test first runs `npm run test:e2e:setup`, which uses the dedicated Supabase e2e user from `.env.local` and seeds stable test data. Add `SUPABASE_SERVICE_ROLE_KEY` locally when email confirmation or password reset requires admin setup. A DevTools check against an already-authenticated browser tab is useful, but it is not a reproducible regression gate.
- On this machine, git user identity is `evgarct <evgarct@gmail.com>`. If `git commit` fails with "Author identity unknown", run `git config user.email evgarct@gmail.com && git config user.name evgarct` before retrying.
- Storybook picks the next available port if 6008 is occupied. When reporting the Storybook URL, read the actual port from startup output rather than assuming 6008.
- In PowerShell, quote Next.js App Router paths that contain brackets or parentheses, such as `app/[locale]/(app)/settings/page.tsx`, when passing them to `git diff`, `Get-Content`, or other shell commands.
- In this repo, on mobile viewports (below 1024px), all main page backgrounds, mobile-overlay headers, and fullscreen sheets must use the `bg-card` (#f0f0eb) background token to align with the iOS status bar and safe area colors exposed by `.mobile-shell`. Use `bg-card lg:bg-background` for containers and headers to preserve off-white backgrounds on desktop.
- For any change, feature extension, or design update in this repo, agents must document all details in the corresponding Markdown files under `docs/` and capture/refresh visual mockup screenshots under `.codex-artifacts/` or the artifacts directory. No code changes should be published without aligning documentation and visual assets first.
- In database triggers, avoid running balance-based allocation limits or validations on transient/intermediate tables updates. Use session-local config flags (e.g. `current_setting('moniq.disallow_allocation_enforcement', true)`) to skip enforcement during transient updates and run them once at the end of the transaction.
- For text inputs mapping to numeric fields in React Hook Form + Zod, use strings in form state and preprocess them in Zod to prevent characters like decimal points from being aggressively formatted/lost during active typing.
- In this repo, when fixing review comments on a pull request, always resolve the matching review threads on GitHub via the API or GraphQL immediately so the user can easily see they are resolved.

<!-- ASTRYX:START -->
Astryx v0.1.2 · 148 components
CLI: run every command as `npx astryx <cmd>` (shown below as `astryx ...`).

SETUP (once, in your app entry e.g. main.tsx) — without these, components render unstyled:
  import "@astryxdesign/core/reset.css";
  import "@astryxdesign/core/astryx.css";

WORKFLOW — discover, don't guess. Before writing UI:
1. `astryx build "<idea>"` — START HERE: returns a kit (closest [page] + [block]s + [component]s). No args = full playbook.
2. `astryx template <name> [--skeleton]` — scaffold the [page]/[block]s it named, or study their layout. Templates are reference code.
3. `astryx component <Name>` — props + examples for every component you use.

RULES:
- No <div> — components do all layout/spacing. Full page → AppShell; sidebar nav → SideNav.
- Custom styling: component props first; else Tailwind utilities backed by tokens (bg-surface, text-primary, rounded-lg) via tailwind-theme.css. No raw hex/px.
- Tokens for every value (`astryx docs tokens`). Brand/accent via `astryx theme` — never override --color-* in :root.

MORE CLI:
  search "<query>"   find any component / hook / doc / template / block
  component --list   148 components by category
  template --list    page + block recipes
  docs <topic>       color, elevation, icons, illustrations, migration, motion, principles, shape, spacing, styling, theme, tokens, typography
  swizzle <Name>     eject component source (--gap reports why)
  upgrade --apply    run after any @astryxdesign/core bump
<!-- ASTRYX:END -->
