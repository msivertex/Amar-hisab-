package com.example.data.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.data.model.AppCurrency
import com.example.data.model.BuiltInCategoriesCatalog
import com.example.data.model.ExpenseCategory
import com.example.data.model.ManagedCategoryItem
import com.example.data.model.ReceiptDocumentKind
import com.example.data.model.ReceiptScanResult
import com.example.data.model.TransactionType
import com.example.localization.AppLanguage
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import kotlin.coroutines.resume

private const val TAG = "LocalReceiptParser"

/**
 * On-device ML Kit OCR + deterministic receipt/voucher text parser.
 * Focuses primarily on extracting the **Total Amount** and **Currency** (KWD/KD, BDT/৳, SAR,
 * EUR, AED, QAR, MYR, GBP, USD, INR), plus merchant name, direction (Money In vs Money Out),
 * wallet/bank provider, fee, TrxID, and date — ensuring Receipt Scan works reliably even when
 * cloud AI is unavailable or blocked.
 */
object LocalReceiptTextParser {

    private val totalLineKeywords = listOf(
        "grand total", "net total", "net payable", "total payable", "total paid", "amount paid",
        "total amount", "net amount", "amount due", "total due", "final total", "payable amount",
        "total", "amount", "paid", "payable", "sale", "sum", "সর্বমোট", "মোট প্রদেয়", "মোট টাকা", "মোট"
    )

    private val subtotalOrNonFinalAmountKeywords = listOf(
        "sub total", "subtotal", "sub-total", "item total", "items total", "merchandise total",
        "change", "change due", "cash tendered", "tendered", "cash given", "discount", "you saved",
        "saving", "savings", "rounding", "round off", "unit price", "rate", "সাবটোটাল", "ফেরত"
    )

    private val feeLineKeywords = listOf(
        "fee", "charge", "service charge", "vat", "tax", "commission", "delivery charge", "ফি", "চার্জ"
    )

    private val ignoredAmountLineKeywords = listOf(
        "balance", "avail", "available", "remaining", "limit", "trx", "ref", "auth",
        "account", "card", "phone", "mobile", "tel", "invoice", "receipt", "order",
        "qty", "date", "time", "table", "guest", "ব্যালেন্স"
    )

    /**
     * Runs on-device ML Kit Text Recognition on [bitmap] and parses the recognized text.
     * Returns null if OCR throws or produces no readable text.
     */
    suspend fun scanBitmapLocally(
        bitmap: Bitmap,
        defaultCurrencyCode: String = "BDT",
        managedCategories: List<ManagedCategoryItem> = BuiltInCategoriesCatalog.all,
        language: AppLanguage = AppLanguage.BN
    ): ReceiptScanResult? {
        val rawText = recognizeTextOnDevice(bitmap)
        if (rawText.isNullOrBlank()) return null
        return parseRawReceiptText(
            rawText = rawText,
            defaultCurrencyCode = defaultCurrencyCode,
            managedCategories = managedCategories,
            language = language
        )
    }

    private suspend fun recognizeTextOnDevice(bitmap: Bitmap): String? =
        suspendCancellableCoroutine { cont ->
            try {
                val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                val inputImage = InputImage.fromBitmap(bitmap, 0)
                recognizer.process(inputImage)
                    .addOnSuccessListener { visionText ->
                        runCatching { recognizer.close() }
                        if (cont.isActive) cont.resume(visionText.text)
                    }
                    .addOnFailureListener { e ->
                        runCatching { recognizer.close() }
                        Log.w(TAG, "On-device ML Kit OCR failed", e)
                        if (cont.isActive) cont.resume(null)
                    }
            } catch (e: Throwable) {
                Log.w(TAG, "ML Kit OCR unavailable in runtime environment", e)
                if (cont.isActive) cont.resume(null)
            }
        }

