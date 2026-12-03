package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.AccountEntity
import com.example.data.market.MarketSnapshot
import com.example.data.model.AccountNameResolver
import com.example.data.model.AccountType
import com.example.data.model.AppCountry
import com.example.data.model.AppCurrency
import com.example.data.model.BankSubtype
import com.example.data.model.BusinessSectorCatalog
import com.example.data.model.BusinessSectorPreset
import com.example.data.model.CardColorCatalog
import com.example.data.model.CardNetwork
import com.example.data.model.InternationalBank
import com.example.data.model.InternationalBankCatalog
import com.example.data.model.InternationalMfsCatalog
import com.example.data.model.InternationalMfsProvider
import com.example.data.model.defaultColorForCash
import com.example.localization.AppLanguage
import com.example.localization.AppStrings
import com.example.localization.BdtFormatter
import com.example.ui.components.AccountVisualCard
import com.example.ui.components.AppCountryPickerSheet
import com.example.ui.components.AppCurrencyPickerSheet
import com.example.ui.components.CardColorMath
import com.example.ui.components.CustomCardColorPickerSheet
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalCrystalColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddAccountWizardSheet(
    language: AppLanguage,
    strings: AppStrings,
    onDismiss: () -> Unit,
    onSaveAccount: (AccountEntity) -> Unit,
    defaultCurrencyCode: String = "BDT",
    secondaryCurrencyCode: String = "",
    userCountryCode: String = "BD",
    marketSnapshot: MarketSnapshot = MarketSnapshot.defaultReference(),
    existingAccount: AccountEntity? = null
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val crystal = LocalCrystalColors.current
    val isEditing = existingAccount != null

    val initialCountry = remember(userCountryCode, existingAccount?.id) {
        val profileCountry = AppCountry.fromCode(userCountryCode)
        if (existingAccount != null) {
            InternationalMfsCatalog.resolveCountryForExistingAccount(existingAccount, profileCountry)
        } else {
            profileCountry
        }
    }

    val initialBanks = remember(initialCountry) {
        InternationalBankCatalog.banksForCountry(initialCountry)
    }
    val initialMfsList = remember(initialCountry) {
        InternationalMfsCatalog.providersForCountry(initialCountry)
    }

    val matchedExistingBank = remember(existingAccount?.id, initialCountry) {
        if (existingAccount != null &&
            (existingAccount.type == AccountType.DEBIT_BANK || existingAccount.type == AccountType.CREDIT_CARD)
        ) {
            InternationalMfsCatalog.findMatchingBank(initialCountry, existingAccount.bankOrProvider)
        } else null
    }
    val matchedExistingMfs = remember(existingAccount?.id, initialCountry) {
        if (existingAccount != null && existingAccount.type == AccountType.MFS) {
            InternationalMfsCatalog.findMatchingMfs(initialCountry, existingAccount.bankOrProvider)
        } else null
    }

    var selectedType by remember(existingAccount?.id) {
        mutableStateOf(existingAccount?.type ?: AccountType.DEBIT_BANK)
    }
    var selectedCountry by remember(initialCountry) { mutableStateOf(initialCountry) }
    var selectedBank by remember(existingAccount?.id, initialCountry) {
        mutableStateOf<InternationalBank?>(
            when {
                matchedExistingBank != null -> matchedExistingBank
                existingAccount != null &&
                    (existingAccount.type == AccountType.DEBIT_BANK || existingAccount.type == AccountType.CREDIT_CARD) -> null
                else -> initialBanks.firstOrNull()
            }
        )
    }
    var isManualCustomBank by remember(existingAccount?.id, initialCountry) {
        mutableStateOf(
            when {
                existingAccount != null &&
                    (existingAccount.type == AccountType.DEBIT_BANK || existingAccount.type == AccountType.CREDIT_CARD) ->
                    matchedExistingBank == null
                else -> initialBanks.isEmpty()
            }
        )
    }
    var customBankName by remember(existingAccount?.id) {
        mutableStateOf(
            if (existingAccount != null &&
                (existingAccount.type == AccountType.DEBIT_BANK || existingAccount.type == AccountType.CREDIT_CARD) &&
                matchedExistingBank == null
            ) existingAccount.bankOrProvider else ""
        )
    }

    var selectedMfs by remember(existingAccount?.id, initialCountry) {
        mutableStateOf<InternationalMfsProvider?>(
            when {
                matchedExistingMfs != null -> matchedExistingMfs
                existingAccount != null && existingAccount.type == AccountType.MFS -> null
                else -> initialMfsList.firstOrNull()
            }
        )
    }
    var isManualCustomMfs by remember(existingAccount?.id, initialCountry) {
        mutableStateOf(
            when {
                existingAccount != null && existingAccount.type == AccountType.MFS -> matchedExistingMfs == null
                else -> initialMfsList.isEmpty()
            }
        )
    }
    var customMfsName by remember(existingAccount?.id) {
        mutableStateOf(
            if (existingAccount != null && existingAccount.type == AccountType.MFS && matchedExistingMfs == null) {
                existingAccount.bankOrProvider
            } else ""
        )
    }

    val matchedExistingSector = remember(existingAccount?.id) {
        if (existingAccount != null && existingAccount.type == AccountType.INVESTMENT) {
            BusinessSectorCatalog.findMatchingSector(existingAccount.bankOrProvider)
        } else null
    }
    var selectedBusinessSector by remember(existingAccount?.id) {
        mutableStateOf<BusinessSectorPreset?>(
            when {
                matchedExistingSector != null -> matchedExistingSector
                existingAccount != null && existingAccount.type == AccountType.INVESTMENT -> null
                else -> BusinessSectorCatalog.presets.first()
            }
        )
    }
    var isManualCustomSector by remember(existingAccount?.id) {
        mutableStateOf(
            existingAccount != null &&
                existingAccount.type == AccountType.INVESTMENT &&
                matchedExistingSector == null
        )
    }
    var customSectorName by remember(existingAccount?.id) {
        mutableStateOf(
            if (existingAccount != null && existingAccount.type == AccountType.INVESTMENT && matchedExistingSector == null) {
                existingAccount.bankOrProvider
            } else ""
        )
    }
    var investmentReferenceNote by remember(existingAccount?.id) {
        mutableStateOf(
            if (existingAccount != null && existingAccount.type == AccountType.INVESTMENT) {
                existingAccount.accountSubtype
            } else ""
        )
    }

    var selectedCardColor by remember(existingAccount?.id, initialCountry) {
        mutableStateOf(
            when {
                existingAccount != null -> Color(existingAccount.colorArgb.toInt())
                else -> initialBanks.firstOrNull()?.brandColor ?: CardColorCatalog.swatches.first()
            }
        )
    }
    var customPickedColor by remember(existingAccount?.id, initialCountry) {
        mutableStateOf<Color?>(
            existingAccount?.let { existing ->
                val savedColor = Color(existing.colorArgb.toInt())
                val matchesPreset = CardColorCatalog.swatches.any { it.toArgb() == savedColor.toArgb() }
                val matchesBrand = (matchedExistingBank?.brandColor?.toArgb() == savedColor.toArgb()) ||
                    (matchedExistingMfs?.brandColor?.toArgb() == savedColor.toArgb()) ||
                    (matchedExistingSector?.accentColor?.toArgb() == savedColor.toArgb())
                if (!matchesPreset && !matchesBrand && existing.type != AccountType.CASH) savedColor else null
            }
        )
    }
    var showCustomColorPicker by remember { mutableStateOf(false) }

    var selectedCurrency by remember(existingAccount?.id, initialCountry) {
        mutableStateOf(
            if (existingAccount != null) {
                AppCurrency.fromCode(existingAccount.currencyCode)
            } else {
                initialCountry.suggestedCurrency
            }
        )
    }
    var showCountryPicker by remember { mutableStateOf(false) }
    var showCurrencyPicker by remember { mutableStateOf(false) }

    var selectedSubtype by remember(existingAccount?.id) {
        mutableStateOf(
            if (existingAccount != null && existingAccount.accountSubtype.contains("Saving", ignoreCase = true)) {
                BankSubtype.SAVINGS
            } else BankSubtype.SALARY
        )
    }
    var selectedNetwork by remember(existingAccount?.id) {
        mutableStateOf(
            CardNetwork.entries.firstOrNull {
                existingAccount?.cardNetwork?.equals(it.label, ignoreCase = true) == true
            } ?: CardNetwork.VISA
        )
    }

    var customName by remember(existingAccount?.id) { mutableStateOf(existingAccount?.name ?: "") }
    var digitsOrMobile by remember(existingAccount?.id) {
        mutableStateOf(existingAccount?.accountNumberLast4 ?: "")
    }
    var balanceText by remember(existingAccount?.id) {
        mutableStateOf(
            existingAccount?.let {
                if (it.balance == 0.0) "" else it.balance.toBigDecimal().stripTrailingZeros().toPlainString()
            } ?: ""
        )
    }
    var creditLimitText by remember(existingAccount?.id) {
        mutableStateOf(
            existingAccount?.takeIf { it.creditLimit > 0.0 }?.creditLimit
                ?.toBigDecimal()?.stripTrailingZeros()?.toPlainString() ?: "100000"
        )
    }

    val parsedBalance = balanceText.toDoubleOrNull() ?: 0.0
    val parsedLimit = creditLimitText.toDoubleOrNull() ?: 100000.0

    fun applySelectedCountry(country: AppCountry) {
        selectedCountry = country
        selectedCurrency = country.suggestedCurrency

        val countryBanks = InternationalBankCatalog.banksForCountry(country)
        if (countryBanks.isNotEmpty()) {
            isManualCustomBank = false
            selectedBank = countryBanks.first()
        } else {
            isManualCustomBank = true
            selectedBank = null
        }

        val countryMfs = InternationalMfsCatalog.providersForCountry(country)
        if (countryMfs.isNotEmpty()) {
            isManualCustomMfs = false
            selectedMfs = countryMfs.first()
        } else {
            isManualCustomMfs = true
            selectedMfs = null
        }

        selectedCardColor = when (selectedType) {
            AccountType.MFS -> countryMfs.firstOrNull()?.brandColor ?: CardColorCatalog.swatches.first()
            AccountType.DEBIT_BANK, AccountType.CREDIT_CARD ->
                countryBanks.firstOrNull()?.brandColor ?: CardColorCatalog.swatches.first()
            AccountType.INVESTMENT -> selectedBusinessSector?.accentColor ?: BusinessSectorCatalog.presets.first().accentColor
            AccountType.CASH -> defaultColorForCash()
        }
    }

    val previewColor = when (selectedType) {
        AccountType.DEBIT_BANK, AccountType.CREDIT_CARD, AccountType.MFS, AccountType.INVESTMENT -> selectedCardColor
        AccountType.CASH -> defaultColorForCash()
    }

    val manualFallbackLabel = if (language == AppLanguage.BN) "কাস্টম ব্যাংক" else "Custom Bank"
    val manualMfsFallbackLabel = if (language == AppLanguage.BN) "কাস্টম ওয়ালেট" else "Custom Wallet"
    val manualSectorFallbackLabel = if (language == AppLanguage.BN) "কাস্টম ব্যবসা" else "Custom Business"
    val resolvedProvider = when (selectedType) {
        AccountType.DEBIT_BANK, AccountType.CREDIT_CARD -> {
            if (isManualCustomBank || selectedBank == null) {
                customBankName.trim().ifBlank { manualFallbackLabel }
            } else {
                selectedBank!!.label(language)
            }
        }
        AccountType.MFS -> {
            if (isManualCustomMfs || selectedMfs == null) {
                customMfsName.trim().ifBlank { manualMfsFallbackLabel }
            } else {
                selectedMfs!!.label(language)
            }
        }
        AccountType.INVESTMENT -> {
            if (isManualCustomSector || selectedBusinessSector == null) {
                customSectorName.trim().ifBlank { manualSectorFallbackLabel }
            } else {
                selectedBusinessSector!!.label(language)
            }
        }
        AccountType.CASH -> if (language == AppLanguage.BN) "নগদ টাকা" else "Physical Cash"
    }
    val resolvedSubtype = when (selectedType) {
        AccountType.DEBIT_BANK -> selectedSubtype.label(language)
        AccountType.INVESTMENT -> investmentReferenceNote.trim().take(80)
        else -> ""
    }
    val resolvedNetwork = if (selectedType == AccountType.DEBIT_BANK || selectedType == AccountType.CREDIT_CARD) {
        selectedNetwork.label
    } else ""

    val defaultTitle = AccountNameResolver.defaultAccountName(
        type = selectedType,
        bankOrProvider = resolvedProvider,
        accountSubtype = resolvedSubtype,
        cardNetwork = resolvedNetwork,
        currencyCode = selectedCurrency.code,
        language = language
    )

    val trimmedCustomName = customName.trim()
    val previewAccount = AccountEntity(
        id = existingAccount?.id ?: 0L,
        name = trimmedCustomName.ifBlank { defaultTitle },
        type = selectedType,
        balance = parsedBalance,
        creditLimit = if (selectedType == AccountType.CREDIT_CARD) parsedLimit else 0.0,
        bankOrProvider = resolvedProvider,
        accountSubtype = resolvedSubtype,
        cardNetwork = resolvedNetwork,
        accountNumberLast4 = when (selectedType) {
            AccountType.CASH -> selectedCurrency.code
            AccountType.INVESTMENT -> ""
            else -> digitsOrMobile.trim().ifBlank {
                when (selectedType) {
                    AccountType.MFS -> if (selectedCountry.code == "BD") "017XX-XXXX" else selectedCountry.code
                    else -> "4829"
                }
            }
        },
        colorArgb = previewColor.toArgb().toLong() and 0xFFFFFFFFL,
        currencyCode = selectedCurrency.code
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.testTag("add_account_wizard_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = if (isEditing) {
                    if (language == AppLanguage.BN) "অ্যাকাউন্ট / কার্ড সম্পাদনা করুন" else "Edit Account / Card"
                } else {
                    strings.addAccountWizardTitle
                },
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )

            // Live Real-Time Card Preview
            Text(
                text = strings.liveCardPreview,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
            )
            AccountVisualCard(
                account = previewAccount,
                language = language,
                strings = strings,
                compact = true,
                modifier = Modifier.testTag("wizard_live_card_preview")
            )

            // Account Type Selector (4 types)
            Text(
                text = strings.accountTypeLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    AccountType.DEBIT_BANK to strings.typeDebitBank,
                    AccountType.CREDIT_CARD to strings.typeCreditCard,
                    AccountType.MFS to strings.typeMfs,
                    AccountType.CASH to strings.typeCash,
                    AccountType.INVESTMENT to strings.typeInvestment
                ).forEach { (type, label) ->
                    FilterChip(
                        selected = selectedType == type,
                        onClick = {
                            selectedType = type
                            selectedCurrency = when (type) {
                                AccountType.MFS,
                                AccountType.DEBIT_BANK,
                                AccountType.CREDIT_CARD -> selectedCountry.suggestedCurrency
                                AccountType.CASH,
                                AccountType.INVESTMENT -> AppCurrency.fromCodeOrNull(defaultCurrencyCode)
                                    ?: selectedCountry.suggestedCurrency
                            }
                            if (type == AccountType.MFS) {
                                val countryMfs = InternationalMfsCatalog.providersForCountry(selectedCountry)
                                if (selectedMfs == null && !isManualCustomMfs) {
                                    selectedMfs = countryMfs.firstOrNull()
                                }
                                selectedMfs?.let { selectedCardColor = it.brandColor }
                            } else if (type == AccountType.DEBIT_BANK || type == AccountType.CREDIT_CARD) {
                                selectedBank?.let { selectedCardColor = it.brandColor }
                            } else if (type == AccountType.INVESTMENT) {
                                if (selectedBusinessSector == null && !isManualCustomSector) {
                                    selectedBusinessSector = BusinessSectorCatalog.presets.first()
                                }
                                selectedBusinessSector?.let { selectedCardColor = it.accentColor }
                            }
                        },
                        label = { Text(label) },
                        modifier = Modifier.testTag("wizard_type_${type.name}")
                    )
                }
            }

            // Conditional Wizard Fields per Account Type
            when (selectedType) {
                AccountType.DEBIT_BANK, AccountType.CREDIT_CARD -> {
                    WizardCountrySelectorBlock(
                        selectedCountry = selectedCountry,
                        language = language,
                        strings = strings,
                        onOpenPicker = { showCountryPicker = true },
                        onSelectCountry = { applySelectedCountry(it) }
                    )
                    // Dynamic Country Bank Selection Heading (e.g., "Select Bangladeshi Bank", "Select Kuwait Bank")
                    Text(
                        text = selectedCountry.bankSelectionHeading(language),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("wizard_bank_section_heading")
                    )

                    val countryBanks = remember(selectedCountry) {
                        InternationalBankCatalog.banksForCountry(selectedCountry)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        countryBanks.forEach { bank ->
                            FilterChip(
                                selected = !isManualCustomBank && selectedBank?.id == bank.id,
                                onClick = {
                                    isManualCustomBank = false
                                    selectedBank = bank
                                    selectedCardColor = bank.brandColor
                                    selectedCurrency = bank.defaultCurrency
                                },
                                label = { Text(bank.label(language)) },
                                modifier = Modifier.testTag("wizard_bank_${bank.id}")
                            )
                        }

                        // Always available for every country: Manual / Custom Bank option
                        FilterChip(
                            selected = isManualCustomBank,
                            onClick = { isManualCustomBank = true },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = {
                                Text(
                                    if (language == AppLanguage.BN) {
                                        "ম্যানুয়াল / কাস্টম ব্যাংক"
                                    } else {
                                        "Manual / Custom Bank"
                                    }
                                )
                            },
                            modifier = Modifier.testTag("wizard_bank_custom")
                        )
                    }

                    // Manual / Custom Bank Name input when user chooses Manual / Custom Bank
                    if (isManualCustomBank) {
                        OutlinedTextField(
                            value = customBankName,
                            onValueChange = { customBankName = it.take(60) },
                            label = {
                                Text(
                                    if (language == AppLanguage.BN) {
                                        "ব্যাংক বা কার্ড প্রতিষ্ঠানের নাম লিখুন"
                                    } else {
                                        "Enter Bank / Card Institution Name"
                                    }
                                )
                            },
                            placeholder = {
                                Text(
                                    if (language == AppLanguage.BN) {
                                        "যেমন: Citizens Bank, Private Card..."
                                    } else {
                                        "e.g. Citizens Bank, Local Private Bank..."
                                    }
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("wizard_custom_bank_input")
                        )
                    }

                    // Card Color Picker (preset swatches + active custom color swatch + rainbow "+" custom picker)
                    WizardCardColorSection(
                        selectedColor = selectedCardColor,
                        customPickedColor = customPickedColor,
                        language = language,
                        onSelectPreset = { swatch -> selectedCardColor = swatch },
                        onSelectCustomSwatch = { customColor ->
                            if (selectedCardColor.toArgb() == customColor.toArgb()) {
                                showCustomColorPicker = true
                            } else {
                                selectedCardColor = customColor
                            }
                        },
                        onOpenCustomPicker = { showCustomColorPicker = true }
                    )

                    if (selectedType == AccountType.DEBIT_BANK) {
                        Text(
                            text = strings.accountSubtype,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BankSubtype.entries.forEach { subtype ->
                                FilterChip(
                                    selected = selectedSubtype == subtype,
                                    onClick = { selectedSubtype = subtype },
                                    label = { Text(subtype.label(language)) }
                                )
                            }
                        }
                    }

                    Text(
                        text = strings.cardNetworkLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CardNetwork.entries.forEach { network ->
                            FilterChip(
                                selected = selectedNetwork == network,
                                onClick = { selectedNetwork = network },
                                label = { Text(network.label) }
                            )
                        }
                    }
                }

                AccountType.MFS -> {
                    WizardCountrySelectorBlock(
                        selectedCountry = selectedCountry,
                        language = language,
                        strings = strings,
                        onOpenPicker = { showCountryPicker = true },
                        onSelectCountry = { applySelectedCountry(it) }
                    )

                    Text(
                        text = InternationalMfsCatalog.mfsSelectionHeading(selectedCountry, language),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("wizard_mfs_section_heading")
                    )

                    val countryMfsList = remember(selectedCountry) {
                        InternationalMfsCatalog.providersForCountry(selectedCountry)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        countryMfsList.forEach { provider ->
                            FilterChip(
                                selected = !isManualCustomMfs && selectedMfs?.id == provider.id,
                                onClick = {
                                    isManualCustomMfs = false
                                    selectedMfs = provider
                                    selectedCardColor = provider.brandColor
                                    selectedCurrency = selectedCountry.suggestedCurrency
                                },
                                label = { Text(provider.label(language)) },
                                modifier = Modifier.testTag("wizard_mfs_${provider.id}")
                            )
                        }

                        FilterChip(
                            selected = isManualCustomMfs,
                            onClick = { isManualCustomMfs = true },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = {
                                Text(
                                    if (language == AppLanguage.BN) {
                                        "ম্যানুয়াল / কাস্টম ওয়ালেট"
                                    } else {
                                        "Manual / Custom Wallet"
                                    }
                                )
                            },
                            modifier = Modifier.testTag("wizard_mfs_custom")
                        )
                    }

                    if (isManualCustomMfs) {
                        OutlinedTextField(
                            value = customMfsName,
                            onValueChange = { customMfsName = it.take(60) },
                            label = {
                                Text(
                                    if (language == AppLanguage.BN) {
                                        "এমএফএস বা ডিজিটাল ওয়ালেটের নাম লিখুন"
                                    } else {
                                        "Enter MFS / Digital Wallet Name"
                                    }
                                )
                            },
                            placeholder = {
                                Text(
                                    if (language == AppLanguage.BN) {
                                        "যেমন: Local Wallet, Mobile Pay..."
                                    } else {
                                        "e.g. Local Mobile Pay, Digital Wallet..."
                                    }
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("wizard_custom_mfs_input")
                        )
                    }

                    WizardCardColorSection(
                        selectedColor = selectedCardColor,
                        customPickedColor = customPickedColor,
                        language = language,
                        onSelectPreset = { swatch -> selectedCardColor = swatch },
                        onSelectCustomSwatch = { customColor ->
                            if (selectedCardColor.toArgb() == customColor.toArgb()) {
                                showCustomColorPicker = true
                            } else {
                                selectedCardColor = customColor
                            }
                        },
                        onOpenCustomPicker = { showCustomColorPicker = true }
                    )
                }

                AccountType.INVESTMENT -> {
                    Text(
                        text = strings.businessSectorHeading,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("wizard_investment_sector_heading")
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        BusinessSectorCatalog.presets.forEach { sector ->
                            FilterChip(
                                selected = !isManualCustomSector && selectedBusinessSector?.id == sector.id,
                                onClick = {
                                    isManualCustomSector = false
                                    selectedBusinessSector = sector
                                    selectedCardColor = sector.accentColor
                                },
                                label = { Text(sector.label(language)) },
                                modifier = Modifier.testTag("wizard_sector_${sector.id}")
                            )
                        }

                        FilterChip(
                            selected = isManualCustomSector,
                            onClick = { isManualCustomSector = true },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text(strings.customSectorOptionLabel) },
                            modifier = Modifier.testTag("wizard_sector_custom")
                        )
                    }

                    if (isManualCustomSector) {
                        OutlinedTextField(
                            value = customSectorName,
                            onValueChange = { customSectorName = it.take(60) },
                            label = {
                                Text(
                                    if (language == AppLanguage.BN) {
                                        "ব্যবসার কাস্টম খাতের নাম লিখুন"
                                    } else {
                                        "Enter Custom Business Sector"
                                    }
                                )
                            },
                            placeholder = {
                                Text(
                                    if (language == AppLanguage.BN) {
                                        "যেমন: রেস্টুরেন্ট, গার্মেন্টস, সফটওয়্যার এজেন্সি..."
                                    } else {
                                        "e.g. Restaurant, Garments, Software Agency..."
                                    }
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("wizard_custom_sector_input")
                        )
                    }

                    WizardCardColorSection(
                        selectedColor = selectedCardColor,
                        customPickedColor = customPickedColor,
                        language = language,
                        onSelectPreset = { swatch -> selectedCardColor = swatch },
                        onSelectCustomSwatch = { customColor ->
                            if (selectedCardColor.toArgb() == customColor.toArgb()) {
                                showCustomColorPicker = true
                            } else {
                                selectedCardColor = customColor
                            }
                        },
                        onOpenCustomPicker = { showCustomColorPicker = true }
                    )
                }

                AccountType.CASH -> Unit
            }

            // Interactive Account / Card Currency Selector (opens synchronized flag+name+rate picker)
            Text(
                text = strings.accountCurrencyLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Surface(
                color = if (crystal.isDark) Color(0xFF161C2B) else crystal.glassSurfaceElevated,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, crystal.glassBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { showCurrencyPicker = true }
                    .testTag("wizard_currency_selector")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    MaterialTheme.colorScheme.primary.copy(
                                        alpha = if (crystal.isDark) 0.22f else 0.14f
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = selectedCurrency.flag,
                                fontSize = 20.sp
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = selectedCurrency.countryName(language),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = selectedCurrency.currencyName(language),
                                style = MaterialTheme.typography.bodySmall,
                                color = crystal.mutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.primary.copy(alpha = if (crystal.isDark) 0.24f else 0.12f),
                            shape = CircleShape
                        ) {
                            Text(
                                text = selectedCurrency.codeAndSymbolLabel(),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = strings.accountCurrencyLabel,
                            tint = crystal.mutedText,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            OutlinedTextField(
                value = customName,
                onValueChange = { customName = it },
                label = {
                    Text(
                        if (selectedType == AccountType.INVESTMENT) {
                            strings.businessNameLabel
                        } else {
                            strings.walletNameLabel
                        }
                    )
                },
                placeholder = { Text(defaultTitle) },
                supportingText = {
                    val hintText = if (language == AppLanguage.BN) {
                        "ফাঁকা রাখলে স্বয়ংক্রিয়ভাবে \"$defaultTitle\" নাম সেট হবে"
                    } else {
                        "Leave blank to auto-name as \"$defaultTitle\""
                    }
                    Text(
                        text = hintText,
                        style = MaterialTheme.typography.labelSmall,
                        color = crystal.mutedText,
                        modifier = Modifier.testTag("wizard_name_auto_hint")
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("wizard_name_input")
            )

            if (selectedType == AccountType.INVESTMENT) {
                OutlinedTextField(
                    value = investmentReferenceNote,
                    onValueChange = { investmentReferenceNote = it.take(80) },
                    label = { Text(strings.referenceNoteOptionalLabel) },
                    placeholder = {
                        Text(
                            if (language == AppLanguage.BN) {
                                "যেমন: পার্টনারশিপ ৫০%, শপ নং-১২, বিনিয়োগ নোট..."
                            } else {
                                "e.g. Partner 50%, Store #12, Venture Note..."
                            }
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("wizard_investment_note_input")
                )
            } else if (selectedType != AccountType.CASH) {
                val numberFieldLabel = when (selectedType) {
                    AccountType.MFS -> strings.mobileNumberLabel
                    AccountType.DEBIT_BANK, AccountType.CREDIT_CARD -> strings.cardOrAccountNumberLabel
                    AccountType.CASH, AccountType.INVESTMENT -> ""
                }
                val numberFieldPlaceholder = when (selectedType) {
                    AccountType.MFS -> when (selectedCountry.code) {
                        "BD" -> "01711-XXXXXX"
                        "IN" -> "+91 98XXX-XXXXX"
                        "KW" -> "+965 XXXX-XXXX"
                        "SA" -> "+966 5X-XXX-XXXX"
                        "AE" -> "+971 5X-XXX-XXXX"
                        else -> if (language == AppLanguage.BN) "মোবাইল নাম্বার লিখুন" else "Enter mobile number"
                    }
                    AccountType.CREDIT_CARD -> if (language == AppLanguage.BN) {
                        "যেমন: 4532 •••• 4829 বা শেষ ৪ ডিজিট"
                    } else {
                        "e.g. 4532 •••• 4829 or last 4 digits"
                    }
                    else -> if (language == AppLanguage.BN) {
                        "যেমন: 1029 •••• 4829 বা শেষ ৪ ডিজিট"
                    } else {
                        "e.g. 1029 •••• 4829 or last 4 digits"
                    }
                }
                OutlinedTextField(
                    value = digitsOrMobile,
                    onValueChange = { digitsOrMobile = it.take(24) },
                    label = { Text(numberFieldLabel) },
                    placeholder = { Text(numberFieldPlaceholder) },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (selectedType == AccountType.MFS) {
                            KeyboardType.Phone
                        } else {
                            KeyboardType.Number
                        }
                    ),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("wizard_account_number_input")
                )
            }

            if (selectedType == AccountType.CREDIT_CARD) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = creditLimitText,
                        onValueChange = { creditLimitText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        label = {
                            Text(formatSingleCurrencyInputLabel(strings.creditLimitLabel, selectedCurrency.code))
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = balanceText,
                        onValueChange = { balanceText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        label = {
                            Text(formatSingleCurrencyInputLabel(strings.outstandingBalanceLabel, selectedCurrency.code))
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    )
                }

                val util = previewAccount.utilizationPercent
                val isHealthy = util <= 30
                Surface(
                    color = if (isHealthy) crystal.assetGreenBg else crystal.warningAmberBg,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${strings.creditUtilization}: ${BdtFormatter.formatPercent(util, language)}",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (isHealthy) crystal.assetGreen else crystal.warningAmber
                        )
                        Text(
                            text = when {
                                util <= 30 -> strings.statusHealthy
                                util <= 70 -> strings.statusModerate
                                else -> strings.statusHigh
                            },
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = if (isHealthy) crystal.assetGreen else crystal.warningAmber
                        )
                    }
                }
            } else {
                val balanceFieldLabel = if (selectedType == AccountType.INVESTMENT) {
                    formatSingleCurrencyInputLabel(strings.investedCapitalLabel, selectedCurrency.code)
                } else {
                    formatSingleCurrencyInputLabel(strings.initialBalanceLabel, selectedCurrency.code)
                }
                OutlinedTextField(
                    value = balanceText,
                    onValueChange = { balanceText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                    label = { Text(balanceFieldLabel) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("wizard_balance_input")
                )
            }

            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = {
                    onSaveAccount(previewAccount)
                    onDismiss()
                },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("wizard_save_account_button")
            ) {
                Text(strings.saveAccount, style = MaterialTheme.typography.titleSmall)
            }
            Spacer(modifier = Modifier.height(14.dp))
        }
    }

    if (showCountryPicker) {
        AppCountryPickerSheet(
            title = strings.bankCountryRegionLabel,
            subtitle = if (language == AppLanguage.BN) {
                "দেশ নির্বাচন করলে সংশ্লিষ্ট দেশের প্রধান ব্যাংক, এমএফএস ও মুদ্রা স্বয়ংক্রিয়ভাবে দেখানো হবে"
            } else {
                "Selecting a country automatically loads its local banks, MFS wallets, and default currency"
            },
            selectedCountry = selectedCountry,
            language = language,
            onSelect = { chosen ->
                applySelectedCountry(chosen)
                showCountryPicker = false
            },
            onDismiss = { showCountryPicker = false }
        )
    }

    if (showCurrencyPicker) {
        AppCurrencyPickerSheet(
            title = strings.accountCurrencyLabel,
            subtitle = strings.mainCurrencySubtitle,
            selectedCurrency = selectedCurrency,
            language = language,
            referenceCurrency = AppCurrency.fromCode(defaultCurrencyCode),
            marketSnapshot = marketSnapshot,
            allowClear = false,
            onSelect = { chosen ->
                selectedCurrency = chosen
                showCurrencyPicker = false
            },
            onDismiss = { showCurrencyPicker = false }
        )
    }

    if (showCustomColorPicker) {
        CustomCardColorPickerSheet(
            initialColor = selectedCardColor,
            previewAccount = previewAccount,
            language = language,
            strings = strings,
            onApplyColor = { chosenColor ->
                selectedCardColor = chosenColor
                customPickedColor = if (CardColorCatalog.swatches.none { it.toArgb() == chosenColor.toArgb() }) {
                    chosenColor
                } else {
                    null
                }
                showCustomColorPicker = false
            },
            onDismiss = { showCustomColorPicker = false }
        )
    }
}

@Composable
private fun WizardCardColorSection(
    selectedColor: Color,
    customPickedColor: Color?,
    language: AppLanguage,
    onSelectPreset: (Color) -> Unit,
    onSelectCustomSwatch: (Color) -> Unit,
    onOpenCustomPicker: () -> Unit
) {
    val crystal = LocalCrystalColors.current
    val swatchScrollState = rememberScrollState()
    val customWheelBrush = remember { Brush.sweepGradient(CardColorMath.rainbowSpectrumColors) }
    val activeHex = CardColorMath.toHexString(selectedColor)

    LaunchedEffect(customPickedColor) {
        if (customPickedColor != null) {
            swatchScrollState.animateScrollTo(swatchScrollState.maxValue)
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Palette,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = if (language == AppLanguage.BN) "কার্ডের রঙ (Card Color)" else "Card Color",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        Surface(
            shape = CircleShape,
            color = if (crystal.isDark) Color(0xFF161C2B) else crystal.glassSurfaceElevated,
            border = BorderStroke(1.dp, crystal.glassBorder),
            modifier = Modifier.testTag("wizard_card_color_hex_badge")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(selectedColor)
                        .border(0.8.dp, Color.White.copy(alpha = 0.5f), CircleShape)
                )
                Text(
                    text = activeHex,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold
                    ),
                    color = crystal.mutedText
                )
            }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(swatchScrollState)
            .testTag("wizard_card_color_picker"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CardColorCatalog.swatches.forEachIndexed { idx, swatch ->
            val isSelectedColor = selectedColor.toArgb() == swatch.toArgb()
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable { onSelectPreset(swatch) }
                    .testTag("wizard_card_color_$idx"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(if (isSelectedColor) 38.dp else 32.dp)
                        .clip(CircleShape)
                        .background(swatch)
                        .border(
                            width = if (isSelectedColor) 2.5.dp else 1.dp,
                            color = if (isSelectedColor) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                Color.White.copy(alpha = 0.45f)
                            },
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSelectedColor) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = if (language == AppLanguage.BN) "নির্বাচিত রঙ" else "Selected color",
                            tint = CardColorMath.contrastForegroundFor(swatch),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Active Custom Color Swatch (shown right alongside presets when a non-preset custom color is chosen)
        if (customPickedColor != null) {
            val isCustomActive = selectedColor.toArgb() == customPickedColor.toArgb()
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable { onSelectCustomSwatch(customPickedColor) }
                    .testTag("wizard_card_color_custom_active"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(if (isCustomActive) 40.dp else 34.dp)
                        .clip(CircleShape)
                        .border(
                            width = if (isCustomActive) 2.5.dp else 1.5.dp,
                            brush = customWheelBrush,
                            shape = CircleShape
                        )
                        .padding(3.dp)
                        .clip(CircleShape)
                        .background(customPickedColor),
                    contentAlignment = Alignment.Center
                ) {
                    if (isCustomActive) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = if (language == AppLanguage.BN) "কাস্টম নির্বাচিত রঙ" else "Selected custom color",
                            tint = CardColorMath.contrastForegroundFor(customPickedColor),
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }
        }

        // Manual Custom Color Wheel "+" Swatch Button at the end of the row
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(onClick = onOpenCustomPicker)
                .testTag("wizard_card_color_custom_button"),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .border(
                        width = 2.5.dp,
                        brush = customWheelBrush,
                        shape = CircleShape
                    )
                    .padding(3.dp)
                    .clip(CircleShape)
                    .background(
                        if (crystal.isDark) Color(0xFF161F31) else Color.White
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = if (language == AppLanguage.BN) {
                        "কাস্টম রঙ নির্বাচন করুন"
                    } else {
                        "Pick custom card color"
                    },
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun WizardCountrySelectorBlock(
    selectedCountry: AppCountry,
    language: AppLanguage,
    strings: AppStrings,
    onOpenPicker: () -> Unit,
    onSelectCountry: (AppCountry) -> Unit
) {
    val crystal = LocalCrystalColors.current

    // Synchronized Country Selector (reads directly from unified AppCountry.entries)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = strings.bankCountryRegionLabel,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Surface(
            onClick = onOpenPicker,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primary.copy(alpha = if (crystal.isDark) 0.22f else 0.12f),
            modifier = Modifier.testTag("wizard_country_picker_button")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = if (language == AppLanguage.BN) {
                        "সব দেশ (${BdtFormatter.formatNumber(AppCountry.entries.size, language)})"
                    } else {
                        "All ${AppCountry.entries.size} Countries"
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }

    // Active Country Card (tappable to open searchable 195-country picker)
    Surface(
        color = if (crystal.isDark) Color(0xFF161C2B) else crystal.glassSurfaceElevated,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, crystal.glassBorder),
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onOpenPicker)
            .testTag("wizard_selected_country_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            MaterialTheme.colorScheme.primary.copy(
                                alpha = if (crystal.isDark) 0.22f else 0.14f
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = selectedCountry.flag, fontSize = 20.sp)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = selectedCountry.label(language),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${selectedCountry.group.label(language)} • ${selectedCountry.suggestedCurrency.code}",
                        style = MaterialTheme.typography.bodySmall,
                        color = crystal.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = strings.bankCountryRegionLabel,
                tint = crystal.mutedText,
                modifier = Modifier.size(20.dp)
            )
        }
    }

    // Quick scrollable country chips for featured expatriate & neighboring countries
    val quickCountries = remember(selectedCountry) {
        if (AppCountry.quickSelectCountries.any { it.code == selectedCountry.code }) {
            AppCountry.quickSelectCountries
        } else {
            listOf(selectedCountry) + AppCountry.quickSelectCountries
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        quickCountries.forEach { country ->
            FilterChip(
                selected = selectedCountry == country,
                onClick = { onSelectCountry(country) },
                label = { Text("${country.flag} ${country.label(language)}") },
                modifier = Modifier.testTag("wizard_country_${country.code}")
            )
        }
    }
}

private val TRAILING_CURRENCY_TAG_REGEX = Regex("""(\s*\([A-Z]{3}\))+\s*$""")

/**
 * Formats an account/card input label with exactly one dynamic currency code matching the
 * currently selected country/card currency (e.g. "বর্তমান ব্যালেন্স (KWD)" or "Current Balance (BDT)"),
 * stripping any redundant trailing currency tag so two currency codes never appear side by side.
 */
internal fun formatSingleCurrencyInputLabel(baseLabel: String, currencyCode: String): String {
    val cleanBase = baseLabel.replace(TRAILING_CURRENCY_TAG_REGEX, "").trim()
    val normalizedCode = currencyCode.trim().uppercase()
    return if (normalizedCode.isBlank()) cleanBase else "$cleanBase ($normalizedCode)"
}
