package com.evgarct.moniq.wallet

import android.content.Context
import androidx.work.WorkInfo
import com.evgarct.moniq.BuildConfig
import com.evgarct.moniq.data.Account
import com.evgarct.moniq.data.Snapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Currency
import java.util.Locale
import kotlin.math.abs

data class Money(val amount: Double, val currency: String) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("amount", amount)
        put("currency", currency)
    }

    companion object {
        fun fromJson(o: JSONObject): Money? {
            val amount = o.optDouble("amount", Double.NaN)
            val currency = o.optString("currency").trim()
            return if (!amount.isNaN() && amount > 0 && currency.isNotEmpty()) Money(amount, currency) else null
        }
    }
}

/**
 * Notification sources Moniq listens to.
 *
 * Google Wallet identifies the wallet by card last4; bank apps identify the bank family directly
 * and carry full context (e.g. Revolut's CZK conversion for EUR card taps, transfers, income,
 * credit-card and savings activity that Google Wallet never sees).
 */
enum class CaptureSource(
    val id: String,
    val label: String,
    val packageName: String,
    val bankFamily: String?,
    val homeCurrency: String?,
    val defaultWalletNames: List<String>,
) {
    GOOGLE_WALLET(
        id = "google_wallet",
        label = "Google Wallet",
        packageName = "com.google.android.apps.walletnfcrel",
        bankFamily = null,
        homeCurrency = null,
        defaultWalletNames = emptyList(),
    ),
    REVOLUT(
        id = "revolut",
        label = "Revolut",
        packageName = "com.revolut.revolut",
        bankFamily = "revolut",
        homeCurrency = "CZK",
        defaultWalletNames = listOf("Revolut", "Pro"),
    ),
    RAIFFEISEN_CZ(
        id = "raiffeisen_cz",
        label = "Raiffeisenbank CZ",
        packageName = "cz.rb.app.smartphonebanking",
        bankFamily = "raiffeisen_cz",
        homeCurrency = "CZK",
        defaultWalletNames = listOf("Income Vault", "Savings", "Credit Card"),
    ),
    RAIFFEISEN_RU(
        id = "raiffeisen_ru",
        label = "Raiffeisenbank RU",
        packageName = "ru.raiffeisennews",
        bankFamily = "raiffeisen_ru",
        homeCurrency = "RUB",
        defaultWalletNames = listOf("Rouble Pool"),
    ),
    ;

    val isBankApp: Boolean get() = bankFamily != null

    fun candidateWallets(snapshot: Snapshot?): List<Account> {
        if (snapshot == null || defaultWalletNames.isEmpty()) return emptyList()
        return defaultWalletNames.mapNotNull { target ->
            snapshot.accounts.firstOrNull { it.name.equals(target, ignoreCase = true) }
        }
    }

    companion object {
        val bankSources: List<CaptureSource> = entries.filter { it.isBankApp }

        fun fromId(id: String?): CaptureSource = entries.firstOrNull { it.id == id } ?: GOOGLE_WALLET

        fun fromPackage(packageName: String): CaptureSource? = entries.firstOrNull { it.packageName == packageName }

        fun bankFamilyForWalletName(name: String?): String? {
            if (name.isNullOrBlank()) return null
            return bankSources.firstOrNull { source ->
                source.defaultWalletNames.any { it.equals(name, ignoreCase = true) }
            }?.bankFamily
        }
    }
}

/**
 * A captured payment/bank notification and what became of it.
 *
 * `queued`    passed deterministic checks; waiting for its coalesce window / Hermes turn
 * `recorded`  Hermes answered (`hermesStatus`: recorded, matched, updated, needs_review)
 * `duplicate` Hermes confirmed it was already in the ledger (quiet: logged in chat, no push)
 * `merged`    bundled into another capture's Hermes turn (`bundledWithId`)
 * `failed`    Hermes could not be reached or refused; [reason] says so
 * `ignored`   an unlinked Google Wallet card, or a non-transaction bank notice Hermes ignored
 *
 * When a bundle is first dispatched to Hermes, [dispatchedPrompt], [dispatchedKey], and
 * [dispatchedMemberIds] are frozen and persisted before the network call so retries replay the
 * exact original request and idempotency key rather than mutating the bundle.
 */