    /**
     * Pure deterministic receipt/voucher text parser (unit-testable on JVM without ML Kit native libs).
     * Returns null only when no positive numeric total amount can be extracted.
     */
    fun parseRawReceiptText(
        rawText: String,
        defaultCurrencyCode: String = "BDT",
        managedCategories: List<ManagedCategoryItem> = BuiltInCategoriesCatalog.all,
        language: AppLanguage = AppLanguage.BN
    ): ReceiptScanResult? {
        val asciiText = ReceiptVoucherMatcher.toAsciiDigits(rawText)
        val lines = asciiText.lines().map { it.trim() }.filter { it.isNotBlank() }
        if (lines.isEmpty()) return null

        val lowerAll = asciiText.lowercase(Locale.US)

        // 1. Detect Currency (highest priority after Total Amount)
        val currencyCode = detectCurrencyFromReceipt(rawText, lowerAll, defaultCurrencyCode)

        // 2. Detect Final Payable Total Amount (Grand Total / Net Payable beats Subtotals & item lines)
        val totalAmount = extractTotalAmount(lines) ?: return null

        // 3. Detect separate fee/charge if present
        val feeAmount = extractFeeAmount(lines, totalAmount)

        // 4. Detect provider (bKash, Nagad, Rocket, KFH, DBBL, Trust Bank, etc.)
        val providerHint = detectProvider(lowerAll)

        // 5. Detect transaction direction (Money In vs Money Out)
        val detectedKeyword = detectActionKeyword(lowerAll)
        val txType = ReceiptVoucherMatcher.classifyTransactionDirection(
            detectedKeyword = detectedKeyword,
            merchantName = lines.take(4).joinToString(" "),
            itemsSummary = asciiText.take(400)
        )

        // 6. Detect Reference / TrxID, Invoice/Receipt No, Card Last-4, Source/Destination & Date + Time
        val refInfo = ReceiptVoucherMatcher.extractReferenceInfo(asciiText)
        val refId = refInfo?.id.orEmpty()
        val refKind = refInfo?.kind ?: ReceiptVoucherMatcher.resolveReferenceKind(
            referenceId = refId,
            providerHint = providerHint,
            contextText = asciiText
        )
        val invoiceOrReceiptNo = extractInvoiceOrReceiptNo(asciiText, refId)
        val last4 = extractCardLast4(asciiText)
        val sourceAccountHint = extractSourceAccountHint(lines, providerHint, last4)
        val destinationAccountHint = extractDestinationAccountHint(lines)

        // 7. Step-1 Receipt Archetype Detection (Bank/Transfer vs Retail/Dining Expense vs Sale/Income)
        val documentKind = ReceiptVoucherMatcher.classifyReceiptDocumentKind(
            rawText = asciiText,
            transactionType = txType,
            providerHint = providerHint,
            referenceId = refId,
            sourceAccountHint = sourceAccountHint,
            destinationAccountHint = destinationAccountHint
        )

        // 8. Extract type-aware merchant / store / buyer / recipient name
        val merchant = when (documentKind) {
            ReceiptDocumentKind.SALE_INCOME_RECEIPT ->
                extractBuyerOrCustomerName(lines).ifBlank { extractMerchantName(lines, providerHint) }
            ReceiptDocumentKind.BANK_TRANSFER_SLIP ->
                extractMerchantName(lines, providerHint)
            ReceiptDocumentKind.RETAIL_DINING_EXPENSE ->
                extractMerchantName(lines, providerHint)
        }

        val dateLabel = extractDateTimeLabel(asciiText) ?: "Today"
        val parsedTimestamp = ReceiptVoucherMatcher.parseReceiptTimestamp(dateLabel)
        val narrationDetails = extractNarrationDetails(
            lines = lines,
            merchant = merchant,
            providerHint = providerHint,
            refId = refId
        )
        val purchasedItemsSummary = if (documentKind != ReceiptDocumentKind.BANK_TRANSFER_SLIP) {
            extractConciseItemsSummary(lines, merchant)
        } else {
            ""
        }

        val detectedCat = UnifiedCategoryDetector.detectCategory(
            text = "$merchant $destinationAccountHint $narrationDetails $purchasedItemsSummary $rawText",
            type = txType,
            managedCategories = managedCategories,
            language = language
        )

        val finalSummary = buildSummary(
            documentKind = documentKind,
            merchant = merchant,
            providerHint = providerHint,
            refId = refId,
            refKind = refKind,
            narrationDetails = narrationDetails,
            invoiceOrReceiptNo = invoiceOrReceiptNo,
            purchasedItemsSummary = purchasedItemsSummary
        )

        return ReceiptScanResult(
            merchantName = merchant,
            amountBdt = totalAmount,
            category = detectedCat.legacyCategory,
            dateLabel = dateLabel,
            itemsSummary = finalSummary,
            transactionType = txType,
            feeAmount = feeAmount,
            currencyCode = currencyCode,
            providerHint = providerHint,
            accountLast4Hint = last4,
            referenceId = refId,
            referenceType = if (refId.isNotBlank()) refKind.name else "",
            timestampMillis = parsedTimestamp,
            detectedDirectionKeyword = detectedKeyword,
            isLocalFallback = true,
            managedCategoryId = detectedCat.managedCategory.id,
            managedCategoryLabel = detectedCat.managedCategory.label(language),
            documentKind = documentKind,
            sourceAccountHint = sourceAccountHint,
            destinationAccountHint = destinationAccountHint,
            narrationPurpose = narrationDetails,
            invoiceOrReceiptNo = invoiceOrReceiptNo,
            purchasedItemsSummary = purchasedItemsSummary
        )
    }

