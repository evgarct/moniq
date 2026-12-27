package com.evgarct.moniq.wallet

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.Operation
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import com.evgarct.moniq.BuildConfig
import com.evgarct.moniq.MoniqApp
import com.evgarct.moniq.data.ApiException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Captures payment and bank notifications from Google Wallet, Revolut, Czech Raiffeisenbank and
 * Russian Raiffeisenbank and hands them to Hermes, which reconciles and records them in Moniq on
 * its own. The app applies deterministic noise/card/repeat gates, bundles closely arriving paired
 * notifications (e.g. Google Wallet EUR + Revolut CZK) and serializes Hermes turns.
 */
class WalletNotificationListenerService : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val (source, fromTest) = resolveSource(sbn) ?: return
        val flags = sbn.notification.flags
        if (flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (flags and Notification.FLAG_ONGOING_EVENT != 0) return

        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val bigOrText = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString()?.trim().orEmpty()
        val text = bigOrText.ifEmpty {
            extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
                ?.joinToString("\n")
                .orEmpty()
        }
        if (title.isEmpty() && text.isEmpty()) return

        val channelId = sbn.notification.channelId
        // A test notification is always marked readOnly and isolated from writable bundles.
        ingest(applicationContext, title, text, sbn.postTime, source = source, channelId = channelId, readOnly = fromTest)
    }

    private fun resolveSource(sbn: StatusBarNotification): Pair<CaptureSource, Boolean>? {
        CaptureSource.fromPackage(sbn.packageName)?.let { return it to false }
        // Debug builds accept `adb shell cmd notification post -t <title> <tag> <text>`.
        if (BuildConfig.DEBUG && sbn.packageName == "com.android.shell") {
            val testSource = when (sbn.tag) {
                TEST_TAG -> CaptureSource.GOOGLE_WALLET
                TEST_TAG_REVOLUT -> CaptureSource.REVOLUT
                TEST_TAG_RBCZ -> CaptureSource.RAIFFEISEN_CZ
                TEST_TAG_RBRU -> CaptureSource.RAIFFEISEN_RU
                else -> null
            }
            if (testSource != null) return testSource to true
        }
        return null
    }

    companion object {
        const val WALLET_PACKAGE = "com.google.android.apps.walletnfcrel"
        const val TEST_TAG = "moniq-wallet-test"
        const val TEST_TAG_REVOLUT = "moniq-revolut-test"
        const val TEST_TAG_RBCZ = "moniq-rbcz-test"
        const val TEST_TAG_RBRU = "moniq-rbru-test"
        private const val DRAIN_WORK_NAME = "moniq-capture-drain"

        fun ingest(
            context: Context,
            title: String,
            text: String,
            postedAt: Long,
            source: CaptureSource = CaptureSource.GOOGLE_WALLET,
            channelId: String? = null,
            readOnly: Boolean = false,
        ) {
            val app = context.applicationContext as MoniqApp
            if (app.sessions.current == null) return // signed out: nothing to record into
            val parsed = WalletParser.parse(title, text, source)
            if (NotificationFilter.shouldDrop(source, channelId, title, text, parsed)) return

            val id = WalletParser.captureId(postedAt, title, text, source)
            val snapshot = app.repo.cachedSnapshotBlocking()
            snapshot?.let(app.captures::seedCards)
            val now = System.currentTimeMillis()
            val capture = CaptureRules.decide(parsed, id, title, text, postedAt, snapshot, app.captures, source, channelId, now, readOnly)
            if (!app.captures.insert(capture)) return // the same notification delivered again
            if (capture.state == "queued") {
                // If this notification pairs with an already-queued (not yet dispatched) capture,
                // tighten both readyAt timestamps so the bundle dispatches promptly.
                val paired = app.captures.queued().filter { CaptureRules.canBundle(it, capture, snapshot) }
                if (paired.isNotEmpty()) {
                    val fastReadyAt = now + CaptureRules.PAIRED_DELAY_MS
                    val ids = paired.map { it.id }.toSet() + capture.id
                    app.captures.updateMany(ids) { item ->
                        item.copy(readyAt = minOf(item.readyAt, fastReadyAt))
                    }
                }
                enqueueDrain(context) // durable first, then skip the backoff of an older stuck payment
                app.resumeCaptures()
            }
        }

        /** Immediately dispatch a specific queued capture (e.g. after linking an unknown card in Settings). */
        fun enqueue(context: Context, captureId: String) {
            val app = context.applicationContext as MoniqApp
            app.captures.update(captureId) {
                it.copy(
                    readyAt = 0L,
                    bundledWithId = null,
                    dispatchedKey = null,
                    dispatchedPrompt = null,
                    dispatchedMemberIds = emptyList(),
                )
            }
            enqueueDrain(context)
        }

        /**
         * Serialized single-lane drain queue: APPEND_OR_REPLACE guarantees only one worker runs at
         * a time (eliminating Wallet-vs-Bank race conditions) while never dropping work that arrives
         * as an active worker is finishing.
         */
        fun enqueueDrain(context: Context, policy: ExistingWorkPolicy = ExistingWorkPolicy.APPEND_OR_REPLACE): Operation {
            val request = OneTimeWorkRequestBuilder<CaptureWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            return WorkManager.getInstance(context).enqueueUniqueWork(DRAIN_WORK_NAME, policy, request)
        }

        /**
         * Restart a queue that is only sitting out its retry backoff (up to 5 hours, and newer
         * payments wait behind it). Called when a network, such as the Tailscale VPN, comes back,
         * when the app is opened, and after a new capture. A worker holds [drainLock] for as long as
         * it talks to Hermes, so a running turn is never replaced; one that starts during the
         * replacement is still waiting for the lock and has sent nothing.
         */
        suspend fun resumeDrain(context: Context) {
            val app = context.applicationContext as MoniqApp
            if (app.captures.queued().isEmpty() || !drainLock.tryLock()) return
            try {
                enqueueDrain(context, ExistingWorkPolicy.REPLACE).await()
            } finally {
                drainLock.unlock()
            }
        }

        /** Held by the draining worker, or briefly while the queue is being replaced. */
        internal val drainLock = Mutex()
    }
}