data class Capture(
    val id: String,
    val title: String,
    val text: String,
    val postedAt: Long,
    val merchant: String,
    val amount: Double?,
    val currency: String?,
    val last4: String?,
    val walletId: String?,
    val categoryId: String?,
    val state: String,
    val reason: String?,
    val possibleRepeat: Boolean,
    val answeredAt: Long = 0,
    val source: String = CaptureSource.GOOGLE_WALLET.id,
    val channelId: String? = null,
    val amounts: List<Money> = if (amount != null && currency != null) listOf(Money(amount, currency)) else emptyList(),
    val hermesStatus: String? = null,
    val bundledWithId: String? = null,
    val bundleSources: List<String> = emptyList(),
    val readyAt: Long = 0,
    val attempts: Int = 0,
    val readOnly: Boolean = false,
    val dispatchedPrompt: String? = null,
    val dispatchedKey: String? = null,
    val dispatchedMemberIds: List<String> = emptyList(),
) {
    private val zoned get() = Instant.ofEpochMilli(postedAt).atZone(ZoneId.systemDefault())
    val date: String get() = zoned.toLocalDate().toString()
    val localTime: String get() = zoned.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
    val captureSource: CaptureSource get() = CaptureSource.fromId(source)
    val isDispatched: Boolean get() = dispatchedKey != null

    val sourceLabel: String
        get() {
            val sources = (listOf(source) + bundleSources).distinct().map { CaptureSource.fromId(it).label }
            return sources.joinToString(" + ")
        }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("title", title); put("text", text); put("postedAt", postedAt)
        put("merchant", merchant); put("amount", amount ?: JSONObject.NULL); put("currency", currency ?: JSONObject.NULL)
        put("last4", last4 ?: JSONObject.NULL); put("walletId", walletId ?: JSONObject.NULL)
        put("categoryId", categoryId ?: JSONObject.NULL); put("state", state)
        put("reason", reason ?: JSONObject.NULL); put("possibleRepeat", possibleRepeat); put("answeredAt", answeredAt)
        put("source", source); put("channelId", channelId ?: JSONObject.NULL)
        put("amounts", JSONArray(amounts.map { it.toJson() }))
        put("hermesStatus", hermesStatus ?: JSONObject.NULL)
        put("bundledWithId", bundledWithId ?: JSONObject.NULL)
        put("bundleSources", JSONArray(bundleSources))
        put("readyAt", readyAt)
        put("attempts", attempts)
        put("readOnly", readOnly)
        put("dispatchedPrompt", dispatchedPrompt ?: JSONObject.NULL)
        put("dispatchedKey", dispatchedKey ?: JSONObject.NULL)
        put("dispatchedMemberIds", JSONArray(dispatchedMemberIds))
    }

    companion object {
        fun fromJson(o: JSONObject): Capture {
            fun s(key: String) = if (o.isNull(key)) null else o.optString(key).takeIf { it.isNotEmpty() }
            fun strList(key: String): List<String> {
                val arr = o.optJSONArray(key) ?: return emptyList()
                return (0 until arr.length()).mapNotNull { i -> arr.optString(i).takeIf { it.isNotEmpty() } }
            }
            val amount = if (o.isNull("amount")) null else o.optDouble("amount")
            val currency = s("currency")
            val amountsArr = o.optJSONArray("amounts")
            val parsedAmounts = if (amountsArr != null) {
                (0 until amountsArr.length()).mapNotNull { i -> amountsArr.optJSONObject(i)?.let(Money::fromJson) }
            } else if (amount != null && currency != null) {
                listOf(Money(amount, currency))
            } else {
                emptyList()
            }
            return Capture(
                id = o.getString("id"), title = o.optString("title"), text = o.optString("text"), postedAt = o.optLong("postedAt"),
                merchant = o.optString("merchant"), amount = amount, currency = currency,
                last4 = s("last4"), walletId = s("walletId"), categoryId = s("categoryId"),
                state = o.optString("state", "ignored"), reason = s("reason"), possibleRepeat = o.optBoolean("possibleRepeat", false),
                answeredAt = o.optLong("answeredAt", 0),
                source = s("source") ?: CaptureSource.GOOGLE_WALLET.id,
                channelId = s("channelId"),
                amounts = parsedAmounts,
                hermesStatus = s("hermesStatus"),
                bundledWithId = s("bundledWithId"),
                bundleSources = strList("bundleSources"),
                readyAt = o.optLong("readyAt", 0),
                attempts = o.optInt("attempts", 0),
                readOnly = o.optBoolean("readOnly", false),
                dispatchedPrompt = s("dispatchedPrompt"),
                dispatchedKey = s("dispatchedKey"),
                dispatchedMemberIds = strList("dispatchedMemberIds"),
            )
        }
    }
}

/** Captures and card-to-wallet rules, persisted in app-private storage. */
class CaptureStore(private val context: Context) {
    private val file = File(context.filesDir, "wallet-captures.json")
    private val prefs = context.getSharedPreferences("wallet-cards", Context.MODE_PRIVATE)
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<Capture>> = _items