    private fun detectCurrencyFromReceipt(
        rawText: String,
        lowerAll: String,
        defaultCurrencyCode: String
    ): String {
        return when {
            Regex("(?<![a-z])(kwd|kd)(?![a-z])").containsMatchIn(lowerAll) ||
                lowerAll.contains("kuwaiti dinar") || rawText.contains("د.ك") || rawText.contains("দিনার") -> "KWD"
            Regex("(?<![a-z])(sar|sr)(?![a-z])").containsMatchIn(lowerAll) ||
                lowerAll.contains("saudi riyal") || rawText.contains("ر.س") -> "SAR"
            Regex("(?<![a-z])(aed|dhs)(?![a-z])").containsMatchIn(lowerAll) ||
                lowerAll.contains("dirham") || rawText.contains("د.إ") -> "AED"
            Regex("(?<![a-z])(qar|qr)(?![a-z])").containsMatchIn(lowerAll) ||
                lowerAll.contains("qatari") -> "QAR"
            Regex("(?<![a-z])(myr|rm)(?![a-z])").containsMatchIn(lowerAll) ||
                lowerAll.contains("ringgit") -> "MYR"
            rawText.contains("€") || Regex("(?<![a-z])eur(?![a-z])").containsMatchIn(lowerAll) -> "EUR"
            rawText.contains("£") || Regex("(?<![a-z])gbp(?![a-z])").containsMatchIn(lowerAll) -> "GBP"
            rawText.contains("$") || Regex("(?<![a-z])usd(?![a-z])").containsMatchIn(lowerAll) -> "USD"
            rawText.contains("₹") || Regex("(?<![a-z])inr(?![a-z])").containsMatchIn(lowerAll) -> "INR"
            rawText.contains("৳") || Regex("(?<![a-z])(bdt|tk|taka)(?![a-z])").containsMatchIn(lowerAll) ||
                rawText.contains("টাকা") -> "BDT"
            else -> AppCurrency.fromCode(defaultCurrencyCode).code
        }
    }

