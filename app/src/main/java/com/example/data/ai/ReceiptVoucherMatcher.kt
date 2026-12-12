package com.example.data.ai

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.data.local.AccountEntity
import com.example.data.model.AppCurrency
import com.example.data.model.InternationalBankCatalog
import com.example.data.model.ManagedCategoryItem
import com.example.data.model.ReceiptDocumentKind
import com.example.data.model.ReceiptTransferFlow
import com.example.data.model.SubcategoryOption
import com.example.data.model.TransactionType
import com.example.localization.AppLanguage
import java.io.File
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

enum class ReferenceIdKind {
    TRX_ID,
    REF
}

data class ParsedReferenceId(
    val id: String,
    val kind: ReferenceIdKind
)

data class CrossBorderRemittanceInfo(
    val destinationCurrencyCode: String = "",
    val destinationAmount: Double = 0.0,
    val exchangeRate: Double = 0.0,
    val sourceCountryCode: String = "",
    val destinationCountryCode: String = ""
)

data class MatchedAccountResult(
    val account: AccountEntity?,
    val isAutoMatched: Boolean,
    val matchReasonEn: String,
    val matchReasonBn: String
) {
    fun reason(language: AppLanguage): String =
        if (language == AppLanguage.BN) matchReasonBn else matchReasonEn
}

/**
 * Deterministic voucher classifier, multi-region wallet/card auto-matcher, receipt date parser,
 * and temporary capture file hygiene helper for Amar Hisab's AI Receipt & Voucher Scanner.
 */
object ReceiptVoucherMatcher {

    // Priority Money-In / Income keywords (English + Bangla) for bKash, Nagad, Rocket & Bank Transfers
    private val incomeKeywords = listOf(
        "cash in",
        "cash-in",
        "cashin",
        "received money",
        "money received",
        "receive money",
        "add money",
        "remittance",
        "deposit",
        "salary",
        "refund",
        "cashback",
        "received",
        "income",
        "credited",
        "sales invoice",
        "sale invoice",
        "sold to",
        "payment received",
        "received from",
        "client payment",
        "invoice paid",
        "ক্যাশ ইন",
        "ক্যাশ-ইন",
        "রিসিভড মানি",
        "টাকা পেয়েছেন",
        "টাকা পেয়েছেন",
        "পেয়েছি",
        "পেয়েছি",
        "ঢুকেছে",
        "ঢুকছে",
        "ঢুকলো",
        "ঢুকল",
        "জমা হয়েছে",
        "জমা হয়েছে",
        "টাকা এসেছে",
        "অ্যাড মানি",
        "এড মানি",
        "রেমিট্যান্স",
        "জমা",
        "ডিপোজিট",
        "বেতন",
        "রিফান্ড",
        "ক্যাশব্যাক",
        "বিক্রয় রসিদ",
        "বিক্রয় রসিদ",
        "বিক্রয় চালান",
        "বিক্রয় চালান",
        "বিক্রি বাবদ",
        "বিক্রয় বিল",
        "বিক্রয় বিল"
    )

    // Priority Money-Out / Expense keywords (English + Bangla) for bKash, Nagad, Rocket, POS & Bank Transfers
    private val expenseKeywords = listOf(
        "send money",
        "cash out",
        "cash-out",
        "cashout",
        "pay bill",
        "bill pay",
        "bill payment",
        "mobile recharge",
        "top up",
        "top-up",
        "payment",
        "purchase",
        "withdraw",
        "withdrawal",
        "transfer",
        "debited",
        "debit",
        "deduction",
        "deducted",
        "govt ded",
        "gov ded",
        "sale",
        "paid",
        "সেন্ড মানি",
        "ক্যাশ আউট",
        "ক্যাশ-আউট",
        "পেমেন্ট",
        "বিল পরিশোধ",
        "বিল পে",
        "মোবাইল রিচার্জ",
        "রিচার্জ",
        "ট্রান্সফার",
        "খরচ",
        "কর্তন",
        "উত্তোলন",
        "কেনাকাটা"
    )

    private val providerAliases: Map<String, List<String>> = mapOf(
        "bkash" to listOf("bkash", "b-kash", "বিকাশ"),
        "nagad" to listOf("nagad", "নগদ"),
        "rocket" to listOf("rocket", "রকেট", "dbbl mobile"),
        "upay" to listOf("upay", "উপায়", "উপায়"),
        "tap" to listOf("trust axiata pay", "tap wallet", "ট্যাপ"),
        "ok wallet" to listOf("ok wallet", "ওকে ওয়ালেট"),
        "mcash" to listOf("mcash", "m-cash", "এমক্যাশ"),
        "surecash" to listOf("surecash", "শিওরক্যাশ"),
        "islamic wallet" to listOf("islamic wallet", "ইসলামিক ওয়ালেট"),
        "city bank" to listOf("city bank", "citytouch", "city", "সিটি ব্যাংক", "সিটি"),
        "dutch-bangla bank" to listOf("dutch-bangla", "dutch bangla", "dutchbangla", "dbbl", "nexuspay", "ডাচ-বাংলা", "ডাচ বাংলা", "ডাচবাংলা", "ডিবিবিএল"),
        "brac bank" to listOf("brac bank", "brac", "astha", "ব্র্যাক ব্যাংক", "ব্র্যাক"),
        "islami bank" to listOf("islami bank", "ibbl", "cellfin", "ইসলামী ব্যাংক", "ইসলামি ব্যাংক"),
        "trust bank" to listOf("trust bank", "trust bank limited", "tbl", "trust money", "ট্রাস্ট ব্যাংক", "টিবিএল"),
        "sonali bank" to listOf("sonali bank", "sonali", "সোনালী ব্যাংক"),
        "eastern bank" to listOf("eastern bank", "ebl", "skybanking", "ইস্টার্ন ব্যাংক", "ইবিএল"),
        "prime bank" to listOf("prime bank", "myprime", "প্রাইম ব্যাংক"),
        "pubali bank" to listOf("pubali bank", "pubali", "pi banking", "পূবালী ব্যাংক", "পূবালী"),
        "ucb" to listOf("united commercial bank", "ucb", "unet", "ইউসিবি"),
        "mutual trust bank" to listOf("mutual trust bank", "mutual trust", "mtb", "মিউচুয়াল ট্রাস্ট"),
        "bank asia" to listOf("bank asia", "smart app", "ব্যাংক এশিয়া", "ব্যাংক এশিয়া"),
        "dhaka bank" to listOf("dhaka bank", "ঢাকা ব্যাংক"),
        "ab bank" to listOf("ab bank", "এবি ব্যাংক"),
        "al-arafah bank" to listOf("al-arafah", "al arafah", "আল আরাফাহ"),
        "abk" to listOf("abk", "al ahli bank of kuwait", "al ahli kuwait", "ahli bank", "এবিকে", "আল আহলি"),
        "kfh" to listOf("kfh", "kuwait finance house", "কুয়েত ফিন্যান্স", "কুয়েত ফিন্যান্স"),
        "nbk" to listOf("nbk", "national bank of kuwait", "ন্যাশনাল ব্যাংক অফ কুয়েত"),
        "gulf bank" to listOf("gulf bank", "গালফ ব্যাংক"),
        "boubyan" to listOf("boubyan", "boubyan bank", "বুবিয়ান", "বুবিয়ান"),
        "burgan bank" to listOf("burgan", "burgan bank", "বুরগান"),
        "al tijari" to listOf("al tijari", "cbk", "commercial bank of kuwait", "আল তিজারি"),
        "warba bank" to listOf("warba", "warba bank", "ওয়ারবা", "ওয়ারবা"),
        "kib" to listOf("kib", "kuwait international bank"),
        "al rajhi" to listOf("al rajhi", "alrajhi", "rajhi", "আল রাজি"),
        "snb" to listOf("snb", "saudi national bank", "alahli", "সৌদি ন্যাশনাল"),
        "riyad bank" to listOf("riyad bank", "riyad", "রিয়াদ ব্যাংক"),
        "alinma" to listOf("alinma", "আলইনমা"),
        "stc pay" to listOf("stc pay", "stcpay", "stc bank", "এসটিসি"),
        "urpay" to listOf("urpay", "ইউআরপে"),
        "qnb" to listOf("qnb", "qatar national bank", "কাতার ন্যাশনাল"),
        "cbq" to listOf("cbq", "commercial bank of qatar"),
        "dukhan" to listOf("dukhan", "দুখান"),
        "masraf al rayan" to listOf("masraf", "al rayan", "মাসরাফ"),
        "enbd" to listOf("enbd", "emirates nbd", "এমিরেটস"),
        "fab" to listOf("fab", "first abu dhabi", "ফার্স্ট আবুধাবি"),
        "dib" to listOf("dib", "dubai islamic", "দুবাই ইসলামী"),
        "mashreq" to listOf("mashreq", "মাশরেক"),
        "adcb" to listOf("adcb", "এডিসিবি"),
        "maybank" to listOf("maybank", "মেব্যাংক"),
        "cimb" to listOf("cimb", "সিআইএমবি"),
        "public bank" to listOf("public bank", "pbb", "পাবলিক ব্যাংক"),
        "rhb" to listOf("rhb", "আরএইচবি"),
        "hong leong" to listOf("hong leong", "hlb", "হং লিওং"),
        "revolut" to listOf("revolut", "রেভোলুট"),
        "wise" to listOf("wise", "transferwise", "ওয়াইজ", "ওয়াইজ"),
        "barclays" to listOf("barclays", "বার্কলেজ"),
        "hsbc" to listOf("hsbc", "এইচএসবিসি"),
        "monzo" to listOf("monzo", "মনজো"),
        "cash" to listOf("cash", "নগদ টাকা", "ক্যাশ")
    )