    private fun load(): List<Capture> = runCatching {
        val array = JSONArray(file.readText())
        (0 until array.length()).map { Capture.fromJson(array.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    @Synchronized
    private fun persist(list: List<Capture>) {
        val trimmed = list.sortedByDescending { it.postedAt }.take(150)
        _items.value = trimmed
        runCatching { file.writeText(JSONArray(trimmed.map { it.toJson() }).toString()) }
    }

    @Synchronized
    fun find(id: String): Capture? = _items.value.firstOrNull { it.id == id }

    /** Queued primary captures eligible for dispatch (already-dispatched retries come first; frozen companions are excluded). */
    @Synchronized
    fun queued(): List<Capture> = _items.value
        .filter { it.state == "queued" && it.bundledWithId == null }
        .sortedWith(compareByDescending<Capture> { it.isDispatched }.thenBy { it.readyAt }.thenBy { it.postedAt })

    /** Returns false when this exact notification is already known. */
    @Synchronized
    fun insert(capture: Capture): Boolean {
        if (_items.value.any { it.id == capture.id }) return false
        persist(_items.value + capture)
        return true
    }

    @Synchronized
    fun update(id: String, change: (Capture) -> Capture) {
        persist(_items.value.map { if (it.id == id) change(it) else it })
    }

    @Synchronized
    fun updateMany(ids: Set<String>, change: (Capture) -> Capture) {
        persist(_items.value.map { if (it.id in ids) change(it) else it })
    }

    // ── Cards ────────────────────────────────────────────────────────────────────────────────

    fun cards(): Map<String, String> = prefs.all.filterKeys { it.matches(Regex("\\d{4}")) }.mapValues { it.value.toString() }

    fun walletForCard(last4: String?): String? = last4?.let { prefs.getString(it, null) }

    fun rememberCard(last4: String, walletId: String) {
        val seeded = prefs.getStringSet(KEY_SEEDED_CARDS, null)?.toMutableSet() ?: mutableSetOf()
        seeded.add(last4)
        prefs.edit().putString(last4, walletId).putStringSet(KEY_SEEDED_CARDS, seeded).apply()
    }

    fun forgetCard(last4: String) {
        val seeded = prefs.getStringSet(KEY_SEEDED_CARDS, null)?.toMutableSet() ?: mutableSetOf()
        seeded.add(last4)
        prefs.edit().remove(last4).putStringSet(KEY_SEEDED_CARDS, seeded).apply()
    }

    /**
     * Turn configured "last4:Wallet name" pairs into rules, matching by wallet name.
     * Tracked per-card so newly configured cards seed on upgrades without restoring forgotten cards.
     */
    fun seedCards(snapshot: Snapshot) {
        val seeded = prefs.getStringSet(KEY_SEEDED_CARDS, null)?.toMutableSet() ?: cards().keys.toMutableSet()
        var changed = false
        val editor = prefs.edit()
        for (pair in BuildConfig.WALLET_CARDS.split(',')) {
            val last4 = pair.substringBefore(':').trim()
            val name = pair.substringAfter(':', "").trim()
            if (!last4.matches(Regex("\\d{4}")) || name.isEmpty()) continue
            if (last4 in seeded) continue
            val wallet = snapshot.accounts.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: continue
            if (!prefs.contains(last4)) editor.putString(last4, wallet.id)
            seeded.add(last4)
            changed = true
        }
        if (changed || !prefs.contains(KEY_SEEDED_CARDS)) {
            editor.putBoolean("seeded", true).putStringSet(KEY_SEEDED_CARDS, seeded).apply()
        }
    }

    private companion object {
        const val KEY_SEEDED_CARDS = "seeded_cards"
    }
}

object WalletParser {
    data class Parsed(
        val merchant: String,
        val amount: Double?,
        val currency: String?,
        val last4: String?,
        val amounts: List<Money> = if (amount != null && currency != null) listOf(Money(amount, currency)) else emptyList(),
    )

    private const val SPACES = "\\s\\u00a0\\u202f"
    private const val SYMBOL_CODES = "Kč|€|\\$|₽|£|zł|Ft|¥|₺|฿|руб(?:л(?:ей|я|ь))?\\.?|р\\."
    private val ISO_CURRENCY_CODES: Set<String> by lazy {
        Currency.getAvailableCurrencies().map { it.currencyCode.uppercase(Locale.ROOT) }.toSet()
    }
    private val SUFFIX = Regex(
        "(?<![\\d.,])(\\d[\\d$SPACES.,]*\\d|\\d)[$SPACES]*($SYMBOL_CODES|[A-Z]{3})(?![\\p{L}])",
        setOf(RegexOption.IGNORE_CASE),
    )
    private val PREFIX = Regex(
        "(?<![\\p{L}])($SYMBOL_CODES|[A-Z]{3})[$SPACES]*(\\d[\\d$SPACES.,]*\\d|\\d)(?![\\d.,])",
        setOf(RegexOption.IGNORE_CASE),
    )
    private val EXPLICIT_LAST4 = Regex(
        "(?:[•*]{2,4}|(?:card|kart[aěuy]?|карт[аеуы]?|mastercard|visa|style)[^\\d\\n]{0,12})(\\d{4})(?!\\d)",
        RegexOption.IGNORE_CASE,
    )
    private val LAST4 = Regex("(?<![\\d.,])(\\d{4})(?![\\d.,])")

    private val GENERIC_TITLES = setOf(
        "revolut", "revolut pro", "raiffeisenbank", "raiffeisen", "raiffeisenbank cz",
        "райффайзен", "райффайзенбанк", "райффайзен онлайн", "raiffeisen online",
        "google wallet", "wallet",
    )

    private val STOP_TOKENS = setOf(
        "paid", "spent", "payment", "purchase", "card", "with", "from", "your", "account", "transfer",
        "received", "sent", "added", "revolut", "pro", "raiffeisen", "raiffeisenbank", "mastercard",
        "visa", "style", "platba", "kartou", "ucet", "uctu", "odchozi", "prichozi", "prevod", "castka",
        "оплата", "покупка", "перевод", "списание", "зачисление", "пополнение", "карта", "карты", "счет",
        "счета", "сбп", "czk", "eur", "usd", "rub", "gbp", "pln", "chf", "dekuje", "nakup", "dankt",
    )

    fun currencyCode(raw: String): String? {
        val clean = raw.lowercase(Locale.ROOT).trimEnd('.')
        return when {
            clean == "kč" || clean == "czk" -> "CZK"
            clean == "€" || clean == "eur" -> "EUR"
            clean == "$" || clean == "usd" -> "USD"
            clean == "₽" || clean == "rub" || clean == "р" || clean.startsWith("руб") -> "RUB"
            clean == "£" || clean == "gbp" -> "GBP"
            clean == "zł" || clean == "pln" -> "PLN"
            clean == "ft" || clean == "huf" -> "HUF"
            clean == "¥" || clean == "jpy" -> "JPY"
            clean == "₺" || clean == "try" -> "TRY"
            clean == "฿" || clean == "thb" -> "THB"
            raw.length == 3 && raw.all { it in 'A'..'Z' } && raw in ISO_CURRENCY_CODES -> raw
            else -> null
        }
    }

    /** `1 234,50`, `1,234.50` and `235` all mean what a person reads; anything else is rejected. */
    fun parseNumber(raw: String): Double? {
        val compact = raw.replace(Regex("[$SPACES]"), "")
        val decimalAt = maxOf(compact.lastIndexOf(','), compact.lastIndexOf('.'))
        val normalized = if (decimalAt >= 0 && compact.length - decimalAt - 1 in 1..2) {
            compact.substring(0, decimalAt).replace(",", "").replace(".", "") + "." + compact.substring(decimalAt + 1)
        } else {
            compact.replace(",", "").replace(".", "")
        }
        return normalized.toDoubleOrNull()?.takeIf { it > 0 && it < 100_000_000 }
    }

    private data class AmountHit(val money: Money, val range: IntRange)

    private fun findAmounts(body: String): List<AmountHit> {
        val hits = ArrayList<AmountHit>()
        fun overlaps(range: IntRange) = hits.any { it.range.first <= range.last && range.first <= it.range.last }

        val candidates = ArrayList<Triple<IntRange, String, String>>()
        for (m in SUFFIX.findAll(body)) candidates += Triple(m.range, m.groupValues[1], m.groupValues[2])
        for (m in PREFIX.findAll(body)) candidates += Triple(m.range, m.groupValues[2], m.groupValues[1])
        candidates.sortBy { it.first.first }

        for ((range, rawNum, rawCur) in candidates) {
            if (overlaps(range)) continue
            val code = currencyCode(rawCur) ?: continue
            val value = parseNumber(rawNum) ?: continue
            hits += AmountHit(Money(value, code), range)
        }
        return hits
    }

    fun pickPrimaryAmount(amounts: List<Money>, preferredCurrency: String?): Money? {
        if (amounts.isEmpty()) return null
        if (preferredCurrency != null) {
            amounts.firstOrNull { it.currency.equals(preferredCurrency, ignoreCase = true) }?.let { return it }
        }
        return amounts.first()
    }

    /**
     * What the app itself needs from a notification: amounts (including multi-currency pairs like
     * Revolut's EUR + CZK and any ISO-4217 code), any card last4, and a display label. Hermes
     * reads the raw text and decides everything else.
     */
    fun parse(title: String, text: String, source: CaptureSource = CaptureSource.GOOGLE_WALLET): Parsed {
        // The amount usually lives in the text; search text first, then title.
        val body = "$text\n$title"
        val hits = findAmounts(body)
        val amounts = hits.map { it.money }.distinctBy { "${it.currency}:${"%.2f".format(Locale.US, it.amount)}" }
        val primary = pickPrimaryAmount(amounts, source.homeCurrency)
        val amountRanges = hits.map { it.range }

        val explicitLast4 = EXPLICIT_LAST4.find(body)?.groupValues?.get(1)
        val fallbackLast4 = if (source == CaptureSource.GOOGLE_WALLET) {
            LAST4.findAll(text).firstOrNull { match ->
                val value = match.groupValues[1]
                val notAmount = amountRanges.none { match.range.first in it }
                val notYear = value.toIntOrNull()?.let { it !in 2020..2039 } ?: true
                notAmount && notYear
            }?.groupValues?.get(1)
        } else {
            null
        }
        val last4 = explicitLast4 ?: fallbackLast4

        val cleanTitle = title.trim().replace(Regex("\\s+"), " ")
        val cleanText = text.trim().replace(Regex("\\s+"), " ")
        val merchant = when {
            cleanTitle.isNotEmpty() && cleanTitle.lowercase(Locale.ROOT) !in GENERIC_TITLES -> cleanTitle
            cleanText.isNotEmpty() -> cleanText.take(64)
            else -> cleanTitle
        }

        return Parsed(
            merchant = merchant,
            amount = primary?.amount,
            currency = primary?.currency,
            last4 = last4,
            amounts = amounts,
        )
    }

    /** Stable key for "the same shop": case, accents and a trailing branch number do not matter. */
    fun merchantKey(name: String): String = Normalizer.normalize(name, Normalizer.Form.NFKD)
        .replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT).replace(Regex("\\s+\\d+\\s*$"), "").replace(Regex("\\s+"), " ").trim()

    /** Significant merchant tokens for cross-source matching (e.g. "BILLA DANKT 0005066" ↔ "Paid €7.68 at BILLA"). */
    fun merchantTokens(text: String): Set<String> = Normalizer.normalize(text, Normalizer.Form.NFKD)
        .replace(Regex("\\p{M}+"), "")
        .lowercase(Locale.ROOT)
        .split(Regex("[^\\p{L}\\d]+"))
        .filter { it.length >= 3 && !it.all(Char::isDigit) && it !in STOP_TOKENS }
        .toSet()

    fun captureId(postedAt: Long, title: String, text: String, source: CaptureSource = CaptureSource.GOOGLE_WALLET): String {
        val raw = if (source == CaptureSource.GOOGLE_WALLET) {
            "$postedAt|$title|$text"
        } else {
            "${source.id}|$postedAt|$title|$text"
        }
        val hash = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
        // Shape the digest as a v5 UUID: it doubles as the idempotency key of a manual record.
        hash[6] = ((hash[6].toInt() and 0x0f) or 0x50).toByte()
        hash[8] = ((hash[8].toInt() and 0x3f) or 0x80).toByte()
        val hex = hash.take(16).joinToString("") { "%02x".format(it) }
        return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20, 32)}"
    }
}