    private fun extractTotalAmount(lines: List<String>): Double? {
        // Priority 1: Explicit final total lines (Grand Total / Net Payable / Total Paid strictly outrank Subtotal & item lines)
        var bestTotalScore = -1
        var bestTotalValue: Double? = null

        lines.forEachIndexed { idx, line ->
            val lower = line.lowercase(Locale.US)
            val isSubtotalOrNonFinal = subtotalOrNonFinalAmountKeywords.any { lower.contains(it) }
            if (isSubtotalOrNonFinal) {
                return@forEachIndexed
            }
            if (ignoredAmountLineKeywords.any { lower.contains(it) } &&
                !totalLineKeywords.any { lower.contains(it) }
            ) {
                return@forEachIndexed
            }

            val numsOnLine = extractNumbersFromLine(line)
            val candidateValue = numsOnLine.lastOrNull()
                ?: lines.getOrNull(idx + 1)?.let { next ->
                    if (totalLineKeywords.any { lower.contains(it) }) extractNumbersFromLine(next).firstOrNull() else null
                }

            if (candidateValue != null && candidateValue > 0.0) {
                val score = when {
                    lower.contains("grand total") || lower.contains("net total") ||
                        lower.contains("net payable") || lower.contains("total payable") ||
                        lower.contains("total paid") || lower.contains("final total") ||
                        lower.contains("payable amount") || lower.contains("amount due") ||
                        lower.contains("সর্বমোট") || lower.contains("মোট প্রদেয়") -> 140 + idx
                    lower.contains("total amount") || lower.contains("net amount") ||
                        lower.contains("total due") || lower.contains("মোট টাকা") -> 115 + idx
                    lower.contains("total") || lower.contains("মোট") -> 95 + idx
                    lower.contains("amount") || lower.contains("paid") || lower.contains("sale") -> 65 + idx
                    hasCurrencySymbolOrCode(line) && !feeLineKeywords.any { lower.contains(it) } -> 40 + idx
                    else -> -1
                }
                if (score > bestTotalScore) {
                    bestTotalScore = score
                    bestTotalValue = candidateValue
                }
            }
        }

        if (bestTotalValue != null) return bestTotalValue

        // Priority 2: Largest plausible non-phone/non-date decimal or numeric value
        return lines
            .filterNot { line ->
                val l = line.lowercase(Locale.US)
                ignoredAmountLineKeywords.any { l.contains(it) } ||
                    feeLineKeywords.any { l.contains(it) } ||
                    subtotalOrNonFinalAmountKeywords.any { l.contains(it) }
            }
            .flatMap { extractNumbersFromLine(it) }
            .filter { it in 0.05..50_000_000.0 }
            .maxOrNull()
    }

    private fun extractFeeAmount(lines: List<String>, totalAmount: Double): Double {
        for (line in lines) {
            val lower = line.lowercase(Locale.US)
            if (feeLineKeywords.any { lower.contains(it) } && !lower.contains("total")) {
                val fee = extractNumbersFromLine(line).lastOrNull()
                if (fee != null && fee > 0.0 && fee < totalAmount) {
                    return fee
                }
            }
        }
        return 0.0
    }

    private fun extractNumbersFromLine(line: String): List<Double> {
        // Strip dates, times, card masks, and long phone/account IDs (8+ continuous digits)
        val cleaned = line
            .replace(Regex("\\b\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}\\b"), " ")
            .replace(Regex("\\b\\d{4}[/-]\\d{1,2}[/-]\\d{1,2}\\b"), " ")
            .replace(Regex("\\b\\d{1,2}:\\d{2}(?::\\d{2})?\\b"), " ")
            .replace(Regex("[*xX•]{2,}\\s*\\d{4}"), " ")
            .replace(Regex("\\b\\d{8,}\\b"), " ")

        val regex = Regex("(\\d{1,3}(?:,\\d{2,3})+(?:\\.\\d{1,3})?|\\d+(?:\\.\\d{1,3})?)")
        return regex.findAll(cleaned)
            .mapNotNull { m ->
                m.value.replace(",", "").toDoubleOrNull()?.takeIf { it > 0.0 && it < 100_000_000.0 }
            }
            .toList()
    }

    private fun hasCurrencySymbolOrCode(line: String): Boolean {
        val lower = line.lowercase(Locale.US)
        return line.contains("৳") || line.contains("$") || line.contains("€") ||
            line.contains("£") || line.contains("₹") ||
            Regex("(?<![a-z])(kd|kwd|bdt|tk|sar|aed|qar|myr|eur|gbp|usd|inr)(?![a-z])").containsMatchIn(lower)
    }