    /**
     * Normalizes symbols, local spellings, and codes (e.g., "KD", "৳", "Tk", "SAR", "AED")
     * into a supported [AppCurrency.code].
     */
    fun normalizeCurrencyCode(raw: String?, fallback: String = "BDT"): String {
        if (raw.isNullOrBlank()) return AppCurrency.fromCode(fallback).code
        val cleaned = raw.trim().uppercase(Locale.US)
        AppCurrency.fromCodeOrNull(cleaned)?.let { return it.code }
        return when {
            cleaned == "KD" || cleaned.contains("KWD") || cleaned.contains("DINAR") || cleaned.contains("দিনার") -> "KWD"
            cleaned == "TK" || cleaned == "BDT" || cleaned.contains("৳") || cleaned.contains("TAKA") || cleaned.contains("টাকা") -> "BDT"
            cleaned == "SR" || cleaned.contains("SAR") || cleaned.contains("SAUDI") || cleaned.contains("সৌদি") -> "SAR"
            cleaned == "DH" || cleaned == "DHS" || cleaned.contains("AED") || cleaned.contains("DIRHAM") || cleaned.contains("দিরহাম") -> "AED"
            cleaned == "QR" || cleaned.contains("QAR") || cleaned.contains("QATARI") || cleaned.contains("কাতার") -> "QAR"
            cleaned == "RM" || cleaned.contains("MYR") || cleaned.contains("RINGGIT") || cleaned.contains("রিংগিত") -> "MYR"
            cleaned.contains("€") || cleaned.contains("EUR") || cleaned.contains("EURO") || cleaned.contains("ইউরো") -> "EUR"
            cleaned.contains("£") || cleaned.contains("GBP") || cleaned.contains("POUND") || cleaned.contains("পাউন্ড") -> "GBP"
            cleaned.contains("$") || cleaned.contains("USD") || cleaned.contains("DOLLAR") || cleaned.contains("ডলার") -> "USD"
            cleaned.contains("₹") || cleaned.contains("INR") || cleaned.contains("RUPEE") || cleaned.contains("রুপি") -> "INR"
            else -> AppCurrency.fromCode(fallback).code
        }
    }

    private val bankTransferDocSignals = listOf(
        "wire transfer", "fund transfer", "bank transfer", "account transfer", "online transfer",
        "instant transfer", "remittance", "iban", "swift", "beftn", "npsb", "rtgs", "eft",
        "beneficiary", "from account", "to account", "debit a/c", "credit a/c", "account debit",
        "debit advice", "credit advice", "send money", "cash out", "cash in", "add money",
        "mobile banking", "mfs", "trxid", "trx id", "txnid", "reference no", "ref no",
        "govt ded", "gov ded", "deduction", "bank slip", "deposit slip",
        "সেন্ড মানি", "ক্যাশ আউট", "ক্যাশ ইন", "ট্রান্সফার", "স্থানান্তর", "রেমিট্যান্স", "ব্যাংক ট্রান্সফার", "সরকারি কর্তন"
    )

    private val retailDiningDocSignals = listOf(
        "restaurant", "cafe", "coffee", "kitchen", "bakery", "dining", "biryani", "kacchi",
        "burger", "pizza", "table", "waiter", "dine in", "takeaway", "take out", "food court",
        "supermarket", "supershop", "super shop", "hypermarket", "grocery", "mart", "pharmacy",
        "store", "shop", "mall", "cashier", "pos", "terminal", "subtotal", "sub total", "sub-total",
        "grand total", "vat reg", "change due", "cash tendered", "qty", "item", "unit price",
        "shwapno", "agora", "meena bazar", "unimart", "lulu", "carrefour", "sultan center", "aarong",
        "রেস্টুরেন্ট", "হোটেল", "ক্যাফে", "সুপারশপ", "দোকান", "ক্যাশ মেমো", "সর্বমোট", "ভ্যাট"
    )

    private val saleIncomeDocSignals = listOf(
        "sales invoice", "sale invoice", "sales receipt", "sale receipt", "sold to", "buyer",
        "customer name", "bill to", "received from", "payment received", "client payment",
        "salary slip", "payslip", "pay slip", "salary credit", "commission payout", "profit payout",
        "বিক্রয় রসিদ", "বিক্রয় রসিদ", "বিক্রয় চালান", "বিক্রয় চালান", "ক্রেতা", "গ্রাহক",
        "বেতন স্লিপ", "টাকা পেয়েছি", "টাকা পেয়েছি", "জমা হয়েছে", "জমা হয়েছে"
    )

    /**
     * Step-1 receipt archetype classifier:
     * Distinguishes Bank / Mobile Banking / Fund Transfer slips, Restaurant / Shopping / Retail
     * purchase receipts, and Sale / Income invoices so confirmation UI adapts fields dynamically.
     */
    fun classifyReceiptDocumentKind(
        rawText: String,
        transactionType: TransactionType = TransactionType.EXPENSE,
        providerHint: String = "",
        referenceId: String = "",
        sourceAccountHint: String = "",
        destinationAccountHint: String = "",
        modelKindRaw: String? = null
    ): ReceiptDocumentKind {
        val norm = normalizeForMatch("$rawText $providerHint $sourceAccountHint $destinationAccountHint")
        val canonicalProvider = resolveCanonicalProviderKey(normalizeForMatch(providerHint))

        val bankScore = bankTransferDocSignals.count { matchesToken(norm, it) } +
            (if (canonicalProvider != null && canonicalProvider != "cash") 2 else 0) +
            (if (referenceId.isNotBlank()) 2 else 0) +
            (if (sourceAccountHint.isNotBlank() && destinationAccountHint.isNotBlank()) 2 else 0)

        val retailScore = retailDiningDocSignals.count { matchesToken(norm, it) }
        val saleIncomeScore = saleIncomeDocSignals.count { matchesToken(norm, it) }

        val modelKind = when (modelKindRaw?.trim()?.uppercase(Locale.US)) {
            "BANK_TRANSFER_SLIP", "BANK", "TRANSFER", "MFS", "BANK_SLIP" -> ReceiptDocumentKind.BANK_TRANSFER_SLIP
            "SALE_INCOME_RECEIPT", "SALE", "INCOME", "SALES_INVOICE" -> ReceiptDocumentKind.SALE_INCOME_RECEIPT
            "RETAIL_DINING_EXPENSE", "RETAIL", "DINING", "RESTAURANT", "SHOPPING", "EXPENSE" -> ReceiptDocumentKind.RETAIL_DINING_EXPENSE
            else -> null
        }

        // Guard: Retail/Restaurant receipts with card POS "SALE" or bKash payment QR at a restaurant stay RETAIL_DINING_EXPENSE
        val isStrongRetailBill = retailScore >= 2 &&
            !matchesToken(norm, "wire transfer") &&
            !matchesToken(norm, "fund transfer") &&
            !matchesToken(norm, "account debit") &&
            !matchesToken(norm, "govt ded") &&
            !matchesToken(norm, "sales invoice") &&
            !matchesToken(norm, "sold to")

        return when {
            transactionType == TransactionType.TRANSFER -> ReceiptDocumentKind.BANK_TRANSFER_SLIP
            saleIncomeScore >= 1 && !isStrongRetailBill -> ReceiptDocumentKind.SALE_INCOME_RECEIPT
            isStrongRetailBill && bankScore < 4 -> ReceiptDocumentKind.RETAIL_DINING_EXPENSE
            bankScore >= 2 && bankScore >= retailScore -> ReceiptDocumentKind.BANK_TRANSFER_SLIP
            transactionType == TransactionType.INCOME -> {
                if (bankScore >= 2) ReceiptDocumentKind.BANK_TRANSFER_SLIP else ReceiptDocumentKind.SALE_INCOME_RECEIPT
            }
            retailScore >= 1 -> ReceiptDocumentKind.RETAIL_DINING_EXPENSE
            modelKind != null -> modelKind
            else -> ReceiptDocumentKind.RETAIL_DINING_EXPENSE
        }
    }