/**
 * Deterministic pre-filter that drops non-transaction notifications (calls, OTP/3DS confirmation
 * codes, marketing, declined attempts, verification prompts) before they touch storage or Hermes.
 */
object NotificationFilter {
    private val AUTH_OR_OTP = Regex(
        listOf(
            "confirm\\s+(?:this\\s+|your\\s+)?(?:payment|transaction|login|sign[- ]?in|transfer)",
            "approve\\s+(?:this\\s+|your\\s+)?(?:payment|transaction|login|transfer)",
            "authori[sz]e\\s+(?:this\\s+|your\\s+)?(?:payment|transaction)",
            "tap\\s+to\\s+(?:confirm|approve)",
            "did\\s+you\\s+make\\s+this",
            "verify\\s+your\\s+(?:card|mastercard|visa|identity|account|login)",
            "(?:verification|security|one[- ]?time)\\s+(?:code|password)",
            "3-?d\\s*secure",
            "potvr[dď]te\\s+(?:platbu|p[řr]ihl[áa][šs]en[íi]|transakci|operaci)",
            "potvrzen[íi]\\s+(?:platby|p[řr]ihl[áa][šs]en[íi]|transakce)",
            "autorizac[ei]\\s+(?:platby|p[řr]ihl[áa][šs]en[íi])",
            "schvalte\\s+(?:platbu|operaci)",
            "(?:ov[ěe][řr]ovac[íi]|jednor[áa]zov[ýy])\\s+k[óo]d",
            "код\\s+(?:подтверждения|для\\s+(?:входа|подтверждения|оплаты))",
            "никому\\s+не\\s+сообщайте",
            "подтвердите\\s+(?:плат[её]ж|операцию|вход|перевод|покупку)",
            "одноразовый\\s+код",
            "введите\\s+код",
        ).joinToString("|"),
        RegexOption.IGNORE_CASE,
    )