    private fun detectProvider(lowerAll: String): String {
        val providers = listOf(
            "bKash" to listOf("bkash", "b-kash", "বিকাশ"),
            "Nagad" to listOf("nagad", "নগদ"),
            "Rocket" to listOf("rocket", "রকেট"),
            "Upay" to listOf("upay", "উপায়", "উপায়"),
            "Dutch-Bangla Bank" to listOf("dutch-bangla", "dutch bangla", "dbbl", "nexuspay"),
            "Trust Bank" to listOf("trust bank", "tap"),
            "City Bank" to listOf("city bank", "citytouch"),
            "BRAC Bank" to listOf("brac bank", "astha"),
            "Islami Bank" to listOf("islami bank", "ibbl", "cellfin"),
            "KFH" to listOf("kfh", "kuwait finance house"),
            "NBK" to listOf("nbk", "national bank of kuwait"),
            "Gulf Bank" to listOf("gulf bank"),
            "Boubyan" to listOf("boubyan"),
            "Al Rajhi" to listOf("al rajhi", "alrajhi"),
            "stc pay" to listOf("stc pay", "stcpay"),
            "ENBD" to listOf("enbd", "emirates nbd"),
            "QNB" to listOf("qnb", "qatar national bank")
        )
        for ((name, aliases) in providers) {
            if (aliases.any { lowerAll.contains(it) }) return name
        }
        return ""
    }

    private fun detectActionKeyword(lowerAll: String): String {
        val orderedKeywords = listOf(
            "sales invoice", "sale invoice", "payment received", "sold to",
            "cash in", "received money", "add money", "remittance", "deposit",
            "send money", "cash out", "pay bill", "mobile recharge", "payment",
            "wire transfer", "fund transfer", "bank transfer", "transfer",
            "govt ded", "deduction", "sale",
            "বিক্রয় রসিদ", "বিক্রয় রসিদ", "ক্যাশ ইন", "সেন্ড মানি", "ক্যাশ আউট", "পেমেন্ট", "কর্তন"
        )
        return orderedKeywords.firstOrNull { lowerAll.contains(it) }.orEmpty()
    }

    private fun extractMerchantName(lines: List<String>, providerHint: String): String {
        val candidate = lines.take(6).firstOrNull { line ->
            val lower = line.lowercase(Locale.US)
            line.length in 3..52 &&
                !Regex("^[\\d\\s.,:/-]+$").matches(line) &&
                !lower.startsWith("receipt") &&
                !lower.startsWith("tax invoice") &&
                !lower.startsWith("sales invoice") &&
                !lower.startsWith("invoice") &&
                !lower.startsWith("cash memo") &&
                !lower.startsWith("welcome") &&
                !lower.startsWith("date") &&
                !lower.startsWith("time") &&
                !lower.startsWith("tel") &&
                !lower.startsWith("phone") &&
                !lower.startsWith("trx") &&
                !lower.startsWith("ref")
        }
        return candidate ?: providerHint.ifBlank { "Receipt Transaction" }
    }

    private val sourceAccountLabelRegex = Regex(
        """^(?:from(?:\s+account|\s+a/c|\s+card|\s+wallet)?|source(?:\s+account)?|debit\s*(?:account|a/c)|sender(?:\s+account|\s+a/c)?|paid\s+from|হতে|প্রেরক\s*অ্যাকাউন্ট)\s*[:#-]\s*(.+)$""",
        RegexOption.IGNORE_CASE
    )

    private val destinationAccountLabelRegex = Regex(
        """^(?:to(?:\s+account|\s+a/c|\s+card|\s+wallet)?|beneficiary(?:\s+name|\s+account|\s+a/c)?|recipient(?:\s+name|\s+account)?|receiver(?:\s+name|\s+account)?|credit\s*(?:account|a/c)|paid\s+to|destination(?:\s+account)?|প্রাপক(?:\s+অ্যাকাউন্ট|\s+নম্বর)?|গন্তব্য)\s*[:#-]\s*(.+)$""",
        RegexOption.IGNORE_CASE
    )

