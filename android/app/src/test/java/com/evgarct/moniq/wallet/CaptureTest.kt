package com.evgarct.moniq.wallet

import androidx.work.WorkInfo
import com.evgarct.moniq.data.Account
import com.evgarct.moniq.data.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureTest {
    private val revolut = Account("w-rev", "Revolut", "cash", null, 870.75, null, "CZK", "2026-01-01", null)
    private val pro = Account("w-pro", "Pro", "cash", null, 59.59, null, "CZK", "2026-01-01", null)
    private val income = Account("w-inc", "Income Vault", "cash", null, 2549.44, null, "CZK", "2026-01-01", null)
    private val savings = Account("w-sav", "Savings", "saving", null, 56956.15, null, "CZK", "2026-01-01", null)
    private val credit = Account("w-cc", "Credit Card", "credit_card", null, -20594.0, 50000.0, "CZK", "2026-01-01", null)
    private val rouble = Account("w-rub", "Rouble Pool", "cash", null, 41847.14, null, "RUB", "2026-01-01", null)
    private val debt = Account("w-debt", "Cozy Nest", "debt", "mortgage", -1351955.02, null, "RUB", "2026-01-01", null)

    private val snapshot = Snapshot(
        accounts = listOf(revolut, pro, income, savings, credit, rouble, debt),
        categories = emptyList(),
        schedules = emptyList(),
        transactions = emptyList(),
        allocations = emptyList(),
        positions = emptyList(),
        defaultCurrency = "CZK",
    )

    @Test fun queueWaitingOutItsBackoffRestartsButARunningTurnIsLeftAlone() {
        assertTrue(CaptureRules.canRestartDrain(emptyList()))
        assertTrue(CaptureRules.canRestartDrain(listOf(WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED)))
        assertFalse(CaptureRules.canRestartDrain(listOf(WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED)))
    }

    @Test fun unreachableHermesWarnsAfterMinutesAndGivesUpAfterAWeek() {
        val minute = 60_000L
        val day = 24 * 60 * minute
        assertFalse(CaptureRules.shouldWarnUnreachable(0, 4 * minute))
        assertTrue(CaptureRules.shouldWarnUnreachable(0, 5 * minute))
        assertFalse(CaptureRules.unreachableTooLong(0, 6 * day))
        assertTrue(CaptureRules.unreachableTooLong(0, 7 * day))
    }

    @Test fun resolvesAllFourPackagesAndWalletMappings() {
        assertEquals(CaptureSource.GOOGLE_WALLET, CaptureSource.fromPackage("com.google.android.apps.walletnfcrel"))
        assertEquals(CaptureSource.REVOLUT, CaptureSource.fromPackage("com.revolut.revolut"))
        assertEquals(CaptureSource.RAIFFEISEN_CZ, CaptureSource.fromPackage("cz.rb.app.smartphonebanking"))
        assertEquals(CaptureSource.RAIFFEISEN_RU, CaptureSource.fromPackage("ru.raiffeisennews"))
        assertNull(CaptureSource.fromPackage("com.example.other"))

        assertEquals(listOf("Revolut", "Pro"), CaptureSource.REVOLUT.candidateWallets(snapshot).map { it.name })
        assertEquals(listOf("Income Vault", "Savings", "Credit Card"), CaptureSource.RAIFFEISEN_CZ.candidateWallets(snapshot).map { it.name })
        assertEquals(listOf("Rouble Pool"), CaptureSource.RAIFFEISEN_RU.candidateWallets(snapshot).map { it.name })
    }

    @Test fun parsesRevolutMultiCurrencyAndPrefersCzkHomeAmount() {
        val parsed = WalletParser.parse(
            title = "BILLA",
            text = "Paid €7.68 (192.45 Kč) at BILLA",
            source = CaptureSource.REVOLUT,
        )
        assertEquals("BILLA", parsed.merchant)
        assertEquals(192.45, parsed.amount ?: 0.0, 0.001)
        assertEquals("CZK", parsed.currency)
        assertEquals(listOf(Money(7.68, "EUR"), Money(192.45, "CZK")), parsed.amounts)
    }

    @Test fun parsesGoogleWalletStyleCreditCardAndEurRevolut() {
        val style = WalletParser.parse("Alza.cz", "2\u00a0299,00\u00a0CZK with STYLE ••2587", CaptureSource.GOOGLE_WALLET)
        assertEquals("Alza.cz", style.merchant)
        assertEquals(2299.0, style.amount ?: 0.0, 0.001)
        assertEquals("CZK", style.currency)
        assertEquals("2587", style.last4)

        val billa = WalletParser.parse("BILLA DANKT 0005066", "7.68\u00a0€ with Revolut Mastercard ••5583", CaptureSource.GOOGLE_WALLET)
        assertEquals(7.68, billa.amount ?: 0.0, 0.001)
        assertEquals("EUR", billa.currency)
        assertEquals("5583", billa.last4)
    }

    @Test fun parsesRussianAndCzechBankAmountsAndIgnoresYearAsLast4() {
        val ru1 = WalletParser.parse("Райффайзен Онлайн", "Покупка 1 250,50 руб. Пятерочка 29.11.2026", CaptureSource.RAIFFEISEN_RU)
        assertEquals(1250.5, ru1.amount ?: 0.0, 0.001)
        assertEquals("RUB", ru1.currency)
        assertNull(ru1.last4)
        assertTrue(ru1.merchant.contains("Покупка"))

        val ru2 = WalletParser.parse("Перевод по СБП", "Списание 500 ₽", CaptureSource.RAIFFEISEN_RU)
        assertEquals(500.0, ru2.amount ?: 0.0, 0.001)
        assertEquals("RUB", ru2.currency)

        val ru3 = WalletParser.parse("Райффайзен", "Зачисление 15 000 р.", CaptureSource.RAIFFEISEN_RU)
        assertEquals(15000.0, ru3.amount ?: 0.0, 0.001)
        assertEquals("RUB", ru3.currency)

        val cz = WalletParser.parse("Raiffeisenbank", "Příchozí platba +50 000,00 Kč na účet Income", CaptureSource.RAIFFEISEN_CZ)
        assertEquals(50000.0, cz.amount ?: 0.0, 0.001)
        assertEquals("CZK", cz.currency)
        assertNull(cz.last4)
    }

    @Test fun dropsNoiseChannelsOtp3dsDeclinedAndVerificationPrompts() {
        val verify = WalletParser.parse("Google Wallet", "Verify your Mastercard ••0241 for safer purchases", CaptureSource.GOOGLE_WALLET)
        assertTrue(NotificationFilter.shouldDrop(CaptureSource.GOOGLE_WALLET, null, "Google Wallet", "Verify your Mastercard ••0241", verify))

        val revCall = WalletParser.parse("Revolut", "Incoming call", CaptureSource.REVOLUT)
        assertTrue(NotificationFilter.shouldDrop(CaptureSource.REVOLUT, "com.revolut.call.incoming", "Revolut", "Incoming call", revCall))

        val ruOtp = WalletParser.parse("Райффайзен", "Код подтверждения 4829 для оплаты 500 ₽. Никому не сообщайте", CaptureSource.RAIFFEISEN_RU)
        assertTrue(NotificationFilter.shouldDrop(CaptureSource.RAIFFEISEN_RU, "otp_notification_channel", "Райффайзен", "Код подтверждения 4829 для оплаты 500 ₽", ruOtp))
        assertTrue(NotificationFilter.shouldDrop(CaptureSource.RAIFFEISEN_RU, "service_notification_channel_2", "Райффайзен", "Код подтверждения 4829 для оплаты 500 ₽. Никому не сообщайте", ruOtp))

        val cz3ds = WalletParser.parse("Raiffeisenbank", "Potvrďte platbu 1 250 Kč u Alza.cz", CaptureSource.RAIFFEISEN_CZ)
        assertTrue(NotificationFilter.shouldDrop(CaptureSource.RAIFFEISEN_CZ, "fcm_default_channel", "Raiffeisenbank", "Potvrďte platbu 1 250 Kč u Alza.cz", cz3ds))

        val declined = WalletParser.parse("Revolut", "Payment of 250 Kč at Lidl declined", CaptureSource.REVOLUT)
        assertTrue(NotificationFilter.shouldDrop(CaptureSource.REVOLUT, "Revolut", "Revolut", "Payment of 250 Kč at Lidl declined", declined))

        val realRevolut = WalletParser.parse("BILLA", "Paid €7.68 (192.45 Kč) at BILLA", CaptureSource.REVOLUT)
        assertFalse(NotificationFilter.shouldDrop(CaptureSource.REVOLUT, "Revolut", "BILLA", "Paid €7.68 (192.45 Kč) at BILLA", realRevolut))

        val realRu = WalletParser.parse("Райффайзен Онлайн", "Покупка 1 250 ₽ Пятерочка", CaptureSource.RAIFFEISEN_RU)
        assertFalse(NotificationFilter.shouldDrop(CaptureSource.RAIFFEISEN_RU, "service_notification_channel_2", "Райффайзен Онлайн", "Покупка 1 250 ₽ Пятерочка", realRu))
    }

    @Test fun bundlesGoogleWalletEurWithRevolutCzk() {
        val walletCap = Capture(
            id = "c-wallet", title = "BILLA DANKT 0005066", text = "7.68 € with Revolut Mastercard ••5583",
            postedAt = 1_000_000L, merchant = "BILLA DANKT 0005066", amount = 7.68, currency = "EUR",
            last4 = "5583", walletId = revolut.id, categoryId = null, state = "queued", reason = null,
            possibleRepeat = false, source = CaptureSource.GOOGLE_WALLET.id,
            amounts = listOf(Money(7.68, "EUR")),
        )
        val revolutCap = Capture(
            id = "c-rev", title = "BILLA", text = "Paid €7.68 (192.45 Kč) at BILLA",
            postedAt = 1_003_000L, merchant = "BILLA", amount = 192.45, currency = "CZK",
            last4 = null, walletId = null, categoryId = null, state = "queued", reason = null,
            possibleRepeat = false, source = CaptureSource.REVOLUT.id,
            amounts = listOf(Money(7.68, "EUR"), Money(192.45, "CZK")),
        )
        assertTrue(CaptureRules.canBundle(walletCap, revolutCap, snapshot))

        // Even if Revolut only showed CZK without EUR, merchant overlap still bundles them.
        val revolutCzkOnly = revolutCap.copy(text = "Paid 192.45 Kč at BILLA", amounts = listOf(Money(192.45, "CZK")))
        assertTrue(CaptureRules.canBundle(walletCap, revolutCzkOnly, snapshot))

        // Unrelated bank family does not bundle with Revolut Google Wallet tap.
        val rbCz = revolutCap.copy(id = "c-rbcz", source = CaptureSource.RAIFFEISEN_CZ.id)
        assertFalse(CaptureRules.canBundle(walletCap, rbCz, snapshot))

        // Outside the 20s bundle window does not bundle.
        val lateRevolut = revolutCap.copy(postedAt = 1_030_000L)
        assertFalse(CaptureRules.canBundle(walletCap, lateRevolut, snapshot))
    }

    @Test fun bundlesCrossBankTransferWithMatchingAmount() {
        val czOut = Capture(
            id = "c-cz", title = "Raiffeisenbank", text = "Odchozí platba 5 000,00 Kč Revolut",
            postedAt = 2_000_000L, merchant = "Odchozí platba 5 000,00 Kč Revolut", amount = 5000.0, currency = "CZK",
            last4 = null, walletId = null, categoryId = null, state = "queued", reason = null,
            possibleRepeat = false, source = CaptureSource.RAIFFEISEN_CZ.id,
        )
        val revIn = Capture(
            id = "c-rev", title = "Revolut", text = "You added 5,000 Kč",
            postedAt = 2_004_000L, merchant = "You added 5,000 Kč", amount = 5000.0, currency = "CZK",
            last4 = null, walletId = null, categoryId = null, state = "queued", reason = null,
            possibleRepeat = false, source = CaptureSource.REVOLUT.id,
        )
        assertTrue(CaptureRules.canBundle(czOut, revIn, snapshot))

        val differentAmount = revIn.copy(amount = 4999.0, amounts = listOf(Money(4999.0, "CZK")))
        assertFalse(CaptureRules.canBundle(czOut, differentAmount, snapshot))
    }

    @Test fun buildsAccurateHermesPromptsAndParsesStatuses() {
        val walletCap = Capture(
            id = "c-wallet", title = "BILLA DANKT 0005066", text = "7.68 € with Revolut Mastercard ••5583",
            postedAt = 1_000_000L, merchant = "BILLA DANKT 0005066", amount = 7.68, currency = "EUR",
            last4 = "5583", walletId = revolut.id, categoryId = null, state = "queued", reason = null,
            possibleRepeat = false, source = CaptureSource.GOOGLE_WALLET.id,
        )
        val revCap = Capture(
            id = "c-rev", title = "BILLA", text = "Paid €7.68 (192.45 Kč) at BILLA",
            postedAt = 1_003_000L, merchant = "BILLA", amount = 192.45, currency = "CZK",
            last4 = null, walletId = null, categoryId = null, state = "queued", reason = null,
            possibleRepeat = false, source = CaptureSource.REVOLUT.id,
            amounts = listOf(Money(7.68, "EUR"), Money(192.45, "CZK")),
        )
        val bundledPrompt = CaptureRules.hermesPrompt(listOf(walletCap, revCap), snapshot)
        assertTrue(bundledPrompt.contains("Bundled payment/bank notifications (2 sources)"))
        assertTrue(bundledPrompt.contains("card ending 5583"))
        assertTrue(bundledPrompt.contains("\"Revolut\" (cash, CZK, id = w-rev)"))
        assertTrue(bundledPrompt.contains("192.45 Kč"))

        val rbCzCap = Capture(
            id = "c-cz", title = "Raiffeisenbank", text = "Platba 1 200 Kč",
            postedAt = 3_000_000L, merchant = "Platba 1 200 Kč", amount = 1200.0, currency = "CZK",
            last4 = null, walletId = null, categoryId = null, state = "queued", reason = null,
            possibleRepeat = false, source = CaptureSource.RAIFFEISEN_CZ.id,
        )
        val czPrompt = CaptureRules.hermesPrompt(listOf(rbCzCap), snapshot)
        assertTrue(czPrompt.contains("\"Income Vault\""))
        assertTrue(czPrompt.contains("\"Savings\""))
        assertTrue(czPrompt.contains("\"Credit Card\""))

        val rbRuCap = Capture(
            id = "c-ru", title = "Райффайзен Онлайн", text = "Покупка 850 ₽ Кофе",
            postedAt = 4_000_000L, merchant = "Покупка 850 ₽ Кофе", amount = 850.0, currency = "RUB",
            last4 = null, walletId = rouble.id, categoryId = null, state = "queued", reason = null,
            possibleRepeat = false, source = CaptureSource.RAIFFEISEN_RU.id,
        )
        val ruPrompt = CaptureRules.hermesPrompt(listOf(rbRuCap), snapshot)
        assertTrue(ruPrompt.contains("\"Rouble Pool\" (cash, RUB, id = w-rub)"))

        assertEquals("duplicate", CaptureRules.parseStatus("Уже записано.\n::status duplicate"))
        assertEquals("ignored", CaptureRules.parseStatus("Не финансовая операция.\n::status ignored"))
        assertEquals("recorded", CaptureRules.parseStatus("Записал.\n::status recorded"))
        assertTrue(CaptureRules.isSilentStatus("duplicate"))
        assertTrue(CaptureRules.isSilentStatus("ignored"))
        assertFalse(CaptureRules.isSilentStatus("recorded"))
        assertFalse(CaptureRules.isSilentStatus("needs_review"))
    }

    @Test fun includesRecentNeedsReviewContextForDelayedBankPush() {
        val earlierWallet = Capture(
            id = "c-old", title = "BILLA DANKT", text = "7.68 € with Revolut Mastercard ••5583",
            postedAt = 1_000_000L, merchant = "BILLA DANKT", amount = 7.68, currency = "EUR",
            last4 = "5583", walletId = revolut.id, categoryId = null, state = "recorded",
            reason = "BILLA 7.68 EUR: не записал, нужна сумма в CZK", possibleRepeat = false,
            answeredAt = 1_020_000L, source = CaptureSource.GOOGLE_WALLET.id, hermesStatus = "needs_review",
        )
        val delayedRevolut = Capture(
            id = "c-new", title = "BILLA", text = "Paid €7.68 (192.45 Kč) at BILLA",
            postedAt = 1_060_000L, merchant = "BILLA", amount = 192.45, currency = "CZK",
            last4 = null, walletId = null, categoryId = null, state = "queued", reason = null,
            possibleRepeat = false, source = CaptureSource.REVOLUT.id,
            amounts = listOf(Money(7.68, "EUR"), Money(192.45, "CZK")),
        )
        val recent = CaptureRules.recentContext(listOf(delayedRevolut), listOf(earlierWallet, delayedRevolut), snapshot)
        assertEquals(listOf(earlierWallet), recent)
        val prompt = CaptureRules.hermesPrompt(listOf(delayedRevolut), snapshot, recent)
        assertTrue(prompt.contains("Recent captures from this bank"))
        assertTrue(prompt.contains("status=needs_review"))
    }

    @Test fun isolatesReadOnlyDebugCapturesAndFrozenDispatchesFromBundles() {
        val realWallet = Capture(
            id = "c-real", title = "BILLA", text = "7.68 € with Revolut Mastercard ••5583",
            postedAt = 1_000_000L, merchant = "BILLA", amount = 7.68, currency = "EUR",
            last4 = "5583", walletId = revolut.id, categoryId = null, state = "queued", reason = null,
            possibleRepeat = false, source = CaptureSource.GOOGLE_WALLET.id, readOnly = false,
        )
        val debugRevolut = Capture(
            id = "c-dbg", title = "BILLA", text = "Paid €7.68 (192.45 Kč) at BILLA",
            postedAt = 1_002_000L, merchant = "BILLA", amount = 192.45, currency = "CZK",
            last4 = null, walletId = null, categoryId = null, state = "queued", reason = null,
            possibleRepeat = false, source = CaptureSource.REVOLUT.id,
            amounts = listOf(Money(7.68, "EUR"), Money(192.45, "CZK")), readOnly = true,
        )
        // Debug capture must never bundle with a writable real capture.
        assertFalse(CaptureRules.canBundle(realWallet, debugRevolut, snapshot))
        // Two debug captures can bundle together for read-only E2E testing.
        assertTrue(CaptureRules.canBundle(realWallet.copy(readOnly = true), debugRevolut, snapshot))
        // Any readOnly member forces the read-only guard in the Hermes prompt.
        assertTrue(CaptureRules.hermesPrompt(listOf(realWallet, debugRevolut), snapshot).contains("DO NOT CREATE"))

        // Once a capture has been dispatched (frozen for retry), a late-arriving companion must not mutate it.
        val dispatchedWallet = realWallet.copy(dispatchedKey = "moniq-wallet-c-real-abc", dispatchedPrompt = "frozen")
        val realRevolut = debugRevolut.copy(readOnly = false)
        assertFalse(CaptureRules.canBundle(dispatchedWallet, realRevolut, snapshot))
    }

    @Test fun preservesIsoCurrenciesLikeHkdSgdAndUnknownSymbolPayments() {
        val hkd = WalletParser.parse("SHOP", "Paid 100 HKD at SHOP", CaptureSource.REVOLUT)
        assertEquals(100.0, hkd.amount ?: 0.0, 0.001)
        assertEquals("HKD", hkd.currency)
        assertFalse(NotificationFilter.shouldDrop(CaptureSource.REVOLUT, "Revolut", "SHOP", "Paid 100 HKD at SHOP", hkd))

        val sgd = WalletParser.parse("Revolut", "You received 100 SGD", CaptureSource.REVOLUT)
        assertEquals(100.0, sgd.amount ?: 0.0, 0.001)
        assertEquals("SGD", sgd.currency)
        assertFalse(NotificationFilter.shouldDrop(CaptureSource.REVOLUT, "Revolut", "Revolut", "You received 100 SGD", sgd))

        // Unknown non-ISO local symbol with a payment cue or Google Wallet card is still preserved.
        val exoticBank = WalletParser.parse("Revolut", "Paid 100 XYZ at Local Shop", CaptureSource.REVOLUT)
        assertTrue(exoticBank.amounts.isEmpty())
        assertFalse(NotificationFilter.shouldDrop(CaptureSource.REVOLUT, "Revolut", "Revolut", "Paid 100 XYZ at Local Shop", exoticBank))

        val exoticWallet = WalletParser.parse("Local Shop", "100 XYZ with Revolut Mastercard ••5583", CaptureSource.GOOGLE_WALLET)
        assertFalse(NotificationFilter.shouldDrop(CaptureSource.GOOGLE_WALLET, null, "Local Shop", "100 XYZ with Revolut Mastercard ••5583", exoticWallet))
    }
}
