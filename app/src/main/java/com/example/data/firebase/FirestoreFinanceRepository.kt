package com.example.data.firebase

import android.content.Context
import android.util.Log
import androidx.annotation.Keep
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.room.withTransaction
import com.example.R
import com.example.data.local.AccountEntity
import com.example.data.local.AppDatabase
import com.example.data.local.CategoryBudgetEntity
import com.example.data.local.LoanEntity
import com.example.data.local.SavingsGoalEntity
import com.example.data.local.TransactionEntity
import com.example.data.local.UserPreferencesRepository
import com.example.data.local.UserPrefs
import com.example.data.model.AccountType
import com.example.data.model.AppColourTheme
import com.example.data.model.AppCurrency
import com.example.data.model.AppThemeMode
import com.example.data.model.CategorySortMode
import com.example.data.model.ExpenseCategory
import com.example.data.model.HomeLayoutStyle
import com.example.data.model.HomeSectionId
import com.example.data.model.LoanType
import com.example.data.model.ManagedCategoryItem
import com.example.data.model.StartOfWeek
import com.example.data.model.SubcategoryOption
import com.example.data.model.TransactionType
import com.example.localization.AppLanguage
import com.example.notifications.VoiceAlertHonorific
import com.google.android.gms.tasks.Task
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.ServerTimestamp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val TAG = "FirestoreFinanceRepo"