    private val buyerCustomerLabelRegex = Regex(
        """^(?:buyer(?:\s+name)?|customer(?:\s+name)?|bill\s+to|sold\s+to|client(?:\s+name)?|received\s+from|payer|ক্রেতা(?:\s+নাম)?|গ্রাহক)\s*[:#-]\s*(.+)$""",
        RegexOption.IGNORE_CASE
    )

    private val invoiceNoExtractRegex = Regex(
        """(?:invoice\s*(?:no\.?|number|#)|inv\.?\s*(?:no\.?|#)|receipt\s*(?:no\.?|number|#)|bill\s*(?:no\.?|number|#)|order\s*(?:no\.?|#)|check\s*(?:no\.?|#)|memo\s*(?:no\.?|#)|ইনভয়েস\s*(?:নং|নম্বর)?|বিল\s*(?:নং|নম্বর)?|রসিদ\s*(?:নং|নম্বর)?)\s*[:#.-]?\s*([A-Za-z0-9][A-Za-z0-9/_-]{2,28})""",
        RegexOption.IGNORE_CASE
    )

    private fun extractSourceAccountHint(
        lines: List<String>,
        providerHint: String,
        last4: String
    ): String {
        for (line in lines) {
            val m = sourceAccountLabelRegex.find(line)
            if (m != null) {
                val value = m.groupValues[1].trim()
                if (value.isNotBlank()) return value.take(64)
            }
        }
        return when {
            providerHint.isNotBlank() && last4.isNotBlank() -> "$providerHint •••• $last4"
            last4.isNotBlank() -> "•••• $last4"
            else -> ""
        }
    }

    private fun extractDestinationAccountHint(lines: List<String>): String {
        val parts = mutableListOf<String>()
        for (line in lines) {
            val m = destinationAccountLabelRegex.find(line)
            if (m != null) {
                val value = m.groupValues[1].trim()
                if (value.isNotBlank() && parts.none { it.equals(value, ignoreCase = true) }) {
                    parts.add(value)
                }
            }
        }
        return parts.take(2).joinToString(" • ").take(80)
    }

    private fun extractBuyerOrCustomerName(lines: List<String>): String {
        for (line in lines) {
            val m = buyerCustomerLabelRegex.find(line)
            if (m != null) {
                val value = m.groupValues[1].trim()
                if (value.length >= 2) return value.take(56)
            }
        }
        return ""
    }

    private fun extractInvoiceOrReceiptNo(asciiText: String, refId: String): String {
        val match = invoiceNoExtractRegex.findAll(asciiText).firstOrNull { m ->
            val token = m.groupValues.getOrNull(1).orEmpty().trim()
            token.any { it.isDigit() } && !token.equals(refId, ignoreCase = true)
        } ?: return ""
        val rawPrefix = match.value.substringBefore(match.groupValues[1]).lowercase(Locale.US)
        val token = match.groupValues[1].trim()
        return when {
            rawPrefix.contains("inv") || rawPrefix.contains("ইনভ") -> "Invoice #$token"
            rawPrefix.contains("bill") || rawPrefix.contains("বিল") -> "Bill #$token"
            rawPrefix.contains("order") -> "Order #$token"
            else -> "Receipt #$token"
        }
    }

    private val retailItemLineRegex = Regex(
        """^(?:(\d{1,2})\s*[xX×*]\s*)?([A-Za-z\u0980-\u09FF][A-Za-z0-9\u0980-\u09FF\s&'/().,-]{2,34}?)\s+(?:(?:BDT|KWD|KD|SAR|AED|USD|Tk|৳|\$)?\s*)(\d{1,6}(?:,\d{3})*(?:\.\d{1,3})?)\s*$"""
    )

