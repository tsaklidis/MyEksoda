package io.eksoda.feature.receipts.list

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.eksoda.core.designsystem.component.CategoryTile
import io.eksoda.core.designsystem.component.MerchantAvatar
import io.eksoda.core.designsystem.theme.EksodaTheme
import io.eksoda.core.model.ManualExpense
import io.eksoda.core.model.Money
import io.eksoda.core.model.PaymentMethod
import io.eksoda.core.ui.component.MoneyText
import io.eksoda.core.ui.component.logo
import io.eksoda.core.ui.text.categoryName
import io.eksoda.feature.receipts.R
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * An expense entered by hand, in the receipt list: its shop's avatar (else its category's tile)
 * where a receipt has the merchant's; its description, else its shop, else its category, as the
 * title, the others after it; and a "No receipt" tag, so it is never taken for an imported
 * receipt.
 */
@Composable
internal fun ManualExpenseRow(expense: ManualExpense, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val category = expense.category?.let { categoryName(it) }
    val shop = expense.merchant
    val title = expense.description.ifEmpty { shop?.name ?: category }
        ?: stringResource(R.string.manual_untitled)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface)
            .clickable(onClick = onClick)
            .heightIn(min = 72.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (shop != null) {
            MerchantAvatar(shop.id, shop.name, logo = shop.brand?.logo)
        } else {
            CategoryTile(expense.category?.slug)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = typography.bodyLarge,
                color = colors.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val payment = paymentLabel(expense.paymentMethod)?.let { stringResource(it) }
            val items = expense.itemCount.takeIf { it > 0 }?.let {
                pluralStringResource(R.plurals.manual_item_count, it, it)
            }
            // What is not the title already.
            val summary = listOfNotNull(shop?.name, category, items, payment).filter { it != title }
            if (summary.isNotEmpty()) {
                Text(
                    text = summary.joinToString(" · "),
                    style = typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                modifier = Modifier.padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StatusTag(
                    stringResource(R.string.manual_badge),
                    BadgeTone.NEUTRAL,
                    icon = Icons.Outlined.EditNote,
                )
                if (expense.excludedFromAnalytics) {
                    StatusTag(stringResource(R.string.badge_not_in_stats), BadgeTone.MUTED)
                }
            }
        }
        MoneyText(
            money = expense.amount,
            style = typography.labelSmall,
            color = colors.onSurfaceVariant,
        )
    }
}

@Preview
@Composable
private fun ManualExpenseRowPreview() {
    EksodaTheme {
        ManualExpenseRow(
            expense = ManualExpense(
                id = "e1",
                amount = Money(BigDecimal("4.50"), "EUR"),
                date = LocalDate.of(2026, 11, 29),
                spentAt = OffsetDateTime.of(2026, 11, 29, 9, 30, 0, 0, ZoneOffset.ofHours(2)),
                paymentMethod = PaymentMethod.CASH,
                category = null,
                description = "Λαϊκή Κυψέλης",
                note = "",
            ),
            onClick = {},
        )
    }
}