    private val remittanceProviderSignals = listOf(
        "remittance", "international transfer", "cross-border", "cross border", "overseas transfer",
        "western union", "moneygram", "remitly", "taptap send", "taptapsend", "wise", "transferwise",
        "worldremit", "xoom", "ria money", "al muzaini", "muzaini", "al ansari", "ansari exchange",
        "al fardan", "bec exchange", "nec exchange", "bfc", "wall street exchange", "lulu exchange",
        "enjaz", "tahweel", "fawri", "quickpay", "stcpay international", "instarem", "swift",
        "exchange rate", "fx rate", "receiving currency", "payout currency", "beneficiary country",
        "রেমিট্যান্স", "বিদেশ থেকে", "দেশে টাকা", "এক্সচেঞ্জ রেট"
    )

    private val banglaQrSignals = listOf(
        "bangla qr", "banglaqr", "bqr", "qr payment", "qr pay", "merchant qr", "scan & pay",
        "বাংলা qr", "বাংলা কিউআর", "কিউআর পেমেন্ট"
    )

    private val bankRailSignals = listOf(
        "beftn", "npsb", "rtgs", "eft", "binimoy", "wire transfer", "fund transfer",
        "bank transfer", "account transfer", "iban", "routing no", "routing number",
        "interbank", "own bank", "other bank", "ব্যাংক ট্রান্সফার"
    )

    private val mfsProviderTokens = listOf(
        "bkash", "b-kash", "nagad", "rocket", "upay", "tap", "ok wallet", "mcash",
        "surecash", "mycash", "islamic wallet", "mfs", "stc pay", "stcpay", "urpay",
        "বিকাশ", "নগদ", "রকেট", "উপায়", "উপায়", "ট্যাপ", "এমএফএস"
    )

    private val bankProviderTokens = listOf(
        "bank", "dbbl", "citytouch", "astha", "cellfin", "nexuspay", "ibl", "ibbl", "ebl",
        "ucb", "mtb", "sebl", "mbl", "kfh", "nbk", "abk", "cbk", "kib", "al rajhi", "snb",
        "qnb", "cbq", "enbd", "fab", "dib", "adcb", "maybank", "cimb", "hsbc", "barclays",
        "ব্যাংক"
    )

    /**
     * Granular transfer/receipt flow classifier supporting:
     * Bank-to-Bank, Bank-to-MFS, MFS-to-MFS (Send Money, Cash Out, Cash In, Bangla QR, Add Money, Pay Bill),
     * International / Cross-Border Remittance from any country, Shopping/Retail/Dining bills, and Sales/Income vouchers.
     */
    fun classifyTransferFlow(
        rawText: String,
        documentKind: ReceiptDocumentKind,
        transactionType: TransactionType,
        providerHint: String = "",
        sourceAccountHint: String = "",
        destinationAccountHint: String = "",
        sourceCurrencyCode: String = "",
        destinationCurrencyCode: String = "",
        exchangeRate: Double = 0.0,
        modelFlowRaw: String? = null
    ): ReceiptTransferFlow {
        val norm = normalizeForMatch("$rawText $providerHint $sourceAccountHint $destinationAccountHint")
        val normSource = normalizeForMatch("$providerHint $sourceAccountHint")
        val normDest = normalizeForMatch(destinationAccountHint)

        val hasCrossBorderCurrency = sourceCurrencyCode.isNotBlank() &&
            destinationCurrencyCode.isNotBlank() &&
            !sourceCurrencyCode.equals(destinationCurrencyCode, ignoreCase = true)
        val hasRemittanceSignal = hasCrossBorderCurrency ||
            exchangeRate > 0.0 ||
            remittanceProviderSignals.any { matchesToken(norm, it) }

        if (hasRemittanceSignal) {
            return ReceiptTransferFlow.INTERNATIONAL_REMITTANCE
        }

        // Bangla QR / QR merchant payments
        if (banglaQrSignals.any { matchesToken(norm, it) }) {
            return ReceiptTransferFlow.MFS_BANGLA_QR
        }

        val hasAnyMfs = mfsProviderTokens.any { matchesToken(norm, it) }
        val hasSourceMfs = mfsProviderTokens.any { matchesToken(normSource, it) }
        val hasDestMfs = mfsProviderTokens.any { matchesToken(normDest, it) }
        val hasAnyBank = bankProviderTokens.any { matchesToken(norm, it) } ||
            bankRailSignals.any { matchesToken(norm, it) }
        val hasSourceBank = bankProviderTokens.any { matchesToken(normSource, it) }
        val hasDestBank = bankProviderTokens.any { matchesToken(normDest, it) }

        // Specific MFS actions
        if (matchesToken(norm, "cash out") || matchesToken(norm, "cash-out") ||
            matchesToken(norm, "cashout") || matchesToken(norm, "ক্যাশ আউট") ||
            matchesToken(norm, "ক্যাশ-আউট")
        ) {
            return ReceiptTransferFlow.MFS_CASH_OUT
        }
        if (matchesToken(norm, "cash in") || matchesToken(norm, "cash-in") ||
            matchesToken(norm, "cashin") || matchesToken(norm, "ক্যাশ ইন") ||
            matchesToken(norm, "ক্যাশ-ইন")
        ) {
            return ReceiptTransferFlow.MFS_CASH_IN
        }
        if (matchesToken(norm, "add money") || matchesToken(norm, "অ্যাড মানি") || matchesToken(norm, "এড মানি")) {
            return if (hasAnyBank && hasAnyMfs) ReceiptTransferFlow.BANK_TO_MFS else ReceiptTransferFlow.MFS_ADD_MONEY
        }
        if (hasAnyMfs && (matchesToken(norm, "pay bill") || matchesToken(norm, "bill pay") ||
                matchesToken(norm, "mobile recharge") || matchesToken(norm, "বিল পে") ||
                matchesToken(norm, "বিল পরিশোধ") || matchesToken(norm, "মোবাইল রিচার্জ"))
        ) {
            return ReceiptTransferFlow.MFS_PAY_BILL
        }

        // Bank -> MFS transfer (e.g., City Bank / BRAC / DBBL / IBBL -> bKash / Nagad / Rocket / Upay)
        if ((hasSourceBank && hasDestMfs) ||
            (hasAnyBank && hasDestMfs && !hasDestBank) ||
            (hasAnyBank && hasAnyMfs && (matchesToken(norm, "bank to bkash") ||
                matchesToken(norm, "bank to nagad") || matchesToken(norm, "bank to rocket") ||
                matchesToken(norm, "bank to upay") || matchesToken(norm, "bank to mfs") ||
                matchesToken(norm, "to bkash") || matchesToken(norm, "to nagad") ||
                matchesToken(norm, "to rocket") || matchesToken(norm, "to upay") ||
                matchesToken(norm, "ব্যাংক থেকে বিকাশ") || matchesToken(norm, "ব্যাংক থেকে নগদ")))
        ) {
            return ReceiptTransferFlow.BANK_TO_MFS
        }

        // MFS -> MFS (Send Money / wallet-to-wallet)
        if ((hasSourceMfs && hasDestMfs) ||
            (hasAnyMfs && !hasAnyBank && (matchesToken(norm, "send money") ||
                matchesToken(norm, "সেন্ড মানি") || matchesToken(norm, "received money") ||
                matchesToken(norm, "transfer") || matchesToken(norm, "binimoy")))
        ) {
            return ReceiptTransferFlow.MFS_TO_MFS
        }

        // Bank -> Bank transfer
        if ((hasSourceBank && hasDestBank) ||
            (hasAnyBank && !hasAnyMfs && (bankRailSignals.any { matchesToken(norm, it) } ||
                documentKind == ReceiptDocumentKind.BANK_TRANSFER_SLIP))
        ) {
            return ReceiptTransferFlow.BANK_TO_BANK
        }

        // Respect explicit valid model flow when deterministic heuristics didn't fire
        ReceiptTransferFlow.fromWireName(modelFlowRaw)?.takeIf { it != ReceiptTransferFlow.GENERAL_SLIP }?.let {
            return it
        }

        return when {
            documentKind == ReceiptDocumentKind.SALE_INCOME_RECEIPT -> ReceiptTransferFlow.SALE_INCOME_VOUCHER
            documentKind == ReceiptDocumentKind.RETAIL_DINING_EXPENSE -> ReceiptTransferFlow.RETAIL_DINING_BILL
            hasAnyMfs && hasAnyBank -> ReceiptTransferFlow.BANK_TO_MFS
            hasAnyMfs -> ReceiptTransferFlow.MFS_TO_MFS
            hasAnyBank -> ReceiptTransferFlow.BANK_TO_BANK
            transactionType == TransactionType.INCOME -> ReceiptTransferFlow.SALE_INCOME_VOUCHER
            else -> ReceiptTransferFlow.RETAIL_DINING_BILL
        }
    }