    private fun extractConciseItemsSummary(lines: List<String>, merchant: String): String {
        val items = mutableListOf<String>()
        val skipWords = listOf(
            "total", "subtotal", "sub-total", "sub total", "vat", "tax", "service charge",
            "discount", "change", "cash", "card", "visa", "mastercard", "knet", "paid",
            "amount", "balance", "rounding", "tendered", "due", "payable", "fee", "charge",
            "date", "time", "invoice", "receipt", "bill", "order", "table", "qty", "item",
            "price", "description", "phone", "tel", "mobile", "thank", "welcome",
            "সর্বমোট", "মোট", "ভ্যাট", "ডিসকাউন্ট", "ফেরত"
        )
        for (line in lines) {
            if (items.size >= 4) break
            val lower = line.lowercase(Locale.US)
            if (lower == merchant.lowercase(Locale.US)) continue
            if (skipWords.any { lower.contains(it) }) continue
            val m = retailItemLineRegex.find(line) ?: continue
            val qty = m.groupValues[1].trim()
            val name = m.groupValues[2].trim().trimEnd('-', ':', '.', ',')
            if (name.length < 2 || Regex("^[\\d\\s.,/-]+$").matches(name)) continue
            val formatted = if (qty.isNotBlank()) "${qty}x $name" else name
            if (items.none { it.equals(formatted, ignoreCase = true) }) {
                items.add(formatted)
            }
        }
        return items.joinToString(", ").take(110)
    }

    private fun extractCardLast4(asciiText: String): String {
        val match = Regex("(?:[*xX•]{2,}|ending\\s+in|card\\s*#?)\\s*(\\d{4})\\b", RegexOption.IGNORE_CASE)
            .find(asciiText)
        return match?.groupValues?.getOrNull(1).orEmpty()
    }

    private fun extractDateTimeLabel(asciiText: String): String? {
        val datePatterns = listOf(
            Regex("\\b\\d{4}[-/]\\d{1,2}[-/]\\d{1,2}\\b"),
            Regex("\\b\\d{1,2}[-/.]\\d{1,2}[-/.]\\d{2,4}\\b"),
            Regex("\\b\\d{1,2}\\s+(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\\s+\\d{4}\\b", RegexOption.IGNORE_CASE),
            Regex("\\b(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\\s+\\d{1,2},\\s*\\d{4}\\b", RegexOption.IGNORE_CASE)
        )
        val timePattern = Regex(
            "\\b(?:[01]?\\d|2[0-3]):[0-5]\\d(?::[0-5]\\d)?(?:\\s*[AP]M)?\\b",
            RegexOption.IGNORE_CASE
        )

        val datePart = datePatterns.firstNotNullOfOrNull { it.find(asciiText)?.value?.trim() }
        val timePart = timePattern.find(asciiText)?.value?.trim()?.replace(Regex("\\s+"), " ")

        return when {
            datePart != null && timePart != null -> "$datePart $timePart"
            datePart != null -> datePart
            timePart != null -> timePart
            else -> null
        }
    }

    private val narrationPrefixRegex = Regex(
        """^(?:narration|remarks?|description|details?|purpose|particulars|memo|note|reason|period|comment|বিবরণ|মন্তব্য)\s*[:#-]*\s*""",
        RegexOption.IGNORE_CASE
    )

    private val dateRangePattern = Regex(
        """\b\d{1,2}\s*(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\s*[-–to]+\s*\d{1,2}\s*(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*(?:\s+\d{4})?\b""",
        RegexOption.IGNORE_CASE
    )

    private val narrationKeywordRegex = Regex(
        """(?i)(?:govt\.?\s*ded|gov\.?\s*ded|deduction|deducted|withholding|salary|allowance|bonus|rent|bill|installment|emi|insurance|tax|vat|duty|fee|charge|tuition|refund|cashback|%\s*[a-z]+|সরকারি\s*কর্তন|কর্তন|বেতন|ভাড়া|ভাড়া|বিল)"""
    )