    private val DECLINED = Regex(
        listOf(
            "\\bdeclined\\b",
            "payment\\s+failed",
            "insufficient\\s+funds",
            "not\\s+enough\\s+(?:money|funds)",
            "card\\s+(?:is\\s+)?(?:frozen|blocked)",
            "platba\\s+(?:byla\\s+)?zam[íi]tnuta",
            "\\bzam[íi]tnut[ao]\\b",
            "nedostatek\\s+(?:prost[řr]edk[ůu]|financ[íi])",
            "ne[úu]sp[ěe][šs]n[áý]\\s+platba",
            "отклон[её]н",
            "недостаточно\\s+средств",
            "отказ\\s+в\\s+операции",
            "ошибка\\s+оплаты",
            "не\\s+удалось\\s+(?:оплатить|выполнить)",
        ).joinToString("|"),
        RegexOption.IGNORE_CASE,
    )

    /** Fallback cues when a bank notification uses a rare local currency symbol not recognized by WalletParser. */
    private val TRANSACTION_CUE_WITH_NUMBER = Regex(
        "(?:paid|spent|payment|purchase|received|sent|refund|charged|debited|credited|transfer|added|platba|p[řr][íi]choz[íi]|odchoz[íi]|p[řr]evod|покупка|оплата|списание|зачисление|перевод|пополнение|возврат)",
        RegexOption.IGNORE_CASE,
    )
    private val ANY_NUMBER = Regex("(?<!\\d)\\d+(?:[.,]\\d{1,2})?(?!\\d)")

    fun isNoiseChannel(source: CaptureSource, channelId: String?): Boolean {
        val ch = channelId?.lowercase(Locale.ROOT).orEmpty()
        if (ch.isEmpty()) return false
        return when (source) {
            CaptureSource.GOOGLE_WALLET -> ch.contains("offers") || ch.contains("rewards") || ch.contains("geofence") || ch.contains("promo")
            CaptureSource.REVOLUT -> ch.startsWith("com.revolut.call") || ch.contains("marketing") || ch.contains("promo")
            CaptureSource.RAIFFEISEN_RU -> ch.contains("otp") || ch.contains("marketing") || ch.contains("promo")
            CaptureSource.RAIFFEISEN_CZ -> ch.contains("otp") || ch.contains("auth") || ch.contains("marketing") || ch.contains("promo")
        }
    }

    fun shouldDrop(source: CaptureSource, channelId: String?, title: String, text: String, parsed: WalletParser.Parsed): Boolean {
        if (isNoiseChannel(source, channelId)) return true
        val combined = "$title\n$text"
        if (AUTH_OR_OTP.containsMatchIn(combined)) return true
        if (DECLINED.containsMatchIn(combined)) return true
        if (parsed.amounts.isNotEmpty()) return false
        // Preserve Google Wallet card notifications even if an exotic currency symbol wasn't parsed locally.
        if (source == CaptureSource.GOOGLE_WALLET && parsed.last4 != null && ANY_NUMBER.containsMatchIn(text)) return false
        // Preserve bank notifications that explicitly describe a financial movement with a number.
        if (source.isBankApp && TRANSACTION_CUE_WITH_NUMBER.containsMatchIn(combined) && ANY_NUMBER.containsMatchIn(combined)) return false
        return true
    }
}

