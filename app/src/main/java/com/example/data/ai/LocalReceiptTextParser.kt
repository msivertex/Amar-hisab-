package com.example.data.ai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.os.Build
import android.util.Log
import com.example.data.model.AppCurrency
import com.example.data.model.BuiltInCategoriesCatalog
import com.example.data.model.ExpenseCategory
import com.example.data.model.ManagedCategoryItem
import com.example.data.model.ReceiptDocumentKind
import com.example.data.model.ReceiptScanResult
import com.example.data.model.ReceiptTransferFlow
import com.example.data.model.TransactionType
import com.example.localization.AppLanguage
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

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

    private val payoutOrDestinationAmountKeywords = listOf(
        "receive amount", "receiving amount", "payout amount", "pay out amount", "payout",
        "beneficiary receives", "recipient receives", "recipient gets", "destination amount",
        "converted amount", "foreign amount", "local amount", "credit amount", "প্রাপক পাবেন"
    )

    private val ignoredAmountLineKeywords = listOf(
        "balance", "avail", "available", "remaining", "limit", "trx", "ref", "auth",
        "account", "a/c", "card", "phone", "mobile", "tel", "invoice", "receipt", "order",
        "qty", "date", "time", "table", "guest", "exchange rate", "fx rate",
        "bkash number", "nagad number", "rocket number", "upay number", "mfs number",
        "wallet number", "account number", "account no", "reference no", "ref no",
        "ব্যালেন্স", "নম্বর"
    )

    /**
     * Runs on-device ML Kit Text Recognition on [bitmap] and parses the recognized text.
     * Reconstructs visual rows for 2-column digital receipts and retries with an upscaled
     * copy if small text fails on the first pass.
     */
    suspend fun scanBitmapLocally(
        bitmap: Bitmap,
        defaultCurrencyCode: String = "BDT",
        managedCategories: List<ManagedCategoryItem> = BuiltInCategoriesCatalog.all,
        language: AppLanguage = AppLanguage.BN
    ): ReceiptScanResult? {
        val safeBitmap = ensureSoftwareOpaqueBitmap(bitmap)
        val rawText = recognizeTextOnDevice(safeBitmap)
        val firstPass = rawText?.takeIf { it.isNotBlank() }?.let {
            parseRawReceiptText(
                rawText = it,
                defaultCurrencyCode = defaultCurrencyCode,
                managedCategories = managedCategories,
                language = language
            )
        }
        if (firstPass != null && firstPass.amountBdt > 0.0) {
            return firstPass
        }

        // Retry with gentle upscale for small/low-res digital receipts (< 1000px wide)
        val minSide = minOf(safeBitmap.width, safeBitmap.height)
        if (minSide in 120..950) {
            val scale = (1200f / minSide.toFloat()).coerceAtMost(2.0f)
            val upscaled = Bitmap.createScaledBitmap(
                safeBitmap,
                (safeBitmap.width * scale).roundToInt().coerceAtLeast(1),
                (safeBitmap.height * scale).roundToInt().coerceAtLeast(1),
                true
            )
            val retryText = recognizeTextOnDevice(upscaled)
            if (!retryText.isNullOrBlank()) {
                return parseRawReceiptText(
                    rawText = retryText,
                    defaultCurrencyCode = defaultCurrencyCode,
                    managedCategories = managedCategories,
                    language = language
                )
            }
        }
        return firstPass
    }

    private fun ensureSoftwareOpaqueBitmap(bitmap: Bitmap): Bitmap {
        val software = if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE) ||
            bitmap.config != Bitmap.Config.ARGB_8888
        ) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            bitmap
        }
        return if (software.hasAlpha()) {
            val out = Bitmap.createBitmap(software.width, software.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawColor(AndroidColor.WHITE)
            canvas.drawBitmap(software, 0f, 0f, null)
            out
        } else {
            software
        }
    }

    private suspend fun recognizeTextOnDevice(bitmap: Bitmap): String? =
        suspendCancellableCoroutine { cont ->
            try {
                val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                val inputImage = InputImage.fromBitmap(bitmap, 0)
                recognizer.process(inputImage)
                    .addOnSuccessListener { visionText ->
                        runCatching { recognizer.close() }
                        val reconstructed = reconstructVisualRows(visionText)
                        val result = reconstructed.ifBlank { visionText.text }
                        if (cont.isActive) cont.resume(result)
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
     * Groups ML Kit OCR text lines by visual Y-coordinate so 2-column digital receipts
     * (left column label + right column value) stay paired on the same logical line
     * instead of splitting into separate blocks.
     */
    private fun reconstructVisualRows(visionText: Text): String {
        val allLines = visionText.textBlocks.flatMap { it.lines }
            .filter { it.text.isNotBlank() }
        if (allLines.isEmpty()) return visionText.text

        data class PositionedLine(
            val text: String,
            val left: Int,
            val centerY: Int,
            val height: Int
        )

        val positioned = allLines.mapNotNull { line ->
            val box = line.boundingBox ?: return@mapNotNull null
            PositionedLine(
                text = line.text.trim(),
                left = box.left,
                centerY = (box.top + box.bottom) / 2,
                height = max(box.height(), 12)
            )
        }.sortedBy { it.centerY }

        if (positioned.isEmpty()) return visionText.text

        val rows = mutableListOf<MutableList<PositionedLine>>()
        for (item in positioned) {
            val matchingRow = rows.lastOrNull { row ->
                val avgY = row.map { it.centerY }.average()
                val avgH = row.map { it.height }.average()
                val tolerance = max(14.0, avgH * 0.65)
                abs(item.centerY - avgY) <= tolerance
            }
            if (matchingRow != null) {
                matchingRow.add(item)
            } else {
                rows.add(mutableListOf(item))
            }
        }

        return rows.joinToString("\n") { row ->
            row.sortedBy { it.left }.joinToString(" ") { it.text }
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
        val totalAmount = extractTotalAmount(lines, currencyCode) ?: return null

        // 3. Detect separate fee/charge if present
        val feeAmount = extractFeeAmount(lines, totalAmount)

        // 4. Detect Reference / TrxID, Invoice/Receipt No, Card Last-4, Source & Destination first
        val refInfo = ReceiptVoucherMatcher.extractReferenceInfo(asciiText)
        val refId = refInfo?.id.orEmpty()
        val last4 = extractCardLast4(asciiText)
        val destinationAccountHint = extractDestinationAccountHint(lines)

        // 5. Detect source provider (prioritizing source bank over destination MFS on Bank -> MFS slips)
        val providerHint = detectProvider(lowerAll, destinationAccountHint)
        val refKind = refInfo?.kind ?: ReceiptVoucherMatcher.resolveReferenceKind(
            referenceId = refId,
            providerHint = providerHint,
            contextText = asciiText
        )
        val invoiceOrReceiptNo = extractInvoiceOrReceiptNo(asciiText, refId)
        val sourceAccountHint = extractSourceAccountHint(lines, providerHint, last4)

        // 6. Detect transaction direction (Money In vs Money Out)
        val detectedKeyword = detectActionKeyword(lowerAll)
        val txType = ReceiptVoucherMatcher.classifyTransactionDirection(
            detectedKeyword = detectedKeyword,
            merchantName = lines.take(4).joinToString(" "),
            itemsSummary = asciiText.take(400)
        )

        // 7. Step-1 Receipt Archetype & Granular Flow Detection
        val remittanceInfo = ReceiptVoucherMatcher.extractCrossBorderRemittanceDetails(
            rawText = asciiText,
            sourceCurrencyCode = currencyCode
        )
        val rawDocumentKind = ReceiptVoucherMatcher.classifyReceiptDocumentKind(
            rawText = asciiText,
            transactionType = txType,
            providerHint = providerHint,
            referenceId = refId,
            sourceAccountHint = sourceAccountHint,
            destinationAccountHint = destinationAccountHint
        )
        val transferFlow = ReceiptVoucherMatcher.classifyTransferFlow(
            rawText = asciiText,
            documentKind = rawDocumentKind,
            transactionType = txType,
            providerHint = providerHint,
            sourceAccountHint = sourceAccountHint,
            destinationAccountHint = destinationAccountHint,
            sourceCurrencyCode = currencyCode,
            destinationCurrencyCode = remittanceInfo.destinationCurrencyCode,
            exchangeRate = remittanceInfo.exchangeRate
        )
        val documentKind = if (transferFlow.isBankOrTransferSlip) {
            ReceiptDocumentKind.BANK_TRANSFER_SLIP
        } else {
            rawDocumentKind
        }
        val paymentChannelLabel = detectPaymentChannelLabel(lowerAll, transferFlow)

        // 8. Extract type-aware merchant / store / buyer / recipient name
        val merchant = when (documentKind) {
            ReceiptDocumentKind.SALE_INCOME_RECEIPT ->
                extractBuyerOrCustomerName(lines).ifBlank {
                    extractMerchantName(lines, providerHint, destinationAccountHint)
                }
            ReceiptDocumentKind.BANK_TRANSFER_SLIP ->
                extractMerchantName(lines, providerHint, destinationAccountHint)
            ReceiptDocumentKind.RETAIL_DINING_EXPENSE ->
                extractMerchantName(lines, providerHint, destinationAccountHint)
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

        val categoryContextText = "$merchant $destinationAccountHint $narrationDetails $purchasedItemsSummary $paymentChannelLabel $rawText"
        val detectedCat = UnifiedCategoryDetector.detectCategory(
            text = categoryContextText,
            type = txType,
            managedCategories = managedCategories,
            language = language
        )
        val matchedSubcategory = ReceiptVoucherMatcher.matchSubcategory(
            category = detectedCat.managedCategory,
            suggestedSubcategory = "",
            contextText = categoryContextText,
            transferFlow = transferFlow,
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
            detectedDirectionKeyword = detectedKeyword.ifBlank { paymentChannelLabel },
            isLocalFallback = true,
            managedCategoryId = detectedCat.managedCategory.id,
            managedCategoryLabel = detectedCat.managedCategory.label(language),
            documentKind = documentKind,
            sourceAccountHint = sourceAccountHint,
            destinationAccountHint = destinationAccountHint,
            narrationPurpose = narrationDetails,
            invoiceOrReceiptNo = invoiceOrReceiptNo,
            purchasedItemsSummary = purchasedItemsSummary,
            transferFlow = transferFlow,
            suggestedSubcategory = matchedSubcategory,
            sourceCountryCode = remittanceInfo.sourceCountryCode,
            destinationCountryCode = remittanceInfo.destinationCountryCode,
            destinationCurrencyCode = remittanceInfo.destinationCurrencyCode,
            destinationAmount = remittanceInfo.destinationAmount,
            exchangeRate = remittanceInfo.exchangeRate,
            recipientNameOrNumber = destinationAccountHint,
            paymentChannelLabel = paymentChannelLabel
        )
    }

    private fun detectPaymentChannelLabel(lowerAll: String, flow: ReceiptTransferFlow): String = when {
        lowerAll.contains("bangla qr") || lowerAll.contains("banglaqr") || lowerAll.contains("বাংলা qr") -> "Bangla QR"
        lowerAll.contains("npsb") -> "NPSB"
        lowerAll.contains("beftn") -> "BEFTN"
        lowerAll.contains("rtgs") -> "RTGS"
        lowerAll.contains("binimoy") -> "Binimoy"
        lowerAll.contains("swift") -> "SWIFT"
        flow == ReceiptTransferFlow.MFS_CASH_OUT -> "Cash Out"
        flow == ReceiptTransferFlow.MFS_CASH_IN -> "Cash In"
        flow == ReceiptTransferFlow.MFS_ADD_MONEY -> "Add Money"
        flow == ReceiptTransferFlow.MFS_PAY_BILL -> "Bill Pay"
        flow == ReceiptTransferFlow.BANK_TO_MFS -> "Bank → MFS"
        flow == ReceiptTransferFlow.INTERNATIONAL_REMITTANCE -> "Remittance"
        else -> ""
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

    private fun detectCurrencyOnLine(line: String): String? {
        val lower = line.lowercase(Locale.US)
        return when {
            Regex("(?<![a-z])(kwd|kd)(?![a-z])").containsMatchIn(lower) || line.contains("د.ك") -> "KWD"
            Regex("(?<![a-z])(sar|sr)(?![a-z])").containsMatchIn(lower) || line.contains("ر.س") -> "SAR"
            Regex("(?<![a-z])(aed|dhs)(?![a-z])").containsMatchIn(lower) || line.contains("د.إ") -> "AED"
            Regex("(?<![a-z])(qar|qr)(?![a-z])").containsMatchIn(lower) -> "QAR"
            Regex("(?<![a-z])(myr|rm)(?![a-z])").containsMatchIn(lower) -> "MYR"
            line.contains("€") || Regex("(?<![a-z])eur(?![a-z])").containsMatchIn(lower) -> "EUR"
            line.contains("£") || Regex("(?<![a-z])gbp(?![a-z])").containsMatchIn(lower) -> "GBP"
            line.contains("$") || Regex("(?<![a-z])usd(?![a-z])").containsMatchIn(lower) -> "USD"
            line.contains("₹") || Regex("(?<![a-z])inr(?![a-z])").containsMatchIn(lower) -> "INR"
            line.contains("৳") || Regex("(?<![a-z])(bdt|tk|taka)(?![a-z])").containsMatchIn(lower) ||
                line.contains("টাকা") -> "BDT"
            else -> null
        }
    }

    private fun extractTotalAmount(lines: List<String>, primaryCurrencyCode: String = ""): Double? {
        // Priority 1: Explicit final total lines (Grand Total / Net Payable / Total Paid strictly outrank Subtotal & item lines)
        var bestTotalScore = -1
        var bestTotalValue: Double? = null

        lines.forEachIndexed { idx, line ->
            val lower = line.lowercase(Locale.US)
            val isSubtotalOrNonFinal = subtotalOrNonFinalAmountKeywords.any { lower.contains(it) }
            if (isSubtotalOrNonFinal) {
                return@forEachIndexed
            }
            if (payoutOrDestinationAmountKeywords.any { lower.contains(it) }) {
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
                val baseScore = when {
                    lower.contains("grand total") || lower.contains("net total") ||
                        lower.contains("net payable") || lower.contains("total payable") ||
                        lower.contains("total paid") || lower.contains("final total") ||
                        lower.contains("payable amount") || lower.contains("amount due") ||
                        lower.contains("সর্বমোট") || lower.contains("মোট প্রদেয়") -> 140 + idx
                    lower.contains("total amount") || lower.contains("net amount") ||
                        lower.contains("total due") || lower.contains("মোট টাকা") -> 115 + idx
                    lower.contains("total") || lower.contains("মোট") -> 95 + idx
                    lower.contains("send amount") || lower.contains("transfer amount") ||
                        lower.contains("principal amount") -> 90 + idx
                    lower.contains("amount") || lower.contains("paid") || lower.contains("sale") -> 65 + idx
                    hasCurrencySymbolOrCode(line) && !feeLineKeywords.any { lower.contains(it) } -> 40 + idx
                    else -> -1
                }
                if (baseScore >= 0) {
                    val lineCurrency = detectCurrencyOnLine(line)
                    val currencyAdjustment = when {
                        primaryCurrencyCode.isBlank() || lineCurrency == null -> 0
                        lineCurrency.equals(primaryCurrencyCode, ignoreCase = true) -> 25
                        else -> -45
                    }
                    val score = baseScore + currencyAdjustment
                    if (score > bestTotalScore) {
                        bestTotalScore = score
                        bestTotalValue = candidateValue
                    }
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
        // Normalize OCR-spaced commas (e.g. "1, 000.00" -> "1,000.00") and strip dates, times,
        // phone/MFS numbers, card masks, alphanumeric Ref/TrxIDs, and long account IDs.
        val cleaned = line
            .replace(Regex("(?<=\\d),\\s+(?=\\d{2,3}\\b)"), ",")
            .replace(Regex("\\b\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}\\b"), " ")
            .replace(Regex("\\b\\d{4}[/-]\\d{1,2}[/-]\\d{1,2}\\b"), " ")
            .replace(Regex("\\b\\d{1,2}:\\d{2}(?::\\d{2})?\\b"), " ")
            .replace(Regex("[*xX•]{2,}\\s*\\d{4}"), " ")
            .replace(Regex("\\b[A-Za-z]{2,}[0-9][A-Za-z0-9_-]{3,}\\b"), " ")
            .replace(Regex("\\b[0-9]{3,}[A-Za-z]{2,}[A-Za-z0-9_-]*\\b"), " ")
            .replace(Regex("(?:\\+?880|0)1[3-9]\\d[\\s-]?\\d{3,4}[\\s-]?\\d{3,4}\\b"), " ")
            .replace(Regex("\\+\\d{1,3}[\\s-]?\\d{6,12}\\b"), " ")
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

    private fun detectProvider(lowerAll: String, destinationAccountHint: String = ""): String {
        val mfsProviders = listOf(
            "bKash" to listOf("bkash", "b-kash", "বিকাশ"),
            "Nagad" to listOf("nagad", "নগদ"),
            "Rocket" to listOf("rocket", "রকেট"),
            "Upay" to listOf("upay", "উপায়", "উপায়"),
            "stc pay" to listOf("stc pay", "stcpay")
        )
        val bankProviders = listOf(
            "Dutch-Bangla Bank" to listOf("dutch-bangla", "dutch bangla", "dbbl", "nexuspay"),
            "Trust Bank" to listOf("trust bank", "tap"),
            "City Bank" to listOf("city bank", "citytouch"),
            "BRAC Bank" to listOf("brac bank", "astha"),
            "Islami Bank" to listOf("islami bank", "ibbl", "cellfin"),
            "Eastern Bank" to listOf("eastern bank", "skybanking"),
            "Prime Bank" to listOf("prime bank", "myprime"),
            "Pubali Bank" to listOf("pubali bank", "pi banking"),
            "Sonali Bank" to listOf("sonali bank"),
            "UCB" to listOf("united commercial bank", "ucb"),
            "Mutual Trust Bank" to listOf("mutual trust bank", "mtb"),
            "Bank Asia" to listOf("bank asia"),
            "Dhaka Bank" to listOf("dhaka bank"),
            "KFH" to listOf("kfh", "kuwait finance house"),
            "NBK" to listOf("nbk", "national bank of kuwait"),
            "ABK" to listOf("abk", "al ahli bank of kuwait"),
            "Gulf Bank" to listOf("gulf bank"),
            "Boubyan" to listOf("boubyan"),
            "Al Rajhi" to listOf("al rajhi", "alrajhi"),
            "ENBD" to listOf("enbd", "emirates nbd"),
            "QNB" to listOf("qnb", "qatar national bank")
        )
        val lowerDest = destinationAccountHint.lowercase(Locale.US)
        val destMentionsMfs = mfsProviders.any { (_, aliases) -> aliases.any { lowerDest.contains(it) } }
        val matchedBank = bankProviders.firstOrNull { (_, aliases) -> aliases.any { lowerAll.contains(it) } }?.first
        val matchedMfs = mfsProviders.firstOrNull { (_, aliases) -> aliases.any { lowerAll.contains(it) } }?.first

        return when {
            destMentionsMfs && matchedBank != null -> matchedBank
            matchedBank != null && matchedMfs == null -> matchedBank
            matchedMfs != null -> matchedMfs
            matchedBank != null -> matchedBank
            else -> ""
        }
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

    private fun extractMerchantName(
        lines: List<String>,
        providerHint: String,
        destinationAccountHint: String = ""
    ): String {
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
                !lower.startsWith("transaction date") &&
                !lower.startsWith("tel") &&
                !lower.startsWith("phone") &&
                !lower.startsWith("trx") &&
                !lower.startsWith("ref") &&
                !lower.startsWith("total") &&
                !lower.startsWith("amount") &&
                !lower.startsWith("fee") &&
                !lower.startsWith("charge") &&
                !lower.startsWith("narration") &&
                !lower.startsWith("remarks") &&
                !lower.startsWith("from ") &&
                !lower.startsWith("from:") &&
                !lower.startsWith("to ") &&
                !lower.startsWith("to:") &&
                !lower.startsWith("bkash number") &&
                !lower.startsWith("nagad number") &&
                !lower.startsWith("rocket number") &&
                !lower.startsWith("upay number") &&
                !lower.startsWith("mfs number") &&
                !lower.startsWith("wallet number") &&
                !lower.startsWith("account number")
        }
        return candidate
            ?: destinationAccountHint.ifBlank { providerHint.ifBlank { "Receipt Transaction" } }
    }

    private val sourceAccountLabelRegex = Regex(
        """^(?:from(?:\s+account|\s+a/c|\s+card|\s+wallet)?|source(?:\s+account)?|debit\s*(?:account|a/c)|sender(?:\s+account|\s+a/c)?|paid\s+from|হতে|প্রেরক\s*অ্যাকাউন্ট)\s*(?:[:#-]\s*|\s+)(.+)$""",
        RegexOption.IGNORE_CASE
    )

    private val destinationAccountLabelRegex = Regex(
        """^(?:to(?:\s+account|\s+a/c|\s+card|\s+wallet)?|beneficiary(?:\s+name|\s+account|\s+a/c|\s+number)?|recipient(?:\s+name|\s+account|\s+number)?|receiver(?:\s+name|\s+account|\s+number|\s+mobile)?|credit\s*(?:account|a/c)|paid\s+to|destination(?:\s+account|\s+number)?|wallet\s*(?:no\.?|number)|mfs\s*(?:no\.?|number)|mobile\s*(?:no\.?|number)|প্রাপক(?:\s+অ্যাকাউন্ট|\s+নম্বর)?|গন্তব্য)\s*(?:[:#-]\s*|\s+)(.+)$""",
        RegexOption.IGNORE_CASE
    )

    private val mfsLabeledNumberRegex = Regex(
        """^(b-?kash|nagad|rocket|upay|tap|ok\s*wallet|mcash|surecash|বিকাশ|নগদ|রকেট|উপায়|উপায়)\s+(?:number|no\.?|account|a/c|wallet|mobile|নম্বর)\s*[:#-]?\s*(.+)$""",
        RegexOption.IGNORE_CASE
    )

    private val buyerCustomerLabelRegex = Regex(
        """^(?:buyer(?:\s+name)?|customer(?:\s+name)?|bill\s+to|sold\s+to|client(?:\s+name)?|received\s+from|payer|ক্রেতা(?:\s+নাম)?|গ্রাহক)\s*(?:[:#-]\s*|\s+)(.+)$""",
        RegexOption.IGNORE_CASE
    )

    private val invoiceNoExtractRegex = Regex(
        """(?:invoice\s*(?:no\.?|number|#)|inv\.?\s*(?:no\.?|#)|receipt\s*(?:no\.?|number|#)|bill\s*(?:no\.?|number|#)|order\s*(?:no\.?|#)|check\s*(?:no\.?|#)|memo\s*(?:no\.?|#)|ইনভয়েস\s*(?:নং|নম্বর)?|বিল\s*(?:নং|নম্বর)?|রসিদ\s*(?:নং|নম্বর)?)\s*[:#.-]?\s*([A-Za-z0-9][A-Za-z0-9/_-]{2,28})""",
        RegexOption.IGNORE_CASE
    )

    private val sourceAccountLabelOnlyRegex = Regex(
        """^(?:from(?:\s+account|\s+a/c|\s+card|\s+wallet)?|source(?:\s+account)?|debit\s*(?:account|a/c)|sender(?:\s+account|\s+a/c)?|paid\s+from|হতে|প্রেরক\s*অ্যাকাউন্ট)\s*[:#-]?$""",
        RegexOption.IGNORE_CASE
    )

    private fun extractSourceAccountHint(
        lines: List<String>,
        providerHint: String,
        last4: String
    ): String {
        lines.forEachIndexed { idx, line ->
            val m = sourceAccountLabelRegex.find(line)
            if (m != null) {
                val value = m.groupValues[1].trim()
                if (value.isNotBlank()) return value.take(64)
            }
            if (sourceAccountLabelOnlyRegex.matches(line)) {
                val nextLine = lines.getOrNull(idx + 1)?.trim().orEmpty()
                if (nextLine.isNotBlank()) return nextLine.take(64)
            }
        }
        return when {
            providerHint.isNotBlank() && last4.isNotBlank() -> "$providerHint •••• $last4"
            last4.isNotBlank() -> "•••• $last4"
            else -> ""
        }
    }

    private val mfsLabelOnlyRegex = Regex(
        """^(b-?kash|nagad|rocket|upay|tap|ok\s*wallet|mcash|surecash|বিকাশ|নগদ|রকেট|উপায়|উপায়)\s+(?:number|no\.?|account|a/c|wallet|mobile|নম্বর)\s*[:#-]?$""",
        RegexOption.IGNORE_CASE
    )

    private fun extractDestinationAccountHint(lines: List<String>): String {
        val parts = mutableListOf<String>()
        lines.forEachIndexed { idx, line ->
            val mfsMatch = mfsLabeledNumberRegex.find(line)
            if (mfsMatch != null) {
                val wallet = mfsMatch.groupValues[1].trim()
                val num = mfsMatch.groupValues[2].trim()
                if (num.isNotBlank()) {
                    val formatted = "$wallet $num"
                    if (parts.none { it.equals(formatted, ignoreCase = true) }) {
                        parts.add(formatted)
                    }
                    return@forEachIndexed
                }
            }
            val mfsOnlyMatch = mfsLabelOnlyRegex.find(line)
            if (mfsOnlyMatch != null) {
                val nextLine = lines.getOrNull(idx + 1)?.trim().orEmpty()
                if (nextLine.isNotBlank() && nextLine.any { it.isDigit() }) {
                    val formatted = "${mfsOnlyMatch.groupValues[1].trim()} $nextLine"
                    if (parts.none { it.equals(formatted, ignoreCase = true) }) {
                        parts.add(formatted)
                    }
                    return@forEachIndexed
                }
            }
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