    private val headerOrNoiseLineRegex = Regex(
        """^(?:date|time|amount|total|grand total|net total|balance|available balance|status|successful|completed|success|from|to|account|a/c|card|iban|swift|branch|ref(?:erence)?(?:\s*no\.?)?|trx\s*id|txn\s*id|transaction\s*(?:id|no\.?|date|time)|receipt|invoice|voucher)\b""",
        RegexOption.IGNORE_CASE
    )

    private fun extractNarrationDetails(
        lines: List<String>,
        merchant: String,
        providerHint: String,
        refId: String
    ): String {
        val collected = mutableListOf<String>()
        val seenLower = mutableSetOf<String>()

        fun addCandidate(raw: String) {
            val cleaned = raw
                .replace(narrationPrefixRegex, "")
                .replace(Regex("\\s+"), " ")
                .trim(' ', '-', ':', '|', '•', ',')
            if (cleaned.length < 3 || cleaned.length > 120) return
            val lower = cleaned.lowercase(Locale.US)
            if (lower == merchant.lowercase(Locale.US)) return
            if (providerHint.isNotBlank() && lower == providerHint.lowercase(Locale.US)) return
            if (refId.isNotBlank() && lower == refId.lowercase(Locale.US)) return
            if (Regex("^[\\d\\s.,:/+-]+$").matches(cleaned)) return
            if (seenLower.add(lower)) {
                collected.add(cleaned)
            }
        }

        // Pass 1: Explicit Narration / Remarks / Description / Particulars lines (same line or immediate next line)
        lines.forEachIndexed { idx, line ->
            val match = narrationPrefixRegex.find(line)
            if (match != null) {
                val remainder = line.substring(match.range.last + 1).trim()
                if (remainder.isNotBlank()) {
                    addCandidate(remainder)
                } else {
                    val nextLine = lines.getOrNull(idx + 1)?.trim().orEmpty()
                    if (nextLine.isNotBlank() && !headerOrNoiseLineRegex.containsMatchIn(nextLine)) {
                        addCandidate(nextLine)
                    }
                }
            }
        }

        // Pass 2: Unlabeled period/date-range or deduction/purpose narration lines (e.g., "01 Nov - 30 Nov 2026, 10% Govt Ded")
        if (collected.size < 2) {
            lines.forEach { line ->
                if (collected.size >= 2) return@forEach
                if (headerOrNoiseLineRegex.containsMatchIn(line)) return@forEach
                if (dateRangePattern.containsMatchIn(line) || narrationKeywordRegex.containsMatchIn(line)) {
                    addCandidate(line)
                }
            }
        }

        return collected.take(2).joinToString(", ")
    }

    private fun buildSummary(
        documentKind: ReceiptDocumentKind,
        merchant: String,
        providerHint: String,
        refId: String,
        refKind: ReferenceIdKind,
        narrationDetails: String = "",
        invoiceOrReceiptNo: String = "",
        purchasedItemsSummary: String = ""
    ): String = buildString {
        if (refId.isNotBlank()) {
            val formattedTag = ReceiptVoucherMatcher.formatReferenceTag(refId, refKind)
            if (formattedTag.isNotBlank()) {
                append(formattedTag)
            }
        }
        if (invoiceOrReceiptNo.isNotBlank() && !contains(invoiceOrReceiptNo, ignoreCase = true)) {
            if (isNotEmpty()) append(" • ")
            append(invoiceOrReceiptNo)
        }
        if (narrationDetails.isNotBlank()) {
            if (isNotEmpty()) append(" • ")
            append(narrationDetails)
        }
        if (purchasedItemsSummary.isNotBlank() &&
            !narrationDetails.contains(purchasedItemsSummary, ignoreCase = true)
        ) {
            if (isNotEmpty()) append(" • ")
            append(purchasedItemsSummary)
        }
        if (isEmpty() && documentKind == ReceiptDocumentKind.BANK_TRANSFER_SLIP &&
            providerHint.isNotBlank() && !merchant.contains(providerHint, ignoreCase = true)
        ) {
            append(providerHint)
        }
    }
}
