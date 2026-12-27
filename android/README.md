# Moniq for Android

The native Moniq app (`com.evgarct.moniq`): Today, Balance, wallet history, the transaction
form, the Hermes chat and automatic payment/bank notification capture. Kotlin and Jetpack Compose, one module.

Product and design notes live in [`docs/android-app.md`](../docs/android-app.md).

## Setup

1. Copy `local.properties.example` to `local.properties` (gitignored) and fill it in:
   - `moniq.api.url`: the Moniq backend (`https://moniq.fyi`)
   - `moniq.supabase.url`, `moniq.supabase.anonKey`: the Supabase project behind it
   - `hermes.api.url`, `hermes.api.key`: the Hermes API server. Leave both empty to build without the chat backend.
   - `wallet.cards`: `last4:Wallet name` pairs for the cards whose payments go to Hermes
2. Build, install and prepare the phone with `scripts/android-debug.ps1` (same workflow as
   `C:\Projects\Form\scripts\android-debug.ps1`; pairing runbook in `C:\Projects\Form\docs\ANDROID_DEBUGGING.md`):

   ```powershell
   .\scripts\android-debug.ps1 -Action Devices
   .\scripts\android-debug.ps1 -Action BuildAndInstall
   .\scripts\android-debug.ps1 -Action GrantNotificationAccess
   .\scripts\android-debug.ps1 -Action Launch
   ```

## Layout

| Path | What it holds |
| --- | --- |
| `data/` | Models of the finance snapshot, the HTTP layer (Supabase Auth, Moniq API, Hermes stream), the session, and `Repo` with its disk cache and optimistic mutations |
| `domain/Finance.kt` | Pure selectors and money formatting. Amounts in different currencies are never summed |
| `wallet/` | Bank & Google Wallet capture: notification listener, noise/card/repeat gates, pairing bundler, serialized Hermes drain worker, notifications |
| `ui/` | Theme tokens, motion vocabulary, icons, shared components and every screen |

`res/font` bundles Newsreader and Inter (variable fonts from the Google Fonts repository, SIL Open
Font License 1.1). `ui/CategoryIcons.kt` is generated from the lucide icons the web `CATEGORY_ICON_MAP` uses. When that
map changes, regenerate it instead of editing by hand.

## Data

The app is a client of the same `/api/*` routes as the web app. It signs in with Supabase Auth and
sends `Authorization: Bearer <access token>` with `X-Moniq-Client: android`. The finance snapshot is
the single source of truth: the last answer is cached on disk for an instant cold start and every
mutation returns a fresh snapshot. Mutations are optimistic and roll back to server truth on failure.

## Bank & Google Wallet capture

`WalletNotificationListenerService` reads notifications from four apps:

- **Google Wallet** (`com.google.android.apps.walletnfcrel`): matched by card `last4` (`wallet.cards` + cards linked in You)
- **Revolut** (`com.revolut.revolut`): `Revolut` and `Pro` (includes CZK conversion on foreign-currency purchases)
- **Raiffeisenbank CZ** (`cz.rb.app.smartphonebanking`): `Income Vault`, `Savings`, and `Credit Card`
- **Raiffeisenbank RU** (`ru.raiffeisennews`): `Rouble Pool`

The app hands each captured event to Hermes, which records it in Moniq on its own with its
`moniq-wallet-import` skill (expenses, income, own-wallet transfers, and debt payments): it reconciles
against the ledger, marks a matching plan paid or creates a new paid entry, and picks the category.
Nothing asks the user to confirm.

The app keeps the deterministic gates (`NotificationFilter` and `CaptureRules`), which an LLM should
not be trusted with:

- non-transaction channels and content (Revolut calls, OTP/3DS confirmation codes, declined attempts,
  marketing, verification prompts without an amount) are dropped before storage or Hermes
- for Google Wallet, only a card linked to a Moniq wallet is handed over; any other payment card is
  kept as "Link card" in You and never sent on its own (newly added `wallet.cards` defaults seed per
  card without restoring cards the user explicitly forgot)
- an exact repeat of a notification is dropped by its id
- closely arriving paired notifications (Google Wallet + its bank app within 20 s, or two bank apps
  with a matching amount on an own-wallet transfer) are bundled into ONE Hermes turn after a short
  coalescing delay (10 s normal, 15 s for foreign-currency Google Wallet taps, tightened to 3 s once
  paired), sharing full context such as Revolut's CZK debit for an EUR tap
- a late repeat within 120 s (same source, or paired source already recorded in the same currency)
  is handed over read-only

`CaptureWorker` drains queued bundles serially through one WorkManager queue (`APPEND_OR_REPLACE`)
with a stable session id and `Idempotency-Key`, eliminating Wallet-vs-bank race conditions. Recent
completed captures from the same bank (last 15 min) are passed as read-only context so a delayed bank
push can complete an earlier foreign-currency Google Wallet `needs_review`. Whatever Hermes answers is
shown in the Hermes chat (labeled by source) and as a notification that opens the chat — except
`::status duplicate` and `::status ignored`, which stay quiet in the chat/log without pushing a
notification. The skill's trailing `::status` line is stripped before display.

While Hermes is unreachable, payments stay queued for up to 7 days. The queue restarts straight away,
skipping its retry backoff, when the default network changes (including Tailscale coming up), when the
app is opened, or when a new payment arrives; a turn already running is never interrupted. After 5
minutes of waiting, one notification says how many payments are held up and opens Tailscale on tap.

Tailscale does not reconnect by itself after the phone restarts unless it is set as the always-on VPN:
Android Settings → Network & internet → VPN → Tailscale (gear) → Always-on VPN. Leave "Block
connections without VPN" off.

To exercise the pipeline on a debug build (always handed over read-only, so it reaches Hermes without
writing to the ledger):

```powershell
.\scripts\android-debug.ps1 -Action TestWalletNotification -Source wallet -Code "BILLA DANKT 0005066" -OutputPath "7.68 € with Revolut Mastercard ••5583"
.\scripts\android-debug.ps1 -Action TestWalletNotification -Source revolut -Code "BILLA" -OutputPath "Paid €7.68 (192.45 Kč) at BILLA"
.\scripts\android-debug.ps1 -Action TestWalletNotification -Source rbcz -Code "Raiffeisenbank" -OutputPath "Odchozí platba 5 000 Kč na účet Spoření"
.\scripts\android-debug.ps1 -Action TestWalletNotification -Source rbru -Code "Райффайзен Онлайн" -OutputPath "Покупка 1 250 ₽ Пятерочка"
```

## Hermes

The chat talks to the Hermes gateway's OpenAI-compatible API (`/v1/chat/completions`, streamed).
The first turn of a conversation carries a short brief; later turns send `X-Hermes-Session-Id` so
Hermes continues its own transcript. `hermes.safronov.dev` resolves to a Tailscale address, so the
phone has to be on the tailnet for the chat to connect.