/**
 * The deterministic gates in front of Hermes:
 *   1. Google Wallet requires a card linked to a Moniq wallet; bank apps map directly to their wallets
 *   2. Exact repeats of a notification are dropped by id
 *   3. Related notifications from Google Wallet + its bank (or two banks on a transfer) arriving
 *      within 20s are bundled into ONE Hermes turn to share context (e.g. Revolut EUR->CZK) and
 *      prevent duplicate writes. Read-only debug captures and already-dispatched bundles are
 *      strictly isolated from fresh captures.
 *   4. Late repeats within 120s (same source, or paired source already recorded in the same currency)
 *      are handed over read-only
 */
object CaptureRules {
    const val RELATED_WINDOW_MS = 120_000L
    const val BUNDLE_WINDOW_MS = 20_000L
    const val COALESCE_DELAY_MS = 10_000L
    const val FOREIGN_WALLET_DELAY_MS = 15_000L
    const val PAIRED_DELAY_MS = 3_000L
    const val RECENT_CONTEXT_WINDOW_MS = 15 * 60_000L

    private val RECORDED_STATUSES = setOf("recorded", "matched", "updated")
    private val SILENT_STATUSES = setOf("duplicate", "ignored")

    fun isSilentStatus(status: String?): Boolean = status?.lowercase(Locale.ROOT) in SILENT_STATUSES

    /** Tell the owner once a payment has waited this long; shorter gaps heal on their own. */
    const val UNREACHABLE_WARN_MS = 5 * 60_000L

    /** Keep trying an unreachable Hermes for a week before a payment is reported as not recorded. */
    const val UNREACHABLE_GIVE_UP_MS = 7 * 24 * 60 * 60_000L

    fun shouldWarnUnreachable(postedAt: Long, now: Long): Boolean = now - postedAt >= UNREACHABLE_WARN_MS

    fun unreachableTooLong(postedAt: Long, now: Long): Boolean = now - postedAt >= UNREACHABLE_GIVE_UP_MS

    /** The drain queue may be restarted unless one of its workers is in the middle of a Hermes turn. */
    fun canRestartDrain(states: List<WorkInfo.State>): Boolean = WorkInfo.State.RUNNING !in states

    fun bankFamilyOf(capture: Capture, snapshot: Snapshot?): String? {
        capture.captureSource.bankFamily?.let { return it }
        val walletName = snapshot?.account(capture.walletId)?.name
        return CaptureSource.bankFamilyForWalletName(walletName)
    }

    fun sharesAmount(a: Capture, b: Capture): Boolean {
        val listA = a.amounts.ifEmpty { if (a.amount != null && a.currency != null) listOf(Money(a.amount, a.currency)) else emptyList() }
        val listB = b.amounts.ifEmpty { if (b.amount != null && b.currency != null) listOf(Money(b.amount, b.currency)) else emptyList() }
        return listA.any { ma -> listB.any { mb -> ma.currency.equals(mb.currency, ignoreCase = true) && abs(ma.amount - mb.amount) < 0.005 } }
    }

    fun sharesMerchant(a: Capture, b: Capture): Boolean {
        val keyA = WalletParser.merchantKey(a.merchant)
        val keyB = WalletParser.merchantKey(b.merchant)
        if (keyA.isNotEmpty() && keyB.isNotEmpty() && (keyA == keyB || keyA.contains(keyB) || keyB.contains(keyA))) return true
        val tokensA = WalletParser.merchantTokens("${a.title} ${a.text}")
        val tokensB = WalletParser.merchantTokens("${b.title} ${b.text}")
        return tokensA.isNotEmpty() && tokensB.isNotEmpty() && tokensA.any { it in tokensB }
    }

    fun canBundle(a: Capture, b: Capture, snapshot: Snapshot?): Boolean {
        if (a.id == b.id || a.state != "queued" || b.state != "queued") return false
        // Never mutate an already-dispatched retry bundle, and never mix read-only debug tests with real captures.
        if (a.isDispatched || b.isDispatched || a.bundledWithId != null || b.bundledWithId != null) return false
        if (a.readOnly != b.readOnly) return false
        if (a.source == b.source) return false
        if (abs(a.postedAt - b.postedAt) > BUNDLE_WINDOW_MS) return false

        val srcA = a.captureSource
        val srcB = b.captureSource
        // Case 1: Google Wallet + the bank app that owns that card's wallet.
        if (srcA == CaptureSource.GOOGLE_WALLET || srcB == CaptureSource.GOOGLE_WALLET) {
            val famA = bankFamilyOf(a, snapshot) ?: return false
            val famB = bankFamilyOf(b, snapshot) ?: return false
            if (famA != famB) return false
            return sharesAmount(a, b) || sharesMerchant(a, b)
        }
        // Case 2: Two different bank apps reporting both sides of an own-wallet transfer (e.g. CZ Raiff -> Revolut).
        return sharesAmount(a, b)
    }

