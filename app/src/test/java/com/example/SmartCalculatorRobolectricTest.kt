package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.core.CalculatorEngine
import com.example.data.local.AccountEntity
import com.example.data.model.AccountType
import com.example.data.model.TransactionType
import com.example.localization.AppLanguage
import com.example.localization.StringsProvider
import com.example.ui.screens.SmartTransactionModal
import com.example.ui.theme.AmarHisabTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class SmartCalculatorRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun calculatorEngineSupportsPrecedencePercentagesDecimalsAndExpressionFormatting() {
        // Operator precedence
        assertEquals(400.0, CalculatorEngine.evaluate("250+75×2")!!, 0.0001)
        assertEquals(690.0, CalculatorEngine.evaluate("450+120×2")!!, 0.0001)
        assertEquals(150.5, CalculatorEngine.evaluate("301÷2")!!, 0.0001)

        // Financial percentage semantics
        assertEquals(900.0, CalculatorEngine.evaluate("1000-10%")!!, 0.0001)
        assertEquals(1150.0, CalculatorEngine.evaluate("1000+15%")!!, 0.0001)
        assertEquals(30.0, CalculatorEngine.evaluate("200×15%")!!, 0.0001)
        assertEquals(0.5, CalculatorEngine.evaluate("50%")!!, 0.0001)

        // Division by zero detection
        assertTrue(CalculatorEngine.isDivisionByZero("50÷0"))
        assertNull(CalculatorEngine.evaluate("50÷0"))
        assertFalse(CalculatorEngine.isDivisionByZero("50÷2"))

        // Readable expression display
        assertEquals("250 + 75 × 2", CalculatorEngine.formatExpressionDisplay("250+75×2"))
        assertEquals("1000 - 10%", CalculatorEngine.formatExpressionDisplay("1000-10%"))

        // Duplicate decimal guard & currency decimal-place limits
        var expr = ""
        listOf(".", "5", ".", "2", "9").forEach { key ->
            expr = CalculatorEngine.applyKeypadInput(expr, key, maxDecimals = 2)
        }
        assertEquals("0.52", expr)

        // KWD allows 3 decimal places
        var kwdExpr = ""
        listOf("1", ".", "2", "5", "5", "9").forEach { key ->
            kwdExpr = CalculatorEngine.applyKeypadInput(kwdExpr, key, maxDecimals = 3)
        }
        assertEquals("1.255", kwdExpr)
        assertEquals("1.255", CalculatorEngine.formatResult(1.255, maxDecimals = 3))

        // 0-decimal currency (e.g., JPY) blocks decimal point
        var jpyExpr = ""
        listOf("5", ".", "2").forEach { key ->
            jpyExpr = CalculatorEngine.applyKeypadInput(jpyExpr, key, maxDecimals = 0)
        }
        assertEquals("52", jpyExpr)
    }

    @Test
    fun smartTransactionAmountBoxRemovesRedundantHelperTextAndCalculatesPrecedenceAndPercentage() {
        val accounts = listOf(
            AccountEntity(
                id = 1L,
                name = "Cash Wallet",
                bankOrProvider = "Cash",
                type = AccountType.CASH,
                balance = 5000.0,
                colorArgb = 0xFF10B981L,
                currencyCode = "BDT"
            )
        )
        var savedAmount = 0.0

        composeRule.setContent {
            AmarHisabTheme(darkTheme = true, isBangla = true) {
                SmartTransactionModal(
                    accounts = accounts,
                    initialMode = TransactionType.EXPENSE,
                    defaultAccountId = 1L,
                    autoOpenKeypad = true,
                    enableSubcategories = false,
                    hapticEnabled = false,
                    language = AppLanguage.BN,
                    strings = StringsProvider.bangla,
                    defaultCurrencyCode = "BDT",
                    onDismiss = {},
                    onSaveExpenseOrIncome = { _, amount, _, _, _, _, _, _ -> savedAmount = amount },
                    onExecuteTransfer = { _, _, _, _, _ -> }
                )
            }
        }

        composeRule.waitForIdle()

        // 1. Clean header "পরিমাণ (BDT)" + currency badge, with NO redundant calculator helper text
        composeRule.onNodeWithTag("calc_amount_header_title").assertIsDisplayed()
        composeRule.onNodeWithText("পরিমাণ (BDT)").assertIsDisplayed()
        composeRule.onNodeWithTag("calc_currency_badge").assertIsDisplayed()
        composeRule.onNodeWithText("ক্যালকুলেটর দিয়ে হিসাব করুন").assertDoesNotExist()
        composeRule.onNodeWithText("BDT ক্যালকুলেটর দিয়ে হিসাব করুন").assertDoesNotExist()

        // 2. Enter 250 + 75 × 2 -> verify live expression preview & precedence result (400)
        listOf("2", "5", "0", "+", "7", "5", "×", "2").forEach { k ->
            composeRule.onNodeWithTag("calc_key_$k").performClick()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("calc_expression_preview").assertIsDisplayed()
        composeRule.onNodeWithText("250 + 75 × 2").assertIsDisplayed()

        // Tap "=" to resolve cleanly
        composeRule.onNodeWithTag("calc_key_=").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("250 + 75 × 2 =").assertIsDisplayed()

        // Toggle keypad off and back on via "কিপ্যাড বন্ধ করুন"
        composeRule.onNodeWithTag("calc_keypad_toggle_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("calc_manual_amount_input").assertIsDisplayed()
        composeRule.onNodeWithTag("calc_keypad_toggle_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("smart_calculator_keypad").assertIsDisplayed()

        // Clear and enter 1000 - 10% (= 900) and save directly without tapping "="
        composeRule.onNodeWithTag("calc_key_C").performScrollTo().performClick()
        listOf("1", "0", "00", "-", "1", "0", "%").forEach { k ->
            composeRule.onNodeWithTag("calc_key_$k").performClick()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("1000 - 10%").assertIsDisplayed()

        composeRule.onNodeWithTag("tx_save_button")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(900.0, savedAmount, 0.001)
    }

    @Test
    fun smartTransactionCalculatorHandlesKwdThreeDecimalsAndBlocksDivisionByZero() {
        val accounts = listOf(
            AccountEntity(
                id = 2L,
                name = "KFH Card",
                bankOrProvider = "KFH",
                type = AccountType.DEBIT_BANK,
                balance = 50.0,
                colorArgb = 0xFF006A4EL,
                currencyCode = "KWD"
            )
        )
        var savedAmount = 0.0

        composeRule.setContent {
            AmarHisabTheme(darkTheme = true, isBangla = false) {
                SmartTransactionModal(
                    accounts = accounts,
                    initialMode = TransactionType.EXPENSE,
                    defaultAccountId = 2L,
                    autoOpenKeypad = true,
                    enableSubcategories = false,
                    hapticEnabled = false,
                    language = AppLanguage.EN,
                    strings = StringsProvider.english,
                    defaultCurrencyCode = "KWD",
                    onDismiss = {},
                    onSaveExpenseOrIncome = { _, amount, _, _, _, _, _, _ -> savedAmount = amount },
                    onExecuteTransfer = { _, _, _, _, _ -> }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Amount (KWD)").assertIsDisplayed()

        // Division by zero shows error and disables save
        listOf("5", "÷", "0").forEach { k ->
            composeRule.onNodeWithTag("calc_key_$k").performClick()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("calc_div_zero_error").assertIsDisplayed()
        composeRule.onNodeWithTag("tx_save_button").performScrollTo().assertIsNotEnabled()

        // Clear and enter 3-decimal KWD value 1.255 (extra 9 ignored by 3-decimal limit)
        composeRule.onNodeWithTag("calc_key_C").performScrollTo().performClick()
        listOf("1", ".", "2", "5", "5", "9").forEach { k ->
            composeRule.onNodeWithTag("calc_key_$k").performClick()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("calc_div_zero_error").assertDoesNotExist()
        composeRule.onNodeWithTag("tx_save_button")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(1.255, savedAmount, 0.0001)
    }
}