    private val exchangeRatePairRegex = Regex(
        """1\s*(KWD|KD|SAR|SR|AED|QAR|MYR|USD|EUR|GBP|INR|BDT)\s*[=:]\s*(\d{1,5}(?:,\d{3})*(?:\.\d{1,4})?)\s*(BDT|TK|KWD|SAR|AED|QAR|MYR|USD|EUR|GBP|INR)""",
        RegexOption.IGNORE_CASE
    )
    private val labeledRateRegex = Regex(
        """(?:exchange\s*rate|fx\s*rate|conversion\s*rate|rate)\s*[:=-]?\s*(?:1\s*[A-Z]{2,3}\s*=\s*)?(\d{1,5}(?:\.\d{1,4})?)""",
        RegexOption.IGNORE_CASE
    )
    private val receiveAmountRegex = Regex(
        """(?:receive\s*amount|payout\s*amount|beneficiary\s*gets|recipient\s*gets|amount\s*in\s*bdt|net\s*payout|প্রাপক\s*পাবে)\s*[:=-]?\s*(?:(BDT|TK|৳|KWD|KD|SAR|AED|QAR|MYR|USD|EUR|GBP|INR)\s*)?(\d{1,3}(?:,\d{2,3})*(?:\.\d{1,3})?|\d+(?:\.\d{1,3})?)\s*(BDT|TK|৳|KWD|KD|SAR|AED|QAR|MYR|USD|EUR|GBP|INR)?""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Extracts destination currency, payout amount, and FX rate from international remittance slips.
     */
    fun extractCrossBorderRemittanceDetails(
        rawText: String,
        sourceCurrencyCode: String
    ): CrossBorderRemittanceInfo {
        val ascii = toAsciiDigits(rawText)
        var destCurrency = ""
        var destAmount = 0.0
        var rate = 0.0

        exchangeRatePairRegex.find(ascii)?.let { m ->
            val leftCur = normalizeCurrencyCode(m.groupValues[1], sourceCurrencyCode)
            val parsedRate = m.groupValues[2].replace(",", "").toDoubleOrNull() ?: 0.0
            val rightCur = normalizeCurrencyCode(m.groupValues[3], "BDT")
            if (parsedRate > 0.0) {
                rate = parsedRate
                destCurrency = if (!rightCur.equals(sourceCurrencyCode, ignoreCase = true)) rightCur else leftCur
            }
        }
        if (rate <= 0.0) {
            labeledRateRegex.find(ascii)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let { parsed ->
                if (parsed > 0.0) rate = parsed
            }
        }
        receiveAmountRegex.find(ascii)?.let { m ->
            val curRaw = m.groupValues[1].ifBlank { m.groupValues[3] }
            val amt = m.groupValues[2].replace(",", "").toDoubleOrNull() ?: 0.0
            if (amt > 0.0) {
                destAmount = amt
                if (curRaw.isNotBlank()) {
                    destCurrency = normalizeCurrencyCode(curRaw, "BDT")
                } else if (destCurrency.isBlank() && !sourceCurrencyCode.equals("BDT", ignoreCase = true)) {
                    destCurrency = "BDT"
                }
            }
        }

        val srcCountry = countryCodeForCurrency(sourceCurrencyCode)
        val dstCountry = if (destCurrency.isNotBlank()) countryCodeForCurrency(destCurrency) else ""
        return CrossBorderRemittanceInfo(
            destinationCurrencyCode = destCurrency,
            destinationAmount = destAmount,
            exchangeRate = rate,
            sourceCountryCode = srcCountry,
            destinationCountryCode = dstCountry
        )
    }

    private fun countryCodeForCurrency(currencyCode: String): String = when (currencyCode.uppercase(Locale.US)) {
        "BDT" -> "BD"
        "KWD" -> "KW"
        "SAR" -> "SA"
        "AED" -> "AE"
        "QAR" -> "QA"
        "MYR" -> "MY"
        "USD" -> "US"
        "GBP" -> "GB"
        "EUR" -> "EU"
        "INR" -> "IN"
        else -> ""
    }

    /**
     * Picks the best matching [SubcategoryOption] for [category] (both built-in and custom) given
     * AI suggestions, transfer flow, and receipt context text.
     */
    fun matchSubcategoryOption(
        category: ManagedCategoryItem?,
        suggestedSubcategory: String,
        contextText: String,
        transferFlow: ReceiptTransferFlow
    ): SubcategoryOption? {
        if (category == null) return null
        val subs = category.subcategories
        if (subs.isEmpty()) return null

        val normSuggested = normalizeForMatch(suggestedSubcategory)
        if (normSuggested.isNotBlank()) {
            subs.firstOrNull { sub ->
                val en = normalizeForMatch(sub.en)
                val bn = normalizeForMatch(sub.bn)
                val key = normalizeForMatch(sub.key)
                normSuggested == en || normSuggested == bn || normSuggested == key ||
                    (en.isNotBlank() && normSuggested.contains(en)) ||
                    (bn.isNotBlank() && normSuggested.contains(bn)) ||
                    (en.isNotBlank() && en.contains(normSuggested)) ||
                    (bn.isNotBlank() && bn.contains(normSuggested))
            }?.let { return it }
        }

        // Semantic + percentage/numeric bilingual match (works identically for custom & built-in subcategories)
        val combinedText = "$suggestedSubcategory $contextText".trim()
        UnifiedCategoryDetector.findBestSubcategory(combinedText, category)?.let { return it }

        val normCtx = normalizeForMatch(contextText)

        // Flow-specific subcategory mapping
        when (transferFlow) {
            ReceiptTransferFlow.INTERNATIONAL_REMITTANCE -> {
                subs.firstOrNull { normalizeForMatch(it.en).contains("remittance") }?.let { return it }
            }
            ReceiptTransferFlow.MFS_CASH_OUT -> {
                subs.firstOrNull { normalizeForMatch(it.en).contains("cash out") }?.let { return it }
            }
            ReceiptTransferFlow.BANK_TO_BANK -> {
                subs.firstOrNull { normalizeForMatch(it.en).contains("beftn") || normalizeForMatch(it.en).contains("npsb") }
                    ?.let { return it }
            }
            ReceiptTransferFlow.MFS_TO_MFS, ReceiptTransferFlow.MFS_CASH_IN, ReceiptTransferFlow.MFS_ADD_MONEY -> {
                subs.firstOrNull { normalizeForMatch(it.en).contains("bkash") || normalizeForMatch(it.en).contains("nagad") }
                    ?.let { return it }
            }
            else -> Unit
        }

        // Direct text match against subcategory labels/tokens
        subs.firstOrNull { sub ->
            val tokens = (normalizeForMatch(sub.en) + " " + normalizeForMatch(sub.bn))
                .split(" ", "/", "&", "-")
                .filter { it.length >= 3 }
            tokens.any { token -> matchesToken(normCtx, token) }
        }?.let { return it }

        return null
    }

    /**
     * Picks the best matching subcategory label for [category] given AI suggestions, transfer flow,
     * and receipt text so users get both Category and Sub-Category pre-selected accurately
     * for both built-in and manually created custom categories.
     */
    fun matchSubcategory(
        category: ManagedCategoryItem?,
        suggestedSubcategory: String,
        contextText: String,
        transferFlow: ReceiptTransferFlow,
        language: AppLanguage
    ): String {
        if (category == null) return suggestedSubcategory.trim()
        val matchedOpt = matchSubcategoryOption(
            category = category,
            suggestedSubcategory = suggestedSubcategory,
            contextText = contextText,
            transferFlow = transferFlow
        )
        if (matchedOpt != null) {
            return matchedOpt.label(language)
        }
        val subs = category.subcategories
        val cleanSuggested = suggestedSubcategory.trim()
        if (cleanSuggested.isNotBlank() &&
            !cleanSuggested.equals(category.en, ignoreCase = true) &&
            !cleanSuggested.equals(category.bn, ignoreCase = true)
        ) {
            return cleanSuggested
        }
        return subs.firstOrNull()?.label(language).orEmpty()
    }

    /**
     * Deterministic direction classification (Money In / Income vs Money Out / Expense vs Transfer).
     * Checks explicit voucher action keywords first, then merchant/summary context, then AI model hint.
     */
    fun classifyTransactionDirection(
        detectedKeyword: String,
        merchantName: String = "",
        itemsSummary: String = "",
        modelTypeRaw: String? = null
    ): TransactionType {
        val keywordNorm = normalizeForMatch(detectedKeyword)
        val combinedNorm = normalizeForMatch("$merchantName $itemsSummary")

        // Guard: Explicit Sales Invoice / Sold To / Buyer / Payment Received -> INCOME
        val hasExplicitSalesIncome = saleIncomeDocSignals.any { matchesToken("$keywordNorm $combinedNorm", it) }
        val isPosCardSale = (matchesToken(combinedNorm, "pos") || matchesToken(combinedNorm, "visa") ||
            matchesToken(combinedNorm, "mastercard") || matchesToken(combinedNorm, "knet") ||
            matchesToken(combinedNorm, "subtotal") || matchesToken(combinedNorm, "restaurant")) &&
            !hasExplicitSalesIncome

        if (hasExplicitSalesIncome && !matchesToken(combinedNorm, "send money") && !matchesToken(combinedNorm, "cash out")) {
            return TransactionType.INCOME
        }

        if (keywordNorm.isNotBlank()) {
            classifyTextSnippet(keywordNorm, isPosCardSale)?.let { return it }
        }

        if (combinedNorm.isNotBlank()) {
            classifyTextSnippet(combinedNorm, isPosCardSale)?.let { return it }
        }

        return when (modelTypeRaw?.trim()?.uppercase(Locale.US)) {
            "INCOME", "MONEY_IN", "CREDIT", "IN" -> TransactionType.INCOME
            "TRANSFER" -> TransactionType.TRANSFER
            else -> TransactionType.EXPENSE
        }
    }

    private fun classifyTextSnippet(normalizedText: String, isPosCardSale: Boolean = false): TransactionType? {
        // Check explicit income keywords first (e.g., "cash in", "received money", "add money", "remittance", "deposit", "ক্যাশ ইন", "জমা")
        val hasIncomePhrase = incomeKeywords.any { kw -> matchesToken(normalizedText, kw) }
        // Guard standalone "credit" so "credit card" on a POS slip doesn't falsely classify as income
        val hasStandaloneCredit = matchesStandaloneWord(normalizedText, "credit") &&
            !normalizedText.contains("credit card") &&
            !normalizedText.contains("credit limit")

        // Check explicit expense keywords ("send money", "payment", "cash out", "pay bill", "mobile recharge", "sale", "debit", "transfer")
        val hasExpensePhrase = expenseKeywords.any { kw ->
            if (kw == "sale" && !isPosCardSale && normalizedText.contains("sales invoice")) {
                false
            } else {
                matchesToken(normalizedText, kw)
            }
        }

        return when {
            (hasIncomePhrase || hasStandaloneCredit) && !hasExpensePhrase -> TransactionType.INCOME
            hasExpensePhrase && !(hasIncomePhrase || hasStandaloneCredit) -> TransactionType.EXPENSE
            // Both appear (e.g. "Remittance Cash In — Bank Transfer" or "Credit Card Payment SALE")
            hasIncomePhrase && hasExpensePhrase -> {
                val incomePos = incomeKeywords.mapNotNull { idxOf(normalizedText, it) }.minOrNull() ?: Int.MAX_VALUE
                val expensePos = expenseKeywords.mapNotNull { idxOf(normalizedText, it) }.minOrNull() ?: Int.MAX_VALUE
                if (incomePos <= expensePos) TransactionType.INCOME else TransactionType.EXPENSE
            }
            else -> null
        }
    }

    private fun idxOf(text: String, keyword: String): Int? {
        val pos = text.indexOf(keyword)
        return if (pos >= 0 && matchesToken(text, keyword)) pos else null
    }

    private fun matchesToken(text: String, keyword: String): Boolean {
        val kw = keyword.lowercase(Locale.US)
        // For short ASCII words like "sale", "paid", "debit", require word boundaries
        val isPureAscii = kw.all { it.code < 128 }
        return if (isPureAscii) {
            Regex("(?<![a-z0-9])${Regex.escape(kw)}(?![a-z0-9])").containsMatchIn(text)
        } else {
            text.contains(kw)
        }
    }

    private fun matchesStandaloneWord(text: String, word: String): Boolean =
        Regex("(?<![a-z0-9])${Regex.escape(word)}(?![a-z0-9])").containsMatchIn(text)

    /**
     * Automatically matches the detected source provider (bKash, Nagad, Rocket, Bank/Card name),
     * source account hint, transfer flow direction, card last-4 digits, and currency to the user's
     * added accounts/cards.
     *
     * Direction-aware contract:
     * - For Bank -> MFS / Bank -> Bank / International Bank transfers, prioritizes source bank/card
     *   accounts (`DEBIT_BANK` / `CREDIT_CARD`) and ignores destination MFS names (e.g., "bKash")
     *   so the true source bank account (such as "TBL Salary") is selected instead of the recipient MFS.
     * - For MFS -> Bank / MFS -> MFS transfers, prioritizes source MFS wallets (`MFS`) and ignores
     *   destination bank hints.
     */
    fun matchAccount(
        accounts: List<AccountEntity>,
        providerHint: String,
        accountLast4Hint: String = "",
        currencyCode: String = "BDT",
        allowCurrencyFallback: Boolean = true,
        transferFlow: ReceiptTransferFlow = ReceiptTransferFlow.GENERAL_SLIP,
        sourceAccountHint: String = "",
        destinationAccountHint: String = "",
        merchantOrTitleHint: String = ""
    ): MatchedAccountResult {
        if (accounts.isEmpty()) {
            return MatchedAccountResult(
                account = null,
                isAutoMatched = false,
                matchReasonEn = "No wallet or card added yet",
                matchReasonBn = "এখনো কোনো ওয়ালেট বা কার্ড যোগ করা হয়নি"
            )
        }

        val expectsBankOrCardSource = transferFlow == ReceiptTransferFlow.BANK_TO_MFS ||
            transferFlow == ReceiptTransferFlow.BANK_TO_BANK ||
            transferFlow == ReceiptTransferFlow.INTERNATIONAL_REMITTANCE
        val expectsMfsSource = transferFlow == ReceiptTransferFlow.MFS_TO_MFS ||
            transferFlow == ReceiptTransferFlow.MFS_CASH_OUT ||
            transferFlow == ReceiptTransferFlow.MFS_BANGLA_QR ||
            transferFlow == ReceiptTransferFlow.MFS_PAY_BILL

        val hasBankOrCardAccount = accounts.any {
            it.type == com.example.data.model.AccountType.DEBIT_BANK ||
                it.type == com.example.data.model.AccountType.CREDIT_CARD
        }
        val hasMfsAccount = accounts.any { it.type == com.example.data.model.AccountType.MFS }

        val eligibleAccounts = when {
            expectsBankOrCardSource && hasBankOrCardAccount -> accounts.filter {
                it.type == com.example.data.model.AccountType.DEBIT_BANK ||
                    it.type == com.example.data.model.AccountType.CREDIT_CARD
            }
            expectsMfsSource && hasMfsAccount -> accounts.filter {
                it.type == com.example.data.model.AccountType.MFS
            }
            else -> accounts
        }

        val destLast4 = Regex("\\d{4}").findAll(toAsciiDigits(destinationAccountHint))
            .lastOrNull()?.value.orEmpty()
        val sourceHintLast4 = Regex("\\d{4}").findAll(toAsciiDigits(sourceAccountHint))
            .lastOrNull()?.value.orEmpty()
        val rawHintLast4 = Regex("\\d{4}").findAll(toAsciiDigits(accountLast4Hint))
            .lastOrNull()?.value.orEmpty()
        val cleanLast4 = when {
            sourceHintLast4.isNotBlank() -> sourceHintLast4
            rawHintLast4.isNotBlank() &&
                !(expectsBankOrCardSource && destLast4.isNotBlank() && rawHintLast4 == destLast4) -> rawHintLast4
            else -> ""
        }

        val normSourceHint = normalizeForMatch(sourceAccountHint)
        val normProviderHint = normalizeForMatch(providerHint)
        val normDestHint = normalizeForMatch(destinationAccountHint)
        val normMerchantHint = normalizeForMatch(merchantOrTitleHint)

        val sourceCanonicalKey = resolveCanonicalProviderKey(normSourceHint)
        val providerCanonicalKey = resolveCanonicalProviderKey(normProviderHint)
        val destCanonicalKey = resolveCanonicalProviderKey(normDestHint)
        val merchantCanonicalKey = resolveCanonicalProviderKey(normMerchantHint)

        val providerIsDestinationMfs = expectsBankOrCardSource && (
            (providerCanonicalKey != null && providerCanonicalKey in mobileWalletProviders) ||
                (destCanonicalKey != null && providerCanonicalKey == destCanonicalKey)
            )
        val providerIsDestinationBank = expectsMfsSource && (
            (providerCanonicalKey != null && providerCanonicalKey !in mobileWalletProviders) ||
                (destCanonicalKey != null && providerCanonicalKey == destCanonicalKey)
            )

        val effectiveSourceRaw = when {
            normSourceHint.isNotBlank() -> sourceAccountHint
            normProviderHint.isNotBlank() && !providerIsDestinationMfs && !providerIsDestinationBank -> providerHint
            expectsBankOrCardSource && merchantCanonicalKey != null && merchantCanonicalKey !in mobileWalletProviders -> merchantOrTitleHint
            expectsMfsSource && merchantCanonicalKey != null && merchantCanonicalKey in mobileWalletProviders -> merchantOrTitleHint
            else -> ""
        }
        val normProvider = normalizeForMatch(effectiveSourceRaw)
        val canonicalProviderKey = when {
            sourceCanonicalKey != null &&
                !(expectsBankOrCardSource && sourceCanonicalKey in mobileWalletProviders) &&
                !(expectsMfsSource && sourceCanonicalKey !in mobileWalletProviders) -> sourceCanonicalKey
            !providerIsDestinationMfs && !providerIsDestinationBank && providerCanonicalKey != null -> providerCanonicalKey
            expectsBankOrCardSource && merchantCanonicalKey != null && merchantCanonicalKey !in mobileWalletProviders -> merchantCanonicalKey
            expectsMfsSource && merchantCanonicalKey != null && merchantCanonicalKey in mobileWalletProviders -> merchantCanonicalKey
            else -> resolveCanonicalProviderKey(normProvider)
        }
        val normCurrency = if (currencyCode.isBlank()) "" else normalizeCurrencyCode(currencyCode)

        data class Candidate(
            val account: AccountEntity,
            val score: Int,
            val matchedByLast4: Boolean,
            val matchedByProvider: Boolean,
            val matchedByCurrency: Boolean
        )

        val candidates = eligibleAccounts.map { acc ->
            val accLast4 = Regex("\\d{4}").findAll(toAsciiDigits(acc.accountNumberLast4))
                .lastOrNull()?.value.orEmpty()
            val accSearchText = normalizeForMatch("${acc.name} ${acc.bankOrProvider} ${acc.cardNetwork}")
            val accCanonicalKey = resolveCanonicalProviderKey(accSearchText)

            val last4Match = cleanLast4.isNotBlank() && accLast4 == cleanLast4
            val providerMatch = normProvider.isNotBlank() && (
                (canonicalProviderKey != null && canonicalProviderKey == accCanonicalKey) ||
                    accSearchText.contains(normProvider) ||
                    (acc.bankOrProvider.isNotBlank() && normProvider.contains(normalizeForMatch(acc.bankOrProvider))) ||
                    (acc.name.isNotBlank() && normProvider.contains(normalizeForMatch(acc.name))) ||
                    matchesInternationalCatalog(normProvider, accSearchText)
                )
            val currencyMatch = acc.currencyCode.equals(normCurrency, ignoreCase = true)

            var score = 0
            if (last4Match) score += 120
            if (providerMatch) score += 70
            if (currencyMatch) score += 20
            if (expectsBankOrCardSource && (acc.type == com.example.data.model.AccountType.DEBIT_BANK || acc.type == com.example.data.model.AccountType.PREPAID_CARD)) score += 10
            if (expectsMfsSource && acc.type.isWallet) score += 10

            Candidate(
                account = acc,
                score = score,
                matchedByLast4 = last4Match,
                matchedByProvider = providerMatch,
                matchedByCurrency = currencyMatch
            )
        }

        val best = candidates.maxByOrNull { it.score }
        if (best != null && (best.matchedByLast4 || best.matchedByProvider)) {
            val label = effectiveSourceRaw.ifBlank { best.account.name }
            val reasonEn = when {
                best.matchedByLast4 && best.matchedByProvider ->
                    "Auto-matched: ${best.account.name} (•••• ${cleanLast4})"
                best.matchedByLast4 ->
                    "Auto-matched by card •••• $cleanLast4"
                else ->
                    "Auto-matched: $label → ${best.account.name}"
            }
            val reasonBn = when {
                best.matchedByLast4 && best.matchedByProvider ->
                    "স্বয়ংক্রিয়ভাবে মিলেছে: ${best.account.name} (•••• ${cleanLast4})"
                best.matchedByLast4 ->
                    "কার্ড নম্বর •••• $cleanLast4 দিয়ে মিলেছে"
                else ->
                    "স্বয়ংক্রিয়ভাবে মিলেছে: ${best.account.name}"
            }
            return MatchedAccountResult(
                account = best.account,
                isAutoMatched = true,
                matchReasonEn = reasonEn,
                matchReasonBn = reasonBn
            )
        }

        // Secondary fallback: match by currency & transfer-source account type (e.g., Bank->MFS BDT -> TBL Salary)
        if (allowCurrencyFallback && normCurrency.isNotBlank()) {
            val currencyMatched = eligibleAccounts.firstOrNull {
                it.currencyCode.equals(normCurrency, ignoreCase = true) &&
                    (!expectsBankOrCardSource || it.type == com.example.data.model.AccountType.DEBIT_BANK || it.type == com.example.data.model.AccountType.PREPAID_CARD)
            } ?: eligibleAccounts.firstOrNull {
                it.currencyCode.equals(normCurrency, ignoreCase = true)
            } ?: accounts.firstOrNull {
                it.currencyCode.equals(normCurrency, ignoreCase = true)
            }
            if (currencyMatched != null) {
                val cleanBadge = AppCurrency.fromCode(normCurrency).cleanBadgeLabel()
                return MatchedAccountResult(
                    account = currencyMatched,
                    isAutoMatched = true,
                    matchReasonEn = "Matched $cleanBadge wallet: ${currencyMatched.name}",
                    matchReasonBn = "$cleanBadge ওয়ালেট মিলেছে: ${currencyMatched.name}"
                )
            }
        }

        val fallback = eligibleAccounts.firstOrNull() ?: accounts.first()
        return MatchedAccountResult(
            account = fallback,
            isAutoMatched = false,
            matchReasonEn = "No exact match — select card/wallet below",
            matchReasonBn = "সরাসরি মেলেনি — নিচ থেকে সঠিক কার্ড/ওয়ালেট বাছাই করুন"
        )
    }

    /**
     * Matches an extracted destination/recipient hint (e.g., "DBBL A/C •••• 7788", "bKash")
     * against the user's own accounts (excluding [excludeAccountId]) so internal transfers
     * between own wallets/cards auto-populate both From and To accounts seamlessly.
     */
    fun matchDestinationAccount(
        accounts: List<AccountEntity>,
        destinationHint: String,
        excludeAccountId: Long
    ): AccountEntity? {
        if (destinationHint.isBlank()) return null
        val eligible = accounts.filter { it.id != excludeAccountId }
        if (eligible.isEmpty()) return null
        val last4 = Regex("\\d{4}").findAll(toAsciiDigits(destinationHint)).lastOrNull()?.value.orEmpty()
        val res = matchAccount(
            accounts = eligible,
            providerHint = destinationHint,
            accountLast4Hint = last4,
            currencyCode = "",
            allowCurrencyFallback = false
        )
        return res.takeIf { it.isAutoMatched }?.account
    }

    private fun resolveCanonicalProviderKey(normalizedText: String): String? {
        if (normalizedText.isBlank()) return null
        for ((canonical, aliases) in providerAliases) {
            if (aliases.any { alias -> matchesToken(normalizedText, alias) }) {
                return canonical
            }
        }
        return null
    }

    private fun matchesInternationalCatalog(normProvider: String, accSearchText: String): Boolean {
        return InternationalBankCatalog.all.any { bank ->
            val en = normalizeForMatch(bank.en)
            val bn = normalizeForMatch(bank.bn)
            val code = normalizeForMatch(bank.shortCode)
            val providerHitsBank = matchesToken(normProvider, code) ||
                normProvider.contains(en) ||
                (bn.isNotBlank() && normProvider.contains(bn))
            val accountHitsBank = matchesToken(accSearchText, code) ||
                accSearchText.contains(en) ||
                (bn.isNotBlank() && accSearchText.contains(bn))
            providerHitsBank && accountHitsBank
        }
    }

    private val mobileWalletProviders = setOf(
        "bkash", "nagad", "rocket", "upay", "tap", "ok wallet", "mcash",
        "surecash", "islamic wallet", "stc pay", "urpay"
    )

    private val trxIdExtractRegex = Regex(
        """(?:trx\s*id|txn\s*id|transaction\s*(?:id|no\.?|number|#)|trans\s*id|ট্রানজেকশন\s*আইডি)\s*[:#.-]?\s*([A-Za-z0-9][A-Za-z0-9_-]{4,31})""",
        RegexOption.IGNORE_CASE
    )

    private val refIdExtractRegex = Regex(
        """(?:reference\s*(?:no\.?|number|id|#)?|ref\.?\s*(?:no\.?|number|id|#)?|approval\s*(?:code|no\.?|#)?|auth\s*(?:code|no\.?)|রেফারেন্স\s*(?:নম্বর|নং|আইডি)?)\s*[:#.-]?\s*([A-Za-z0-9][A-Za-z0-9_-]{4,31})""",
        RegexOption.IGNORE_CASE
    )

    private val existingPrefixRegex = Regex(
        """^(?:trx\s*id|txn\s*id|ref(?:erence)?(?:\s*no\.?)?|রেফারেন্স)\s*[:#-]\s*""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Extracts either a Transaction ID (`TrxID`) or Reference Number (`Ref` / `Reference No`)
     * from raw receipt or transfer slip text. Ensures the captured token contains at least one
     * digit so label words like "No" or "Number" are never captured falsely.
     */
    fun extractReferenceInfo(rawText: String): ParsedReferenceId? {
        val ascii = toAsciiDigits(rawText)
        trxIdExtractRegex.findAll(ascii).firstOrNull { match ->
            val token = match.groupValues.getOrNull(1).orEmpty().trim()
            isPlausibleIdentifierToken(token)
        }?.let { match ->
            return ParsedReferenceId(
                id = match.groupValues[1].trim(),
                kind = ReferenceIdKind.TRX_ID
            )
        }
        refIdExtractRegex.findAll(ascii).firstOrNull { match ->
            val token = match.groupValues.getOrNull(1).orEmpty().trim()
            isPlausibleIdentifierToken(token)
        }?.let { match ->
            return ParsedReferenceId(
                id = match.groupValues[1].trim(),
                kind = ReferenceIdKind.REF
            )
        }
        return null
    }

    private fun isPlausibleIdentifierToken(token: String): Boolean {
        if (token.length !in 5..32) return false
        if (token.none { it.isDigit() }) return false
        val lower = token.lowercase(Locale.US)
        if (lower in setOf("number", "reference", "transaction", "approval")) return false
        return true
    }

    /**
     * Determines whether an identifier should be labeled `TrxID:` (e.g., mobile banking wallets
     * or receipts explicitly naming TrxID) or `Ref:` (e.g., bank transfers, wire slips, POS).
     */
    fun resolveReferenceKind(
        referenceId: String,
        explicitType: String = "",
        providerHint: String = "",
        contextText: String = ""
    ): ReferenceIdKind {
        val normType = explicitType.trim().uppercase(Locale.US)
        when {
            normType == "REF" || normType.contains("REFERENCE") || normType == "APPROVAL" ->
                return ReferenceIdKind.REF
            normType == "TRX_ID" || normType == "TRXID" || normType == "TXN_ID" || normType.contains("TRANSACTION") ->
                return ReferenceIdKind.TRX_ID
        }

        val lowerRawRef = referenceId.trim().lowercase(Locale.US)
        if (lowerRawRef.startsWith("ref:") || lowerRawRef.startsWith("reference")) {
            return ReferenceIdKind.REF
        }
        if (lowerRawRef.startsWith("trxid:") || lowerRawRef.startsWith("trx id")) {
            return ReferenceIdKind.TRX_ID
        }

        if (contextText.isNotBlank()) {
            val lowerCtx = contextText.lowercase(Locale.US)
            val hasExplicitTrx = lowerCtx.contains("trxid") || lowerCtx.contains("trx id") ||
                lowerCtx.contains("txnid") || lowerCtx.contains("transaction id")
            val hasExplicitRef = lowerCtx.contains("reference no") || lowerCtx.contains("ref no") ||
                lowerCtx.contains("ref:") || lowerCtx.contains("reference:") || lowerCtx.contains("ref #")
            if (hasExplicitRef && !hasExplicitTrx) return ReferenceIdKind.REF
            if (hasExplicitTrx && !hasExplicitRef) return ReferenceIdKind.TRX_ID
        }

        val canonicalProvider = resolveCanonicalProviderKey(normalizeForMatch(providerHint))
        if (canonicalProvider != null && canonicalProvider in mobileWalletProviders) {
            return ReferenceIdKind.TRX_ID
        }
        if (canonicalProvider != null) {
            return ReferenceIdKind.REF
        }
        return ReferenceIdKind.REF
    }

    fun stripReferencePrefix(referenceId: String): String =
        referenceId.trim().replace(existingPrefixRegex, "").trim()

    fun formatReferenceTag(referenceId: String, kind: ReferenceIdKind): String {
        val cleanId = stripReferencePrefix(referenceId)
        if (cleanId.isBlank()) return ""
        return when (kind) {
            ReferenceIdKind.TRX_ID -> "TrxID: $cleanId"
            ReferenceIdKind.REF -> "Ref: $cleanId"
        }
    }

    fun formatReferencePreviewLabel(
        referenceId: String,
        kind: ReferenceIdKind,
        language: AppLanguage
    ): String {
        val cleanId = stripReferencePrefix(referenceId)
        if (cleanId.isBlank()) return ""
        return when (kind) {
            ReferenceIdKind.TRX_ID -> "TrxID: $cleanId"
            ReferenceIdKind.REF -> if (language.isBangla) "রেফারেন্স • Ref: $cleanId" else "Ref: $cleanId"
        }
    }

    /**
     * Parses common receipt/SMS/voucher date-time strings (English, Bangla, or Arabic digits) into
     * epoch millis:
     * - When both date and time are present (including 24-hour "14:23:56" or 12-hour "02:23 PM"),
     *   preserves the exact parsed hour, minute, and second.
     * - When ONLY a date is present (no time printed), applies [fallbackMillis]'s current local
     *   hour/minute/second onto that date instead of defaulting to 12:00 AM.
     * - When ONLY a time is present, applies that exact time onto [fallbackMillis]'s local date.
     */
    fun parseReceiptTimestamp(
        dateLabel: String?,
        fallbackMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): Long? {
        val raw = toAsciiDigits(dateLabel.orEmpty())
            .replace("\u00A0", " ")
            .replace(Regex("\\s+at\\s+", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("(\\d)\\s*,\\s*(\\d{1,2}:\\d{2})"), "$1 $2")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (raw.isBlank()) return null
        val lower = raw.lowercase(Locale.US)
        if (lower == "today" || lower == "আজ") return fallbackMillis
        if (lower == "yesterday" || lower == "গতকাল") {
            return Calendar.getInstance(timeZone).apply {
                timeInMillis = fallbackMillis
                add(Calendar.DAY_OF_MONTH, -1)
            }.timeInMillis
        }

        fun parseExact(pattern: String): java.util.Date? {
            val pos = ParsePosition(0)
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    isLenient = false
                    this.timeZone = timeZone
                }.parse(raw, pos)
            }.getOrNull()
            return if (parsed != null && pos.index == raw.length) parsed else null
        }

        val dateTimePatterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd'T'HH:mm",
            "yyyy-MM-dd hh:mm:ss a",
            "yyyy-MM-dd hh:mm a",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd HH:mm",
            "yyyy/MM/dd hh:mm:ss a",
            "yyyy/MM/dd hh:mm a",
            "yyyy/MM/dd HH:mm:ss",
            "yyyy/MM/dd HH:mm",
            "dd/MM/yyyy hh:mm:ss a",
            "dd/MM/yyyy hh:mm a",
            "dd/MM/yyyy HH:mm:ss",
            "dd/MM/yyyy HH:mm",
            "dd-MM-yyyy hh:mm:ss a",
            "dd-MM-yyyy hh:mm a",
            "dd-MM-yyyy HH:mm:ss",
            "dd-MM-yyyy HH:mm",
            "dd.MM.yyyy hh:mm:ss a",
            "dd.MM.yyyy hh:mm a",
            "dd.MM.yyyy HH:mm:ss",
            "dd.MM.yyyy HH:mm",
            "dd MMM yyyy hh:mm:ss a",
            "dd MMM yyyy hh:mm a",
            "dd MMM yyyy HH:mm:ss",
            "dd MMM yyyy HH:mm",
            "MMM dd, yyyy hh:mm:ss a",
            "MMM dd, yyyy hh:mm a",
            "MMM dd, yyyy HH:mm:ss",
            "MMM dd, yyyy HH:mm",
            "dd/MM/yy hh:mm:ss a",
            "dd/MM/yy hh:mm a",
            "dd/MM/yy HH:mm:ss",
            "dd/MM/yy HH:mm"
        )
        for (pattern in dateTimePatterns) {
            parseExact(pattern)?.let { return it.time }
        }

        // Date-only patterns: preserve current local hour/minute/second from fallbackMillis instead of 12:00 AM
        val dateOnlyPatterns = listOf(
            "yyyy-MM-dd",
            "yyyy/MM/dd",
            "dd/MM/yyyy",
            "dd-MM-yyyy",
            "dd.MM.yyyy",
            "dd MMM yyyy",
            "MMM dd, yyyy",
            "dd/MM/yy",
            "dd-MM-yy"
        )
        for (pattern in dateOnlyPatterns) {
            val parsed = parseExact(pattern)
            if (parsed != null) {
                val dateCal = Calendar.getInstance(timeZone).apply { time = parsed }
                return mergeLocalDatePreservingTime(
                    year = dateCal.get(Calendar.YEAR),
                    monthZeroBased = dateCal.get(Calendar.MONTH),
                    dayOfMonth = dateCal.get(Calendar.DAY_OF_MONTH),
                    existingTimestampMillis = fallbackMillis,
                    timeZone = timeZone
                )
            }
        }

        // Time-only patterns (e.g., "14:23:56", "14:23", "02:23 PM"): apply onto fallbackMillis date
        val timeOnlyPatterns = listOf(
            "hh:mm:ss a",
            "hh:mm a",
            "HH:mm:ss",
            "HH:mm"
        )
        for (pattern in timeOnlyPatterns) {
            val parsed = parseExact(pattern)
            if (parsed != null) {
                val timeCal = Calendar.getInstance(timeZone).apply { time = parsed }
                return Calendar.getInstance(timeZone).apply {
                    timeInMillis = fallbackMillis
                    set(Calendar.HOUR_OF_DAY, timeCal.get(Calendar.HOUR_OF_DAY))
                    set(Calendar.MINUTE, timeCal.get(Calendar.MINUTE))
                    set(Calendar.SECOND, timeCal.get(Calendar.SECOND))
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis
            }
        }

        return null
    }

    /**
     * Merges a Material 3 DatePicker UTC midnight selection with an existing local timestamp's
     * hour/minute/second so selecting a date never shifts across days or resets time to 12:00 AM.
     */
    fun mergeUtcPickerDatePreservingLocalTime(
        utcPickerDateMillis: Long,
        existingLocalTimestampMillis: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): Long {
        val utcCal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            timeInMillis = utcPickerDateMillis
        }
        return mergeLocalDatePreservingTime(
            year = utcCal.get(Calendar.YEAR),
            monthZeroBased = utcCal.get(Calendar.MONTH),
            dayOfMonth = utcCal.get(Calendar.DAY_OF_MONTH),
            existingTimestampMillis = existingLocalTimestampMillis,
            timeZone = timeZone
        )
    }

    fun mergeLocalDatePreservingTime(
        year: Int,
        monthZeroBased: Int,
        dayOfMonth: Int,
        existingTimestampMillis: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): Long {
        return Calendar.getInstance(timeZone).apply {
            timeInMillis = existingTimestampMillis
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, monthZeroBased)
            set(Calendar.DAY_OF_MONTH, dayOfMonth)
        }.timeInMillis
    }

    fun mergeLocalTimePreservingDate(
        hourOfDay: Int,
        minute: Int,
        existingTimestampMillis: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): Long {
        return Calendar.getInstance(timeZone).apply {
            timeInMillis = existingTimestampMillis
            set(Calendar.HOUR_OF_DAY, hourOfDay.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    fun isSameLocalDay(
        firstMillis: Long,
        secondMillis: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): Boolean {
        val c1 = Calendar.getInstance(timeZone).apply { timeInMillis = firstMillis }
        val c2 = Calendar.getInstance(timeZone).apply { timeInMillis = secondMillis }
        return c1.get(Calendar.YEAR) == c2.get(Calendar.YEAR) &&
            c1.get(Calendar.DAY_OF_YEAR) == c2.get(Calendar.DAY_OF_YEAR)
    }

    fun toAsciiDigits(input: String): String = buildString(input.length) {
        for (ch in input) {
            append(
                when (ch) {
                    in '০'..'৯' -> ('0'.code + (ch.code - '০'.code)).toChar()
                    in '٠'..'٩' -> ('0'.code + (ch.code - '٠'.code)).toChar()
                    else -> ch
                }
            )
        }
    }

    private fun normalizeForMatch(input: String): String =
        toAsciiDigits(input)
            .lowercase(Locale.US)
            .replace(Regex("\\s+"), " ")
            .trim()
}

/**
 * Ensures temporary camera-captured receipt images live strictly in app cache (`cacheDir/receipts`)
 * and are deleted automatically after preview/save/dismiss so zero duplicate photos accumulate.
 * Never deletes user-selected gallery URIs.
 */
object TempReceiptImageCleaner {

    private const val RECEIPTS_CACHE_SUBDIR = "receipts"

    fun receiptCacheDir(context: Context): File =
        File(context.cacheDir, RECEIPTS_CACHE_SUBDIR).apply { mkdirs() }

    fun createTempCaptureFileAndUri(context: Context): Pair<File, Uri> {
        val dir = receiptCacheDir(context)
        val file = File(dir, "receipt_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return file to uri
    }

    fun deleteFileQuietly(file: File?) {
        if (file == null) return
        runCatching {
            if (file.exists()) file.delete()
        }
    }

    /**
     * Deletes a URI ONLY if it belongs to this app's FileProvider receipt cache directory.
     */
    fun deleteTempUriIfOwned(context: Context, uri: Uri?) {
        if (uri == null) return
        val expectedAuthority = "${context.packageName}.fileprovider"
        if (uri.authority != expectedAuthority) return
        val fileName = uri.lastPathSegment ?: return
        val target = File(receiptCacheDir(context), fileName)
        deleteFileQuietly(target)
    }

    /**
     * Cleans all temporary camera capture files in `cacheDir/receipts`, optionally sparing one active file.
     */
    fun cleanupAllTempReceipts(context: Context, keepFileName: String? = null) {
        runCatching {
            val dir = File(context.cacheDir, RECEIPTS_CACHE_SUBDIR)
            if (!dir.exists() || !dir.isDirectory) return
            dir.listFiles()?.forEach { child ->
                if (child.isFile && child.name != keepFileName) {
                    child.delete()
                }
            }
        }
    }
}