    fun decide(
        parsed: WalletParser.Parsed,
        id: String,
        title: String,
        text: String,
        postedAt: Long,
        snapshot: Snapshot?,
        store: CaptureStore,
        source: CaptureSource = CaptureSource.GOOGLE_WALLET,
        channelId: String? = null,
        now: Long = System.currentTimeMillis(),
        readOnly: Boolean = false,
    ): Capture {
        val candidates = source.candidateWallets(snapshot)
        val cardWallet = snapshot?.account(store.walletForCard(parsed.last4))
        val pinnedWallet: Account? = when {
            source == CaptureSource.GOOGLE_WALLET -> cardWallet
            cardWallet != null && (candidates.isEmpty() || candidates.any { it.id == cardWallet.id }) -> cardWallet
            candidates.size == 1 -> candidates.first()
            else -> null
        }

        val foreignWalletTap = source == CaptureSource.GOOGLE_WALLET &&
            pinnedWallet != null &&
            parsed.currency != null &&
            !parsed.currency.equals(pinnedWallet.currency, ignoreCase = true)
        val delayMs = if (foreignWalletTap) FOREIGN_WALLET_DELAY_MS else COALESCE_DELAY_MS

        val base = Capture(
            id = id,
            title = title,
            text = text,
            postedAt = postedAt,
            merchant = parsed.merchant,
            amount = parsed.amount,
            currency = parsed.currency,
            last4 = parsed.last4,
            walletId = pinnedWallet?.id,
            categoryId = null,
            state = "queued",
            reason = null,
            possibleRepeat = false,
            source = source.id,
            channelId = channelId,
            amounts = parsed.amounts,
            readyAt = now + delayMs,
            readOnly = readOnly,
        )

        if (source == CaptureSource.GOOGLE_WALLET && pinnedWallet == null) {
            return base.copy(
                state = "ignored",
                readyAt = 0,
                reason = if (parsed.last4 != null) "Card ••${parsed.last4} is not linked to a wallet" else "No card in the notification",
            )
        }

        val family = bankFamilyOf(base, snapshot)
        val amount = parsed.amount
        val related = amount != null && store.items.value.any { other ->
            if (other.id == id || other.state == "ignored" || other.state == "failed" || other.state == "merged") return@any false
            if (other.readOnly != readOnly) return@any false
            if (other.hermesStatus == "needs_review") return@any false
            if (abs(other.postedAt - postedAt) > RELATED_WINDOW_MS) return@any false

            if (other.source == source.id) {
                // Same-source repeat within 120s (e.g. Google Wallet posted twice for one tap).
                other.last4 == parsed.last4 &&
                    other.currency == parsed.currency &&
                    other.amount != null &&
                    abs(other.amount - amount) < 0.005 &&
                    WalletParser.merchantKey(other.merchant) == WalletParser.merchantKey(parsed.merchant)
            } else {
                // Cross-source late repeat (e.g. bank push arrived 45s after Google Wallet already recorded the same CZK amount).
                // Never flag when the earlier capture is still queued (they should bundle instead) or lacked home-currency conversion.
                other.state != "queued" &&
                    other.hermesStatus in RECORDED_STATUSES &&
                    family != null &&
                    family == bankFamilyOf(other, snapshot) &&
                    other.currency == parsed.currency &&
                    other.amount != null &&
                    abs(other.amount - amount) < 0.005 &&
                    sharesMerchant(other, base)
            }
        }
        return base.copy(possibleRepeat = related)
    }

    /** Recent completed captures from the same bank family(ies), to give Hermes continuity across delayed notifications. */
    fun recentContext(bundle: List<Capture>, allCaptures: List<Capture>, snapshot: Snapshot?): List<Capture> {
        val bundleIds = bundle.map { it.id }.toSet()
        val bundleReadOnly = bundle.any { it.readOnly }
        val families = bundle.mapNotNull { bankFamilyOf(it, snapshot) }.toSet()
        val maxPosted = bundle.maxOf { it.postedAt }
        return allCaptures
            .asSequence()
            .filter { other ->
                other.id !in bundleIds &&
                    other.readOnly == bundleReadOnly &&
                    other.answeredAt > 0 &&
                    other.state != "merged" &&
                    other.hermesStatus != "ignored" &&
                    maxPosted - other.postedAt in 0..RECENT_CONTEXT_WINDOW_MS &&
                    (families.isEmpty() || bankFamilyOf(other, snapshot) in families)
            }
            .sortedBy { it.postedAt }
            .take(4)
            .toList()
    }