@Keep
@IgnoreExtraProperties
data class FirestoreUserProfile(
    @com.google.firebase.firestore.DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val userCountryCode: String = "BD",
    val mainCurrencyCode: String = "BDT",
    val secondaryCurrencyCode: String = "",
    val monthlyBudget: Double = 0.0,
    val monthlyBudgetsByCurrency: Map<String, Any>? = null,
    val accountOrder: List<Long>? = null,
    val categoryOrderExpense: List<String>? = null,
    val categoryOrderIncome: List<String>? = null,
    val categoryOrderTransfer: List<String>? = null,
    val categorySortMode: String? = null,
    val deletedCategoryIds: List<String>? = null,
    val homeSectionOrder: List<String>? = null,
    val hiddenHomeSections: List<String>? = null,
    val homeLayoutStyle: String? = null,
    val languageCode: String? = null,
    val themeMode: String? = null,
    val colourTheme: String? = null,
    val customThemeColorArgb: Long? = null,
    val enableSubcategories: Boolean? = null,
    val autoOpenKeypad: Boolean? = null,
    val defaultAccountId: Long? = null,
    val startOfWeek: String? = null,
    val hapticFeedbackEnabled: Boolean? = null,
    val notifBudgetAlerts: Boolean? = null,
    val notifCreditAlerts: Boolean? = null,
    val notifLoanReminders: Boolean? = null,
    val notifDailyReminderEnabled: Boolean? = null,
    val notifDailyReminderHour: Int? = null,
    val notifDailyReminderMinute: Int? = null,
    val voiceAlertEnabled: Boolean? = null,
    val voiceAlertHonorific: String? = null,
    val notifLoanDayBeforeEnabled: Boolean? = null,
    val notifLoanReminderHour: Int? = null,
    val notifLoanReminderMinute: Int? = null,
    val notifHighSpendAlertEnabled: Boolean? = null,
    val notifDailySpendLimit: Double? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FirestoreManagedCategoryRecord(
    @com.google.firebase.firestore.DocumentId val id: String = "",
    val userId: String = "",
    val categoryId: String = "",
    val type: String = TransactionType.EXPENSE.name,
    val en: String = "",
    val bn: String = "",
    val colorArgb: Long = 0xFF0284C7L,
    val iconKey: String = "category",
    val builtIn: Boolean = false,
    val active: Boolean = true,
    val legacyCategory: String? = null,
    val sortOrder: Int = 0,
    val subcategories: List<Map<String, Any>> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FirestoreAccountRecord(
    @com.google.firebase.firestore.DocumentId val id: String = "",
    val userId: String = "",
    val localId: Long = 0L,
    val name: String = "",
    val type: String = AccountType.CASH.name,
    val balance: Double = 0.0,
    val creditLimit: Double = 0.0,
    val bankOrProvider: String = "",
    val accountSubtype: String = "",
    val cardNetwork: String = "",
    val accountNumberLast4: String = "",
    val colorArgb: Long = 0xFF0284C7L,
    val currencyCode: String = "BDT",
    val sortOrder: Int? = null,
    val localCreatedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FirestoreTransactionRecord(
    @com.google.firebase.firestore.DocumentId val id: String = "",
    val userId: String = "",
    val localId: Long = 0L,
    val title: String = "",
    val amount: Double = 0.0,
    val type: String = TransactionType.EXPENSE.name,
    val category: String = ExpenseCategory.OTHER.name,
    val subcategory: String = "",
    val accountLocalId: Long = 0L,
    val toAccountLocalId: Long? = null,
    val note: String = "",
    val currencyCode: String = "BDT",
    val timestampMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FirestoreSavingsGoalRecord(
    @com.google.firebase.firestore.DocumentId val id: String = "",
    val userId: String = "",
    val localId: Long = 0L,
    val name: String = "",
    val targetAmount: Double = 0.0,
    val savedAmount: Double = 0.0,
    val dueDateMillis: Long? = null,
    val colorArgb: Long = 0xFF10B981L,
    val currencyCode: String? = null,
    val localCreatedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FirestoreLoanRecord(
    @com.google.firebase.firestore.DocumentId val id: String = "",
    val userId: String = "",
    val localId: Long = 0L,
    val personName: String = "",
    val loanType: String = LoanType.I_OWE.name,
    val totalAmount: Double = 0.0,
    val paidAmount: Double = 0.0,
    val note: String = "",
    val dueDateMillis: Long? = null,
    val currencyCode: String = "BDT",
    val localCreatedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FirestoreCategoryBudgetRecord(
    @com.google.firebase.firestore.DocumentId val id: String = "",
    val userId: String = "",
    val categoryName: String = "",
    val limitAmount: Double = 0.0,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

/**
 * Pure payload mappers and domain hydrators matching `firestore.rules` 1:1 (no `"id"` key,
 * null optional fields omitted, strict string/list bounds enforced, and
 * `FieldValue.serverTimestamp()` used for timestamps).
 */
object FirestorePayloadMapper {
    fun accountDocId(localId: Long): String = "acc_${localId.coerceAtLeast(1L)}"
    fun transactionDocId(localId: Long): String = "tx_${localId.coerceAtLeast(1L)}"
    fun goalDocId(localId: Long): String = "goal_${localId.coerceAtLeast(1L)}"
    fun loanDocId(localId: Long): String = "loan_${localId.coerceAtLeast(1L)}"
    fun categoryDocId(categoryId: String): String {
        val clean = categoryId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(80).ifBlank { "custom_cat" }
        return "cat_$clean"
    }
    fun budgetDocId(categoryName: String): String {
        val clean = categoryName.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(110).ifBlank { "OTHER" }
        return "budget_$clean"
    }

    private fun cleanCurrencyBudgetsMap(raw: Map<String, Double>): Map<String, Double> {
        val out = linkedMapOf<String, Double>()
        raw.entries
            .sortedBy { it.key }
            .take(24)
            .forEach { (code, value) ->
                if (value.isFinite() && value >= 0.0) {
                    out[AppCurrency.fromCode(code).code] = value
                }
            }
        return out
    }

    private fun profileSharedFields(prefs: UserPrefs): Map<String, Any> {
        val normalizedBudgets = cleanCurrencyBudgetsMap(prefs.monthlyBudgetsByCurrency)
        return mapOf(
            "displayName" to prefs.userName.trim().take(120),
            "userCountryCode" to prefs.userCountryCode.trim().ifBlank { "BD" }.take(8),
            "mainCurrencyCode" to prefs.mainCurrencyCode.trim().ifBlank { "BDT" }.take(8),
            "secondaryCurrencyCode" to prefs.secondaryCurrencyCode.trim().take(8),
            "monthlyBudget" to prefs.monthlyBudget.coerceAtLeast(0.0),
            "monthlyBudgetsByCurrency" to normalizedBudgets,
            "accountOrder" to prefs.accountOrder.filter { it >= 1L }.distinct().take(100),
            "categoryOrderExpense" to prefs.categoryOrderExpense.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(100),
            "categoryOrderIncome" to prefs.categoryOrderIncome.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(100),
            "categoryOrderTransfer" to prefs.categoryOrderTransfer.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(100),
            "categorySortMode" to prefs.categorySortMode.name,
            "deletedCategoryIds" to prefs.deletedCategoryIds.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(100),
            "homeSectionOrder" to prefs.homeSectionOrder.map { it.name }.distinct().take(20),
            "hiddenHomeSections" to prefs.hiddenHomeSections.map { it.name }.distinct().take(20),
            "homeLayoutStyle" to prefs.homeLayoutStyle.name,
            "languageCode" to prefs.language.code.take(8),
            "themeMode" to prefs.themeMode.name,
            "colourTheme" to prefs.colourTheme.name.take(40),
            "customThemeColorArgb" to (prefs.customThemeColorArgb or 0xFF000000L),
            "enableSubcategories" to prefs.enableSubcategories,
            "autoOpenKeypad" to prefs.autoOpenKeypad,
            "defaultAccountId" to prefs.defaultAccountId.coerceAtLeast(0L),
            "startOfWeek" to prefs.startOfWeek.name.take(20),
            "hapticFeedbackEnabled" to prefs.hapticFeedbackEnabled,
            "notifBudgetAlerts" to prefs.notifBudgetAlerts,
            "notifCreditAlerts" to prefs.notifCreditAlerts,
            "notifLoanReminders" to prefs.notifLoanReminders,
            "notifDailyReminderEnabled" to prefs.notifDailyReminderEnabled,
            "notifDailyReminderHour" to prefs.notifDailyReminderHour.coerceIn(0, 23),
            "notifDailyReminderMinute" to prefs.notifDailyReminderMinute.coerceIn(0, 59),
            "voiceAlertEnabled" to prefs.voiceAlertEnabled,
            "voiceAlertHonorific" to prefs.voiceAlertHonorific.code.take(20),
            "notifLoanDayBeforeEnabled" to prefs.notifLoanDayBeforeEnabled,
            "notifLoanReminderHour" to prefs.notifLoanReminderHour.coerceIn(0, 23),
            "notifLoanReminderMinute" to prefs.notifLoanReminderMinute.coerceIn(0, 59),
            "notifHighSpendAlertEnabled" to prefs.notifHighSpendAlertEnabled,
            "notifDailySpendLimit" to prefs.notifDailySpendLimit.coerceAtLeast(0.0)
        )
    }

    fun profileCreateMap(uid: String, prefs: UserPrefs): Map<String, Any> = buildMap {
        put("userId", uid)
        putAll(profileSharedFields(prefs))
        put("createdAt", FieldValue.serverTimestamp())
        put("updatedAt", FieldValue.serverTimestamp())
    }

    fun profileUpdateMap(prefs: UserPrefs): Map<String, Any> = buildMap {
        putAll(profileSharedFields(prefs))
        put("updatedAt", FieldValue.serverTimestamp())
    }

    private fun managedCategorySharedFields(
        item: ManagedCategoryItem,
        resolvedSortOrder: Int
    ): Map<String, Any> {
        val subs = item.subcategories
            .take(50)
            .map { sub ->
                mapOf<String, Any>(
                    "key" to sub.key.trim().take(80),
                    "en" to sub.en.trim().take(120),
                    "bn" to sub.bn.trim().take(120)
                )
            }
        return mapOf<String, Any?>(
            "categoryId" to item.id.trim().ifBlank { "custom_cat" }.take(80),
            "type" to item.type.name,
            "en" to item.en.trim().take(120),
            "bn" to item.bn.trim().take(120),
            "colorArgb" to (item.accentColor.toArgb().toLong() and 0xFFFFFFFFL),
            "iconKey" to item.iconKey.trim().ifBlank { "category" }.take(40),
            "builtIn" to item.isBuiltIn,
            "active" to item.isActive,
            "legacyCategory" to item.legacyCategory?.name?.take(60),
            "sortOrder" to resolvedSortOrder.coerceAtLeast(0),
            "subcategories" to subs
        ).filterValues { it != null }.mapValues { it.value!! }
    }

    fun managedCategoryCreateMap(
        uid: String,
        item: ManagedCategoryItem,
        resolvedSortOrder: Int = item.sortOrder.takeIf { it in 0 until Int.MAX_VALUE } ?: 0
    ): Map<String, Any> = buildMap {
        put("userId", uid)
        putAll(managedCategorySharedFields(item, resolvedSortOrder))
        put("createdAt", FieldValue.serverTimestamp())
        put("updatedAt", FieldValue.serverTimestamp())
    }

    fun managedCategoryUpdateMap(
        item: ManagedCategoryItem,
        resolvedSortOrder: Int = item.sortOrder.takeIf { it in 0 until Int.MAX_VALUE } ?: 0
    ): Map<String, Any> = buildMap {
        putAll(managedCategorySharedFields(item, resolvedSortOrder))
        put("updatedAt", FieldValue.serverTimestamp())
    }

    fun accountCreateMap(
        uid: String,
        entity: AccountEntity,
        sortOrder: Int = 0
    ): Map<String, Any> = mapOf(
        "userId" to uid,
        "localId" to entity.id.coerceAtLeast(1L),
        "name" to entity.name.trim().ifBlank { "Wallet" }.take(120),
        "type" to entity.type.name,
        "balance" to entity.balance,
        "creditLimit" to entity.creditLimit.coerceAtLeast(0.0),
        "bankOrProvider" to entity.bankOrProvider.trim().take(120),
        "accountSubtype" to entity.accountSubtype.trim().take(80),
        "cardNetwork" to entity.cardNetwork.trim().take(60),
        "accountNumberLast4" to entity.accountNumberLast4.trim().takeLast(8),
        "colorArgb" to entity.colorArgb,
        "currencyCode" to entity.currencyCode.trim().ifBlank { "BDT" }.take(8),
        "sortOrder" to sortOrder.coerceAtLeast(0),
        "localCreatedAtMillis" to entity.createdAt.coerceAtLeast(0L),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )

    fun accountUpdateMap(
        entity: AccountEntity,
        sortOrder: Int = 0
    ): Map<String, Any> = mapOf(
        "localId" to entity.id.coerceAtLeast(1L),
        "name" to entity.name.trim().ifBlank { "Wallet" }.take(120),
        "type" to entity.type.name,
        "balance" to entity.balance,
        "creditLimit" to entity.creditLimit.coerceAtLeast(0.0),
        "bankOrProvider" to entity.bankOrProvider.trim().take(120),
        "accountSubtype" to entity.accountSubtype.trim().take(80),
        "cardNetwork" to entity.cardNetwork.trim().take(60),
        "accountNumberLast4" to entity.accountNumberLast4.trim().takeLast(8),
        "colorArgb" to entity.colorArgb,
        "currencyCode" to entity.currencyCode.trim().ifBlank { "BDT" }.take(8),
        "sortOrder" to sortOrder.coerceAtLeast(0),
        "localCreatedAtMillis" to entity.createdAt.coerceAtLeast(0L),
        "updatedAt" to FieldValue.serverTimestamp()
    )

    private fun preserveMetadataTagsWithinLimit(rawNote: String, maxChars: Int = 500): String {
        val trimmed = rawNote.trim()
        if (trimmed.length <= maxChars) return trimmed
        val catId = com.example.data.model.LoanCategoryCodec.parseAnyCategoryId(trimmed)
        val subcatId = com.example.data.model.LoanCategoryCodec.parseSubcategoryId(trimmed)
        if (catId == null && subcatId == null) return trimmed.take(maxChars)
        val tagSuffix = com.example.data.model.LoanCategoryCodec.encodeCategoryAndSubcategoryTags(
            userNote = "",
            categoryId = catId,
            subcategoryId = subcatId
        )
        if (tagSuffix.isBlank()) return trimmed.take(maxChars)
        val allowedBody = (maxChars - tagSuffix.length - 1).coerceAtLeast(0)
        val cleanBody = com.example.data.model.LoanCategoryCodec.stripTag(trimmed).take(allowedBody).trimEnd()
        return if (cleanBody.isBlank()) tagSuffix.take(maxChars) else "$cleanBody $tagSuffix"
    }

    fun transactionCreateMap(uid: String, entity: TransactionEntity): Map<String, Any> = mapOf<String, Any?>(
        "userId" to uid,
        "localId" to entity.id.coerceAtLeast(1L),
        "title" to entity.title.trim().ifBlank { "Transaction" }.take(160),
        "amount" to entity.amount.coerceAtLeast(0.01),
        "type" to entity.type.name,
        "category" to entity.category.name.take(60),
        "subcategory" to entity.subcategory.trim().take(80),
        "accountLocalId" to entity.accountId.coerceAtLeast(1L),
        "toAccountLocalId" to entity.toAccountId?.takeIf { it >= 1L },
        "note" to preserveMetadataTagsWithinLimit(entity.note, 500),
        "currencyCode" to entity.currencyCode.trim().ifBlank { "BDT" }.take(8),
        "timestampMillis" to entity.timestamp.coerceAtLeast(0L),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null }.mapValues { it.value!! }

    fun transactionUpdateMap(entity: TransactionEntity): Map<String, Any> = mapOf<String, Any?>(
        "localId" to entity.id.coerceAtLeast(1L),
        "title" to entity.title.trim().ifBlank { "Transaction" }.take(160),
        "amount" to entity.amount.coerceAtLeast(0.01),
        "type" to entity.type.name,
        "category" to entity.category.name.take(60),
        "subcategory" to entity.subcategory.trim().take(80),
        "accountLocalId" to entity.accountId.coerceAtLeast(1L),
        "toAccountLocalId" to entity.toAccountId?.takeIf { it >= 1L },
        "note" to preserveMetadataTagsWithinLimit(entity.note, 500),
        "currencyCode" to entity.currencyCode.trim().ifBlank { "BDT" }.take(8),
        "timestampMillis" to entity.timestamp.coerceAtLeast(0L),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null }.mapValues { it.value!! }

    fun goalCreateMap(uid: String, entity: SavingsGoalEntity): Map<String, Any> = mapOf<String, Any?>(
        "userId" to uid,
        "localId" to entity.id.coerceAtLeast(1L),
        "name" to entity.name.trim().ifBlank { "Goal" }.take(120),
        "targetAmount" to entity.targetAmount.coerceAtLeast(0.01),
        "savedAmount" to entity.savedAmount.coerceAtLeast(0.0),
        "dueDateMillis" to entity.dueDateMillis?.takeIf { it >= 0L },
        "colorArgb" to entity.colorArgb,
        "currencyCode" to AppCurrency.fromCode(entity.currencyCode).code.take(8),
        "localCreatedAtMillis" to entity.createdAt.coerceAtLeast(0L),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null }.mapValues { it.value!! }

    fun goalUpdateMap(entity: SavingsGoalEntity): Map<String, Any> = mapOf<String, Any?>(
        "localId" to entity.id.coerceAtLeast(1L),
        "name" to entity.name.trim().ifBlank { "Goal" }.take(120),
        "targetAmount" to entity.targetAmount.coerceAtLeast(0.01),
        "savedAmount" to entity.savedAmount.coerceAtLeast(0.0),
        "dueDateMillis" to entity.dueDateMillis?.takeIf { it >= 0L },
        "colorArgb" to entity.colorArgb,
        "currencyCode" to AppCurrency.fromCode(entity.currencyCode).code.take(8),
        "localCreatedAtMillis" to entity.createdAt.coerceAtLeast(0L),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null }.mapValues { it.value!! }

    fun loanCreateMap(uid: String, entity: LoanEntity): Map<String, Any> = mapOf<String, Any?>(
        "userId" to uid,
        "localId" to entity.id.coerceAtLeast(1L),
        "personName" to entity.personName.trim().ifBlank { "Contact" }.take(120),
        "loanType" to entity.loanType.name,
        "totalAmount" to entity.totalAmount.coerceAtLeast(0.01),
        "paidAmount" to entity.paidAmount.coerceAtLeast(0.0),
        "note" to entity.note.trim().take(500),
        "dueDateMillis" to entity.dueDateMillis?.takeIf { it >= 0L },
        "currencyCode" to entity.currencyCode.trim().ifBlank { "BDT" }.take(8),
        "localCreatedAtMillis" to entity.createdAt.coerceAtLeast(0L),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null }.mapValues { it.value!! }

    fun loanUpdateMap(entity: LoanEntity): Map<String, Any> = mapOf<String, Any?>(
        "localId" to entity.id.coerceAtLeast(1L),
        "personName" to entity.personName.trim().ifBlank { "Contact" }.take(120),
        "loanType" to entity.loanType.name,
        "totalAmount" to entity.totalAmount.coerceAtLeast(0.01),
        "paidAmount" to entity.paidAmount.coerceAtLeast(0.0),
        "note" to entity.note.trim().take(500),
        "dueDateMillis" to entity.dueDateMillis?.takeIf { it >= 0L },
        "currencyCode" to entity.currencyCode.trim().ifBlank { "BDT" }.take(8),
        "localCreatedAtMillis" to entity.createdAt.coerceAtLeast(0L),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null }.mapValues { it.value!! }

    fun budgetCreateMap(uid: String, entity: CategoryBudgetEntity): Map<String, Any> = mapOf(
        "userId" to uid,
        "categoryName" to entity.categoryName.trim().ifBlank { "OTHER" }.take(120),
        "limitAmount" to entity.limitAmount.coerceAtLeast(0.0),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )

    fun budgetUpdateMap(entity: CategoryBudgetEntity): Map<String, Any> = mapOf(
        "categoryName" to entity.categoryName.trim().ifBlank { "OTHER" }.take(120),
        "limitAmount" to entity.limitAmount.coerceAtLeast(0.0),
        "updatedAt" to FieldValue.serverTimestamp()
    )

    // --- Pure Domain Hydrators (used on cloud restore and unit-tested directly) ---

    fun toManagedCategoryItem(rec: FirestoreManagedCategoryRecord): ManagedCategoryItem? {
        val id = rec.categoryId.trim().ifBlank { return null }
        val type = runCatching { TransactionType.valueOf(rec.type) }.getOrDefault(TransactionType.EXPENSE)
        val legacy = rec.legacyCategory?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching { ExpenseCategory.valueOf(raw) }.getOrNull()
        }
        val subs = rec.subcategories.mapNotNull { map ->
            val key = (map["key"] as? String)?.trim().orEmpty()
            val en = (map["en"] as? String)?.trim().orEmpty()
            val bn = (map["bn"] as? String)?.trim().orEmpty()
            if (key.isBlank() && en.isBlank() && bn.isBlank()) null
            else SubcategoryOption(
                key = key.ifBlank { en.ifBlank { bn } },
                en = en.ifBlank { bn.ifBlank { key } },
                bn = bn.ifBlank { en.ifBlank { key } }
            )
        }
        return ManagedCategoryItem(
            id = id,
            type = type,
            en = rec.en.ifBlank { rec.bn.ifBlank { id } },
            bn = rec.bn.ifBlank { rec.en.ifBlank { id } },
            accentColor = Color(rec.colorArgb),
            iconKey = rec.iconKey.ifBlank { "category" },
            isBuiltIn = rec.builtIn,
            isActive = rec.active,
            legacyCategory = legacy,
            subcategories = subs,
            sortOrder = rec.sortOrder.coerceAtLeast(0)
        )
    }

    fun extractCurrencyBudgets(raw: Map<String, Any>?): Map<String, Double> {
        if (raw.isNullOrEmpty()) return emptyMap()
        val out = linkedMapOf<String, Double>()
        raw.forEach { (key, value) ->
            val num = (value as? Number)?.toDouble() ?: (value as? String)?.toDoubleOrNull()
            if (num != null && num.isFinite() && num >= 0.0) {
                out[AppCurrency.fromCode(key).code] = num
            }
        }
        return out
    }

    fun resolveRestoredAccountOrder(
        cloudProfile: FirestoreUserProfile?,
        cloudAccounts: List<FirestoreAccountRecord>
    ): List<Long>? {
        val fromProfile = cloudProfile?.accountOrder?.filter { it >= 1L }?.distinct().orEmpty()
        if (fromProfile.isNotEmpty()) return fromProfile
        val withSort = cloudAccounts.filter { it.sortOrder != null && it.localId >= 1L }
        if (withSort.isNotEmpty()) {
            return cloudAccounts
                .sortedWith(compareBy<FirestoreAccountRecord> { it.sortOrder ?: Int.MAX_VALUE }.thenBy { it.localId })
                .map { it.localId.coerceAtLeast(1L) }
                .distinct()
        }
        return null
    }

    fun hasCloudProfileCustomizations(profile: FirestoreUserProfile?): Boolean {
        if (profile == null) return false
        return profile.monthlyBudget > 0.0 ||
            extractCurrencyBudgets(profile.monthlyBudgetsByCurrency).isNotEmpty() ||
            !profile.accountOrder.isNullOrEmpty() ||
            !profile.categoryOrderExpense.isNullOrEmpty() ||
            !profile.categoryOrderIncome.isNullOrEmpty() ||
            !profile.categoryOrderTransfer.isNullOrEmpty() ||
            !profile.deletedCategoryIds.isNullOrEmpty() ||
            !profile.homeSectionOrder.isNullOrEmpty() ||
            !profile.hiddenHomeSections.isNullOrEmpty() ||
            profile.secondaryCurrencyCode.isNotBlank()
    }

    suspend fun hydrateCloudProfileIntoPrefs(
        prefsRepo: UserPreferencesRepository,
        cloudProfile: FirestoreUserProfile?,
        cloudCategories: List<FirestoreManagedCategoryRecord>,
        cloudAccounts: List<FirestoreAccountRecord>,
        fallbackDisplayName: String
    ) {
        val restoredCategories = cloudCategories
            .sortedBy { it.sortOrder }
            .mapNotNull { toManagedCategoryItem(it) }
        val resolvedAccountOrder = resolveRestoredAccountOrder(cloudProfile, cloudAccounts)
        val currencyBudgets = extractCurrencyBudgets(cloudProfile?.monthlyBudgetsByCurrency)
        val parsedSortMode = cloudProfile?.categorySortMode?.let {
            runCatching { CategorySortMode.valueOf(it) }.getOrNull()
        }
        val parsedHomeOrder = cloudProfile?.homeSectionOrder?.mapNotNull {
            runCatching { HomeSectionId.valueOf(it) }.getOrNull()
        }?.takeIf { it.isNotEmpty() }
        val parsedHiddenHome = cloudProfile?.hiddenHomeSections?.mapNotNull {
            runCatching { HomeSectionId.valueOf(it) }.getOrNull()
        }?.toSet()
        val parsedHomeStyle = cloudProfile?.homeLayoutStyle?.let {
            runCatching { HomeLayoutStyle.valueOf(it) }.getOrNull()
        }
        val parsedLanguage = cloudProfile?.languageCode?.takeIf { it.isNotBlank() }?.let {
            AppLanguage.fromCode(it)
        }
        val parsedThemeMode = cloudProfile?.themeMode?.let {
            runCatching { AppThemeMode.valueOf(it) }.getOrNull()
        }
        val parsedColourTheme = cloudProfile?.colourTheme?.let {
            runCatching { AppColourTheme.valueOf(it) }.getOrNull()
        }
        val parsedStartOfWeek = cloudProfile?.startOfWeek?.let {
            runCatching { StartOfWeek.valueOf(it) }.getOrNull()
        }
        val parsedHonorific = cloudProfile?.voiceAlertHonorific?.takeIf { it.isNotBlank() }?.let {
            VoiceAlertHonorific.fromCode(it)
        }

        prefsRepo.applyCloudProfileCustomizations(
            displayName = cloudProfile?.displayName?.ifBlank { fallbackDisplayName },
            userCountryCode = cloudProfile?.userCountryCode?.takeIf { it.isNotBlank() },
            mainCurrencyCode = cloudProfile?.mainCurrencyCode?.takeIf { it.isNotBlank() },
            secondaryCurrencyCode = cloudProfile?.secondaryCurrencyCode,
            monthlyBudget = cloudProfile?.monthlyBudget,
            monthlyBudgetsByCurrency = currencyBudgets.takeIf { it.isNotEmpty() },
            accountOrder = resolvedAccountOrder,
            categoryOrderExpense = cloudProfile?.categoryOrderExpense,
            categoryOrderIncome = cloudProfile?.categoryOrderIncome,
            categoryOrderTransfer = cloudProfile?.categoryOrderTransfer,
            categorySortMode = parsedSortMode,
            managedCategoryOverrides = if (cloudCategories.isNotEmpty()) restoredCategories else null,
            deletedCategoryIds = cloudProfile?.deletedCategoryIds?.toSet(),
            homeSectionOrder = parsedHomeOrder,
            hiddenHomeSections = parsedHiddenHome,
            homeLayoutStyle = parsedHomeStyle,
            language = parsedLanguage,
            themeMode = parsedThemeMode,
            colourTheme = parsedColourTheme,
            customThemeColorArgb = cloudProfile?.customThemeColorArgb,
            enableSubcategories = cloudProfile?.enableSubcategories,
            autoOpenKeypad = cloudProfile?.autoOpenKeypad,
            defaultAccountId = cloudProfile?.defaultAccountId,
            startOfWeek = parsedStartOfWeek,
            hapticFeedbackEnabled = cloudProfile?.hapticFeedbackEnabled,
            notifBudgetAlerts = cloudProfile?.notifBudgetAlerts,
            notifCreditAlerts = cloudProfile?.notifCreditAlerts,
            notifLoanReminders = cloudProfile?.notifLoanReminders,
            notifDailyReminderEnabled = cloudProfile?.notifDailyReminderEnabled,
            notifDailyReminderHour = cloudProfile?.notifDailyReminderHour,
            notifDailyReminderMinute = cloudProfile?.notifDailyReminderMinute,
            voiceAlertEnabled = cloudProfile?.voiceAlertEnabled,
            voiceAlertHonorific = parsedHonorific,
            notifLoanDayBeforeEnabled = cloudProfile?.notifLoanDayBeforeEnabled,
            notifLoanReminderHour = cloudProfile?.notifLoanReminderHour,
            notifLoanReminderMinute = cloudProfile?.notifLoanReminderMinute,
            notifHighSpendAlertEnabled = cloudProfile?.notifHighSpendAlertEnabled,
            notifDailySpendLimit = cloudProfile?.notifDailySpendLimit
        )
    }
}

/**
 * Central Firebase Firestore data store connected to the app's accounts/cards, transactions
 * (including entries created via Voice Entry and Receipt Scan), goals, loans, budgets,
 * custom categories/sub-categories, ordering, and user profile customizations.
 *
 * - Strictly connects to the provisioned named database (`R.string.firestore_database_id`).
 * - Always operates asynchronously in the background so local Room storage stays instant and
 *   completely non-blocking offline or in Guest Mode.
 * - Strictly requires a signed-in Google Firebase Auth `uid` (`Firebase.auth.currentUser?.uid`)
 *   and isolates all documents under `/users/{uid}/...`.
 */
class FirestoreFinanceRepository(context: Context) {

    private val appContext = context.applicationContext
    private val activeListeners = mutableListOf<ListenerRegistration>()

    private fun getFirestoreOrNull(): FirebaseFirestore? {
        return try {
            if (FirebaseApp.getApps(appContext).isEmpty()) {
                FirebaseApp.initializeApp(appContext)
            }
            if (FirebaseApp.getApps(appContext).isEmpty()) return null
            val databaseId = appContext.getString(R.string.firestore_database_id).trim()
            if (databaseId.isBlank()) return null
            FirebaseFirestore.getInstance(databaseId)
        } catch (e: Exception) {
            Log.d(TAG, "Firestore instance unavailable in current environment: ${e.localizedMessage}")
            null
        }
    }

    fun currentAuthenticatedUid(): String? {
        return try {
            if (FirebaseApp.getApps(appContext).isEmpty()) return null
            Firebase.auth.currentUser?.uid?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Detaches all active Firestore snapshot listeners cleanly inside `NonCancellable`
     * before signing out of Firebase Auth to prevent teardown PERMISSION_DENIED races.
     */
    suspend fun detachAllListeners() = withContext(NonCancellable) {
        synchronized(activeListeners) {
            activeListeners.forEach { reg -> runCatching { reg.remove() } }
            activeListeners.clear()
        }
    }

    /**
     * Observes the authenticated user's accounts/cards collection in real time.
     * Call ONLY when `uid` is verified from `Firebase.auth.currentUser?.uid`.
     */
    fun observeAccounts(uid: String): Flow<List<FirestoreAccountRecord>> = callbackFlow {
        val db = getFirestoreOrNull()
        if (db == null || uid.isBlank()) {
            close()
            return@callbackFlow
        }
        val path = "users/$uid/accounts"
        val registration = db.collection("users")
            .document(uid)
            .collection("accounts")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    val wrapped = handleFirestoreError(error, OperationType.LIST, path)
                    close(wrapped)
                    return@addSnapshotListener
                }
                val items = snapshot?.documents?.mapNotNull { doc ->
                    doc.toObject(
                        FirestoreAccountRecord::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }.orEmpty()
                trySend(items)
            }
        synchronized(activeListeners) { activeListeners.add(registration) }
        awaitClose {
            registration.remove()
            synchronized(activeListeners) { activeListeners.remove(registration) }
        }
    }

    /**
     * Pushes the complete current central Room data store and all account-scoped customizations
     * (cards/accounts + ordering, transactions, goals + currency, loans, category budgets,
     * custom categories/sub-categories + ordering, multi-currency monthly budgets, and profile prefs)
     * to Firestore under `/users/{uid}/...` in a non-blocking background pass.
     */
    suspend fun pushCentralStoreSnapshot(
        roomDb: AppDatabase,
        prefs: UserPrefs
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val uid = currentAuthenticatedUid() ?: return@withContext Result.success(Unit)
        val fs = getFirestoreOrNull() ?: return@withContext Result.success(Unit)
        val userDoc = fs.collection("users").document(uid)
        val userPath = "users/$uid"

        try {
            // 1. User profile, multi-currency monthly budgets, ordering & customization preferences
            upsertPreservingCreatedAt(
                docRef = userDoc,
                createMap = FirestorePayloadMapper.profileCreateMap(uid, prefs),
                updateMap = FirestorePayloadMapper.profileUpdateMap(prefs),
                path = userPath
            )

            // 2. Custom & overridden categories/sub-categories with explicit sortOrder
            val activeCategoryDocIds = mutableSetOf<String>()
            prefs.managedCategoryOverrides.forEachIndexed { idx, cat ->
                val orderList = prefs.categoryOrderFor(cat.type)
                val resolvedOrder = orderList.indexOf(cat.id)
                    .takeIf { it >= 0 }
                    ?: cat.sortOrder.takeIf { it in 0 until Int.MAX_VALUE }
                    ?: idx
                val docId = FirestorePayloadMapper.categoryDocId(cat.id)
                activeCategoryDocIds.add(docId)
                upsertPreservingCreatedAt(
                    docRef = userDoc.collection("categories").document(docId),
                    createMap = FirestorePayloadMapper.managedCategoryCreateMap(uid, cat, resolvedOrder),
                    updateMap = FirestorePayloadMapper.managedCategoryUpdateMap(cat, resolvedOrder),
                    path = "$userPath/categories/$docId"
                )
            }
            // Prune deleted categories from cloud so they never resurrect after reinstall
            runCatching {
                val existingCats = userDoc.collection("categories").get().awaitTask()
                existingCats.documents.forEach { doc ->
                    if (doc.id !in activeCategoryDocIds) {
                        doc.reference.delete().awaitTask()
                    }
                }
            }

            // 3. Accounts / Cards (including explicit sortOrder)
            val accounts = roomDb.accountDao().getAllAccountsOnce()
            val orderIndexMap = prefs.accountOrder.withIndex().associate { (i, id) -> id to i }
            accounts.forEachIndexed { fallbackIdx, acc ->
                val resolvedAccOrder = orderIndexMap[acc.id] ?: (prefs.accountOrder.size + fallbackIdx)
                val docId = FirestorePayloadMapper.accountDocId(acc.id)
                upsertPreservingCreatedAt(
                    docRef = userDoc.collection("accounts").document(docId),
                    createMap = FirestorePayloadMapper.accountCreateMap(uid, acc, resolvedAccOrder),
                    updateMap = FirestorePayloadMapper.accountUpdateMap(acc, resolvedAccOrder),
                    path = "$userPath/accounts/$docId"
                )
            }

            // 4. Transactions (including Voice Entry, Receipt Scan, manual entries & transfers)
            val transactions = roomDb.transactionDao().getAllTransactionsOnce()
            transactions.forEach { tx ->
                val docId = FirestorePayloadMapper.transactionDocId(tx.id)
                upsertPreservingCreatedAt(
                    docRef = userDoc.collection("transactions").document(docId),
                    createMap = FirestorePayloadMapper.transactionCreateMap(uid, tx),
                    updateMap = FirestorePayloadMapper.transactionUpdateMap(tx),
                    path = "$userPath/transactions/$docId"
                )
            }

            // 5. Savings Goals (including currencyCode)
            val goals = roomDb.savingsGoalDao().getAllGoalsOnce()
            goals.forEach { goal ->
                val docId = FirestorePayloadMapper.goalDocId(goal.id)
                upsertPreservingCreatedAt(
                    docRef = userDoc.collection("goals").document(docId),
                    createMap = FirestorePayloadMapper.goalCreateMap(uid, goal),
                    updateMap = FirestorePayloadMapper.goalUpdateMap(goal),
                    path = "$userPath/goals/$docId"
                )
            }

            // 6. Loans / Debts & Dues
            val loans = roomDb.loanDao().getAllLoansOnce()
            loans.forEach { loan ->
                val docId = FirestorePayloadMapper.loanDocId(loan.id)
                upsertPreservingCreatedAt(
                    docRef = userDoc.collection("loans").document(docId),
                    createMap = FirestorePayloadMapper.loanCreateMap(uid, loan),
                    updateMap = FirestorePayloadMapper.loanUpdateMap(loan),
                    path = "$userPath/loans/$docId"
                )
            }

            // 7. Category Budgets (multi-currency & custom categories)
            val budgets = roomDb.categoryBudgetDao().getAllCategoryBudgetsOnce()
            val activeBudgetDocIds = mutableSetOf<String>()
            budgets.forEach { budget ->
                val docId = FirestorePayloadMapper.budgetDocId(budget.categoryName)
                activeBudgetDocIds.add(docId)
                upsertPreservingCreatedAt(
                    docRef = userDoc.collection("budgets").document(docId),
                    createMap = FirestorePayloadMapper.budgetCreateMap(uid, budget),
                    updateMap = FirestorePayloadMapper.budgetUpdateMap(budget),
                    path = "$userPath/budgets/$docId"
                )
            }
            runCatching {
                val existingBudgets = userDoc.collection("budgets").get().awaitTask()
                existingBudgets.documents.forEach { doc ->
                    if (doc.id !in activeBudgetDocIds) {
                        doc.reference.delete().awaitTask()
                    }
                }
            }

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val wrapped = handleFirestoreError(e, OperationType.WRITE, userPath)
            Result.failure(wrapped)
        }
    }

    suspend fun deleteAccountDoc(localAccountId: Long): Result<Unit> =
        deleteSubcollectionDoc("accounts", FirestorePayloadMapper.accountDocId(localAccountId))

    suspend fun deleteTransactionDoc(localTransactionId: Long): Result<Unit> =
        deleteSubcollectionDoc("transactions", FirestorePayloadMapper.transactionDocId(localTransactionId))

    suspend fun deleteGoalDoc(localGoalId: Long): Result<Unit> =
        deleteSubcollectionDoc("goals", FirestorePayloadMapper.goalDocId(localGoalId))

    suspend fun deleteLoanDoc(localLoanId: Long): Result<Unit> =
        deleteSubcollectionDoc("loans", FirestorePayloadMapper.loanDocId(localLoanId))

    suspend fun deleteCategoryDoc(categoryId: String): Result<Unit> =
        deleteSubcollectionDoc("categories", FirestorePayloadMapper.categoryDocId(categoryId))

    suspend fun clearAllUserSubcollections(): Result<Unit> = withContext(Dispatchers.IO) {
        val uid = currentAuthenticatedUid() ?: return@withContext Result.success(Unit)
        val fs = getFirestoreOrNull() ?: return@withContext Result.success(Unit)
        val userDoc = fs.collection("users").document(uid)
        val subcollections = listOf("accounts", "transactions", "goals", "loans", "budgets", "categories")
        try {
            subcollections.forEach { sub ->
                val snap = userDoc.collection(sub).get().awaitTask()
                snap.documents.forEach { doc ->
                    doc.reference.delete().awaitTask()
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val wrapped = handleFirestoreError(e, OperationType.DELETE, "users/$uid")
            Result.failure(wrapped)
        }
    }

    /**
     * Reconciles Firestore and the local Room/DataStore central data store upon Google Sign-In:
     * - If local Room DB is empty (e.g., after reinstall or account switch) and Firestore has saved
     *   records or customizations, hydrates BOTH Room and DataStore (custom categories, sub-categories,
     *   category/account ordering, multi-currency budgets, goals, loans, and preferences) from Firestore.
     * - Otherwise pushes the local central data store up to Firestore so cloud & device stay in sync.
     */
    suspend fun reconcileOnSignIn(
        roomDb: AppDatabase,
        prefsRepo: UserPreferencesRepository,
        currentPrefs: UserPrefs
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        val uid = currentAuthenticatedUid() ?: return@withContext Result.success(false)
        val fs = getFirestoreOrNull() ?: return@withContext Result.success(false)
        val userDoc = fs.collection("users").document(uid)
        val userPath = "users/$uid"

        try {
            val localAccounts = roomDb.accountDao().getAllAccountsOnce()
            val localTransactions = roomDb.transactionDao().getAllTransactionsOnce()
            val localGoals = roomDb.savingsGoalDao().getAllGoalsOnce()
            val localLoans = roomDb.loanDao().getAllLoansOnce()
            val localBudgets = roomDb.categoryBudgetDao().getAllCategoryBudgetsOnce()
            val localHasData = localAccounts.isNotEmpty() ||
                localTransactions.isNotEmpty() ||
                localGoals.isNotEmpty() ||
                localLoans.isNotEmpty() ||
                localBudgets.isNotEmpty()

            if (!localHasData) {
                val cloudAccounts = userDoc.collection("accounts").get().awaitTask().documents.mapNotNull {
                    it.toObject(FirestoreAccountRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                val cloudTransactions = userDoc.collection("transactions").get().awaitTask().documents.mapNotNull {
                    it.toObject(FirestoreTransactionRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                val cloudGoals = userDoc.collection("goals").get().awaitTask().documents.mapNotNull {
                    it.toObject(FirestoreSavingsGoalRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                val cloudLoans = userDoc.collection("loans").get().awaitTask().documents.mapNotNull {
                    it.toObject(FirestoreLoanRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                val cloudBudgets = userDoc.collection("budgets").get().awaitTask().documents.mapNotNull {
                    it.toObject(FirestoreCategoryBudgetRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                val cloudCategories = userDoc.collection("categories").get().awaitTask().documents.mapNotNull {
                    it.toObject(FirestoreManagedCategoryRecord::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                val cloudProfile = userDoc.get().awaitTask().toObject(
                    FirestoreUserProfile::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )

                val cloudHasData = cloudAccounts.isNotEmpty() ||
                    cloudTransactions.isNotEmpty() ||
                    cloudGoals.isNotEmpty() ||
                    cloudLoans.isNotEmpty() ||
                    cloudBudgets.isNotEmpty() ||
                    cloudCategories.isNotEmpty() ||
                    FirestorePayloadMapper.hasCloudProfileCustomizations(cloudProfile)

                if (cloudHasData) {
                    roomDb.withTransaction {
                        if (cloudAccounts.isNotEmpty()) {
                            roomDb.accountDao().insertAccounts(
                                cloudAccounts
                                    .sortedWith(compareBy<FirestoreAccountRecord> { it.sortOrder ?: Int.MAX_VALUE }.thenBy { it.localId })
                                    .map { rec ->
                                        AccountEntity(
                                            id = rec.localId.coerceAtLeast(1L),
                                            name = rec.name,
                                            type = runCatching { AccountType.valueOf(rec.type) }.getOrDefault(AccountType.CASH),
                                            balance = rec.balance,
                                            creditLimit = rec.creditLimit,
                                            bankOrProvider = rec.bankOrProvider,
                                            accountSubtype = rec.accountSubtype,
                                            cardNetwork = rec.cardNetwork,
                                            accountNumberLast4 = rec.accountNumberLast4,
                                            colorArgb = rec.colorArgb,
                                            currencyCode = rec.currencyCode.ifBlank { "BDT" },
                                            createdAt = rec.localCreatedAtMillis.takeIf { it > 0L }
                                                ?: System.currentTimeMillis()
                                        )
                                    }
                            )
                        }
                        if (cloudTransactions.isNotEmpty()) {
                            roomDb.transactionDao().insertTransactions(
                                cloudTransactions.map { rec ->
                                    TransactionEntity(
                                        id = rec.localId.coerceAtLeast(1L),
                                        title = rec.title,
                                        amount = rec.amount,
                                        type = runCatching { TransactionType.valueOf(rec.type) }
                                            .getOrDefault(TransactionType.EXPENSE),
                                        category = runCatching { ExpenseCategory.valueOf(rec.category) }
                                            .getOrDefault(ExpenseCategory.OTHER),
                                        subcategory = rec.subcategory,
                                        accountId = rec.accountLocalId.coerceAtLeast(1L),
                                        toAccountId = rec.toAccountLocalId,
                                        note = rec.note,
                                        currencyCode = rec.currencyCode.ifBlank { "BDT" },
                                        timestamp = rec.timestampMillis.takeIf { it > 0L }
                                            ?: System.currentTimeMillis()
                                    )
                                }
                            )
                        }
                        if (cloudGoals.isNotEmpty()) {
                            roomDb.savingsGoalDao().insertGoals(
                                cloudGoals.map { rec ->
                                    SavingsGoalEntity(
                                        id = rec.localId.coerceAtLeast(1L),
                                        name = rec.name,
                                        targetAmount = rec.targetAmount,
                                        savedAmount = rec.savedAmount,
                                        dueDateMillis = rec.dueDateMillis,
                                        colorArgb = rec.colorArgb,
                                        createdAt = rec.localCreatedAtMillis.takeIf { it > 0L }
                                            ?: System.currentTimeMillis(),
                                        currencyCode = AppCurrency.fromCode(rec.currencyCode).code
                                    )
                                }
                            )
                        }
                        if (cloudLoans.isNotEmpty()) {
                            roomDb.loanDao().insertLoans(
                                cloudLoans.map { rec ->
                                    LoanEntity(
                                        id = rec.localId.coerceAtLeast(1L),
                                        personName = rec.personName,
                                        loanType = runCatching { LoanType.valueOf(rec.loanType) }
                                            .getOrDefault(LoanType.I_OWE),
                                        totalAmount = rec.totalAmount,
                                        paidAmount = rec.paidAmount,
                                        note = rec.note,
                                        dueDateMillis = rec.dueDateMillis,
                                        createdAt = rec.localCreatedAtMillis.takeIf { it > 0L }
                                            ?: System.currentTimeMillis(),
                                        currencyCode = rec.currencyCode.ifBlank { "BDT" }
                                    )
                                }
                            )
                        }
                        if (cloudBudgets.isNotEmpty()) {
                            roomDb.categoryBudgetDao().insertCategoryBudgets(
                                cloudBudgets.map { rec ->
                                    CategoryBudgetEntity(
                                        categoryName = rec.categoryName,
                                        limitAmount = rec.limitAmount
                                    )
                                }
                            )
                        }
                    }

                    FirestorePayloadMapper.hydrateCloudProfileIntoPrefs(
                        prefsRepo = prefsRepo,
                        cloudProfile = cloudProfile,
                        cloudCategories = cloudCategories,
                        cloudAccounts = cloudAccounts,
                        fallbackDisplayName = currentPrefs.userName
                    )
                    return@withContext Result.success(true)
                }
            }

            // Local has records (or cloud was empty): push central data store up cleanly
            pushCentralStoreSnapshot(roomDb, currentPrefs).map { false }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val wrapped = handleFirestoreError(e, OperationType.GET, userPath)
            Result.failure(wrapped)
        }
    }

    private suspend fun deleteSubcollectionDoc(subcollection: String, docId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            val uid = currentAuthenticatedUid() ?: return@withContext Result.success(Unit)
            val fs = getFirestoreOrNull() ?: return@withContext Result.success(Unit)
            val path = "users/$uid/$subcollection/$docId"
            try {
                fs.collection("users").document(uid).collection(subcollection).document(docId).delete().awaitTask()
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val wrapped = handleFirestoreError(e, OperationType.DELETE, path)
                Result.failure(wrapped)
            }
        }

    private suspend fun upsertPreservingCreatedAt(
        docRef: DocumentReference,
        createMap: Map<String, Any>,
        updateMap: Map<String, Any>,
        path: String
    ) {
        try {
            val existing = docRef.get().awaitTask()
            if (existing.exists()) {
                docRef.update(updateMap).awaitTask()
            } else {
                docRef.set(createMap).awaitTask()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw handleFirestoreError(e, OperationType.WRITE, path)
        }
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { result ->
            if (cont.isActive) cont.resume(result)
        }
        addOnFailureListener { exc ->
            if (cont.isActive) cont.resumeWithException(exc)
        }
        addOnCanceledListener {
            cont.cancel()
        }
    }
}