/**
 * Drains queued captures one bundle at a time, waiting out each capture's short coalesce window so
 * paired Google Wallet + bank notifications (or two legs of an own-wallet transfer) are sent in one
 * Hermes turn. Before dispatching, the exact bundle, prompt, and idempotency key are persisted so
 * network retries replay the identical request without mutating the bundle.
 */
class CaptureWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = WalletNotificationListenerService.drainLock.withLock { drain() }

    private suspend fun drain(): Result {
        val app = applicationContext as MoniqApp

        while (true) {
            val head = app.captures.queued().firstOrNull() ?: return Result.success()

            // Wait out the short coalesce window only for fresh (not yet dispatched) captures.
            if (!head.isDispatched) {
                while (true) {
                    val current = app.captures.find(head.id) ?: break
                    if (current.state != "queued" || current.isDispatched || current.bundledWithId != null) break
                    val remaining = current.readyAt - System.currentTimeMillis()
                    if (remaining <= 0L) break
                    delay(minOf(remaining, 500L))
                }
            }

            val freshHead = app.captures.find(head.id)
            if (freshHead == null || freshHead.state != "queued" || freshHead.bundledWithId != null) continue

            var snapshot = app.repo.cachedSnapshotBlocking()
            if (snapshot == null) {
                runCatching { app.repo.refresh(silent = true) }
                snapshot = app.repo.cachedSnapshotBlocking()
            }
            snapshot?.let(app.captures::seedCards)

            // Either replay an already-frozen in-flight bundle or freeze a new bundle before sending.
            val bundle: List<Capture>
            val primary: Capture
            val prompt: String
            val key: String
            if (freshHead.dispatchedKey != null && freshHead.dispatchedPrompt != null) {
                val members = freshHead.dispatchedMemberIds.mapNotNull { app.captures.find(it) }
                bundle = members.ifEmpty { listOf(freshHead) }
                primary = freshHead
                prompt = freshHead.dispatchedPrompt
                key = freshHead.dispatchedKey
            } else {
                val companions = app.captures.queued().filter { CaptureRules.canBundle(freshHead, it, snapshot) }
                bundle = (listOf(freshHead) + companions).sortedBy { it.postedAt }
                primary = bundle.first()

                if (!app.net.hermesConfigured) {
                    finishBundle(
                        app, bundle, "failed", "failed",
                        "Hermes is not configured in this build, so this payment was not recorded.",
                        snapshot,
                    )
                    continue
                }

                // If this is a standalone Google Wallet capture whose linked wallet was deleted, ignore it.
                if (bundle.size == 1 && primary.captureSource == CaptureSource.GOOGLE_WALLET && snapshot?.account(primary.walletId) == null) {
                    app.captures.update(primary.id) { it.copy(state = "ignored", reason = "The card's wallet no longer exists") }
                    continue
                }

                val recent = CaptureRules.recentContext(bundle, app.captures.items.value, snapshot)
                prompt = CaptureRules.hermesPrompt(bundle, snapshot, recent)
                key = "moniq-wallet-${primary.id}-${Integer.toHexString(prompt.hashCode())}"

                // Persist the frozen dispatch BEFORE the network call so any retry replays the exact
                // bundle, prompt, and idempotency key and never folds later notifications into it.
                val memberIds = bundle.map { it.id }
                app.captures.update(primary.id) {
                    it.copy(dispatchedPrompt = prompt, dispatchedKey = key, dispatchedMemberIds = memberIds)
                }
                val companionIds = bundle.drop(1).map { it.id }.toSet()
                if (companionIds.isNotEmpty()) {
                    app.captures.updateMany(companionIds) { it.copy(bundledWithId = primary.id) }
                }
            }

            val bundleIds = bundle.map { it.id }.toSet()
            if (!app.net.hermesConfigured) {
                finishBundle(
                    app, bundle, "failed", "failed",
                    "Hermes is not configured in this build, so this payment was not recorded.",
                    snapshot,
                )
                continue
            }

            try {
                val reply = app.net.hermesComplete("api-moniq-wallet-${primary.id.replace("-", "").take(20)}", key, prompt)
                Notifier.cancelUnreachable(applicationContext)
                val status = CaptureRules.parseStatus(reply)
                val message = CaptureRules.readReply(reply)
                val state = when (status) {
                    "duplicate" -> "duplicate"
                    "ignored" -> "ignored"
                    "failed" -> "failed"
                    else -> "recorded"
                }
                finishBundle(app, bundle, state, status, message, snapshot)
                if (state == "recorded" && status != "needs_review") {
                    runCatching { app.repo.refresh(silent = true) }
                }
            } catch (error: ApiException) {
                val attempts = primary.attempts + 1
                if ((error.status in 500..599 || error.status == 429) && attempts < 6) {
                    app.captures.updateMany(bundleIds) { it.copy(attempts = attempts) }
                    return Result.retry()
                }
                finishBundle(
                    app, bundle, "failed", "failed",
                    "Hermes did not take this payment: ${error.message ?: "request refused"}",
                    snapshot,
                )
            } catch (_: IOException) {
                // Being offline is judged by age, not by attempts: reconnects and app opens retry freely.
                val now = System.currentTimeMillis()
                if (!CaptureRules.unreachableTooLong(primary.postedAt, now)) {
                    if (CaptureRules.shouldWarnUnreachable(primary.postedAt, now)) {
                        Notifier.hermesUnreachable(applicationContext, app.captures.queued().size)
                    }
                    return Result.retry()
                }
                finishBundle(
                    app, bundle, "failed", "failed",
                    "Hermes stayed out of reach, so this payment was not recorded. Is Tailscale on?",
                    snapshot,
                )
            }
        }
    }

    private fun finishBundle(
        app: MoniqApp,
        bundle: List<Capture>,
        state: String,
        hermesStatus: String?,
        message: String,
        snapshot: com.evgarct.moniq.data.Snapshot?,
    ) {
        val primary = bundle.first()
        val companions = bundle.drop(1)
        val now = System.currentTimeMillis()

        // Prefer home-currency amount from any bundled notification (e.g. Revolut's CZK alongside Wallet's EUR).
        val allAmounts = bundle.flatMap { it.amounts }
            .distinctBy { "${it.currency}:${"%.2f".format(Locale.US, it.amount)}" }
        val preferredCurrency = snapshot?.account(primary.walletId)?.currency
            ?: bundle.firstNotNullOfOrNull { it.captureSource.homeCurrency }
        val bestMoney = WalletParser.pickPrimaryAmount(allAmounts, preferredCurrency)
        val companionSources = companions.map { it.source }.distinct()

        app.captures.update(primary.id) { item ->
            item.copy(
                state = state,
                hermesStatus = hermesStatus,
                reason = message,
                answeredAt = now,
                bundleSources = companionSources,
                amount = bestMoney?.amount ?: item.amount,
                currency = bestMoney?.currency ?: item.currency,
                amounts = allAmounts.ifEmpty { item.amounts },
                dispatchedPrompt = null,
                dispatchedKey = null,
                dispatchedMemberIds = emptyList(),
            )
        }
        companions.forEach { companion ->
            app.captures.update(companion.id) { item ->
                item.copy(
                    state = "merged",
                    bundledWithId = primary.id,
                    hermesStatus = hermesStatus,
                    reason = "Bundled with ${primary.captureSource.label}",
                    answeredAt = now,
                    dispatchedPrompt = null,
                    dispatchedKey = null,
                    dispatchedMemberIds = emptyList(),
                )
            }
        }

        // Duplicate and ignored bank notices stay quiet in the chat/log without buzzing the phone.
        if (!CaptureRules.isSilentStatus(hermesStatus)) {
            app.captures.find(primary.id)?.let { Notifier.report(applicationContext, it, message) }
        }
    }
}