    /** The turn Hermes receives: one or more bundled notifications plus deterministic wallet rules. */
    fun hermesPrompt(bundle: List<Capture>, snapshot: Snapshot?, recent: List<Capture> = emptyList()): String {
        val ordered = bundle.sortedBy { it.postedAt }
        val primary = ordered.first()
        val tz = ZoneId.systemDefault().id

        val header = if (ordered.size == 1) {
            "${primary.captureSource.label} notification captured by the Moniq Android app at ${primary.localTime} ($tz)."
        } else {
            "Bundled payment/bank notifications (${ordered.size} sources) captured by the Moniq Android app ($tz) — treat them as related context for the same event or transfer:"
        }

        val notificationsBlock = ordered.mapIndexed { idx, cap ->
            buildString {
                if (ordered.size > 1) append("[${idx + 1}] ${cap.captureSource.label} at ${cap.localTime}\n")
                append("Title: ${cap.title.ifBlank { "(none)" }}\n")
                append("Text: ${cap.text.ifBlank { "(none)" }}")
                if (cap.amounts.size > 1) {
                    val formatted = cap.amounts.joinToString(", ") { "${it.amount} ${it.currency}" }
                    append("\nParsed amounts: $formatted")
                }
            }
        }.joinToString("\n\n")

        val pinnedWallets = ordered.mapNotNull { cap ->
            val wallet = snapshot?.account(cap.walletId) ?: return@mapNotNull null
            cap to wallet
        }
        val bankCandidates = ordered
            .filter { it.captureSource.isBankApp }
            .flatMap { it.captureSource.candidateWallets(snapshot) }
            .distinctBy { it.id }

        val walletLine = buildString {
            when {
                // Single wallet pinned by card last4, manual choice, or single-wallet bank (e.g. Rouble Pool).
                pinnedWallets.map { it.second.id }.distinct().size == 1 && ordered.none { it.captureSource.isBankApp && bankFamilyOf(it, snapshot) != bankFamilyOf(pinnedWallets.first().first, snapshot) } -> {
                    val (cap, wallet) = pinnedWallets.first()
                    append("Deterministic wallet check passed in the app: ")
                    append(
                        when {
                            cap.last4 != null -> "card ending ${cap.last4}. "
                            cap.captureSource == CaptureSource.RAIFFEISEN_RU -> "Russian Raiffeisenbank maps to this single wallet. "
                            else -> "wallet was pinned by the app/user. "
                        },
                    )
                    append("Primary wallet is \"${wallet.name}\" (${wallet.type}, ${wallet.currency}, id = ${wallet.id}). ")
                    append("Use it as source_account_id for expenses/outgoing transfers/debt payments, or destination_account_id for income/refunds.")
                }
                // Cross-bank bundle (e.g. Raiffeisenbank CZ + Revolut transfer/top-up).
                ordered.mapNotNull { bankFamilyOf(it, snapshot) }.distinct().size > 1 -> {
                    val allAllowed = (pinnedWallets.map { it.second } + bankCandidates).distinctBy { it.id }
                    val list = allAllowed.joinToString("; ") { "\"${it.name}\" (${it.type}, ${it.currency}, id = ${it.id})" }
                    append("Multiple banks notified within seconds — this may be a transfer between own wallets. ")
                    if (list.isNotEmpty()) append("Allowed wallets from these sources: $list.")
                }
                // Multi-wallet bank app (Revolut: Revolut / Pro; Raiffeisenbank CZ: Income Vault / Savings / Credit Card).
                bankCandidates.isNotEmpty() -> {
                    val list = bankCandidates.joinToString("; ") { "\"${it.name}\" (${it.type}, ${it.currency}, id = ${it.id})" }
                    append("Bank source ${ordered.first { it.captureSource.isBankApp }.captureSource.label} maps ONLY to these Moniq wallets: $list. ")
                    append("Choose the exact wallet from notification cues (account/card/Pro/Savings/Credit Card), or report needs_review if genuinely ambiguous.")
                }
                else -> {
                    append("Resolve the wallet from moniq_get_finance_context according to the notification source.")
                }
            }
            if (ordered.any { it.readOnly } || ordered.all { it.possibleRepeat }) {
                append(
                    "\nPOSSIBLE DUPLICATE / READ-ONLY: an equivalent event within 120 seconds has already been " +
                        "dispatched or recorded (or this is a read-only debug test). DO NOT CREATE or update any transaction in this run, " +
                        "even if the ledger is still empty. Read-only reconciliation only. If the matching paid entry exists, report already recorded " +
                        "with ::status duplicate. Otherwise report that the earlier notification is processing; do not retry the write.",
                )
            }
        }

        val manualCategory = ordered.firstNotNullOfOrNull { cap ->
            cap.categoryId?.let { cid -> snapshot?.category(cid)?.let { cid to it.name } }
        }
        val categoryLine = if (manualCategory != null) {
            "The user already chose the category by hand: \"${manualCategory.second}\", category_id = ${manualCategory.first}. Use it as is."
        } else {
            "No category was chosen: pick the best selectable category from moniq_get_finance_context (when applicable for expense/income)."
        }

        val recentBlock = if (recent.isNotEmpty()) {
            val lines = recent.joinToString("\n") { r ->
                val status = r.hermesStatus ?: r.state
                "- [${r.localTime}] ${r.sourceLabel}: ${r.title} | ${r.text} -> status=$status (${r.reason?.take(140).orEmpty()})"
            }
            "\n\nRecent captures from this bank (last 15 min, context only):\n$lines"
        } else {
            ""
        }

        return "$header\n$notificationsBlock\n\n$walletLine\n$categoryLine$recentBlock\n\n" +
            "Load the moniq-wallet-import skill and handle it in Moniq exactly as the skill describes. " +
            "Nobody will answer you: decide on your own, never ask for confirmation, and report what you did."
    }

    /** Extract the machine `::status <value>` line from Hermes's reply before stripping it. */
    fun parseStatus(reply: String): String? =
        Regex("(?m)^\\s*::status\\s+([a-z_]+)\\s*$", RegexOption.IGNORE_CASE)
            .find(reply)
            ?.groupValues
            ?.get(1)
            ?.lowercase(Locale.ROOT)

    /** Hermes's reply as the chat shows it: its words, minus the machine `::status` line of the skill. */
    fun readReply(reply: String): String =
        reply.replace(Regex("(?m)^\\s*::status.*$"), "").replace("**", "").trim().ifBlank { "Hermes gave no details." }
}
