package dev.omalauncher.ui.home.openui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openui.annotations.OpenUIComponent
import com.openui.compose.OpenUIBinding
import dev.omalauncher.R
import dev.omalauncher.ui.Mono
import kotlin.math.abs
import kotlin.math.roundToLong

internal class PriceQuote(
    private val amount: Long,
    val budget: Long?,
    private val updated: Long,
    key: String,
) {
    val changed = amount != updated
    val review = "review:$key"
    val accepted = "accepted:$key"

    private fun cents(draft: String) = if (draft == accepted) updated else amount
    fun total(draft: String) = cents(draft) / 100.0
    fun balance(draft: String) = (requireNotNull(budget) - cents(draft)) / 100.0
    val difference get() = (updated - amount) / 100.0
}

internal fun priceQuote(label: String, amount: Double, unit: String, budget: Double?, updated: Double?): PriceQuote? {
    fun cents(value: Double) = value.takeIf { it >= 0.0 && it * 100 < Long.MAX_VALUE }?.let { (it * 100).roundToLong() }
    if (label.isBlank() || unit.isBlank()) return null
    val original = cents(amount) ?: return null
    val revised = cents(updated ?: amount) ?: return null
    val limit = budget?.let { cents(it) ?: return null }
    return PriceQuote(original, limit, revised, "${label.length}:$label:$unit:$original:$revised:$limit")
}

@OpenUIComponent
@Composable
fun PriceSummary(
    label: String,
    amount: Double,
    unit: String,
    draft: OpenUIBinding<String>,
    modifier: Modifier = Modifier,
    budget: Double? = null,
    updated: Double? = null,
) {
    val quote = remember(label, amount, unit, budget, updated) { priceQuote(label, amount, unit, budget, updated) }
    if (quote == null) {
        Callout("warn", stringResource(R.string.deck_price_unavailable), modifier = modifier)
        return
    }
    val scheme = MaterialTheme.colorScheme
    val state = draft.value
    val total = quote.total(state)
    fun money(number: Double) = "${formatOpenUiNumber(number)} ${unit.trim()}"
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        OpenUiPair {
            BasicText(label, style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 13.sp))
            OpenUiOdometerText(
                text = money(total),
                direction = if (quote.difference < 0) -1 else 1,
                style = Mono.copy(color = scheme.onSurface, fontSize = 21.sp, fontWeight = FontWeight.SemiBold),
            )
        }
        if (quote.budget != null) {
            val balance = quote.balance(state)
            val text = if (balance < 0) R.string.deck_price_over else R.string.deck_price_left
            BasicText(
                stringResource(text, money(abs(balance))),
                style = Mono.copy(color = if (balance < 0) openUiWarnColor() else scheme.onSurfaceVariant, fontSize = 12.sp),
            )
        }
        if (quote.changed) {
            when (state) {
                quote.review -> {
                    val delta = (if (quote.difference > 0) "+" else "−") + money(abs(quote.difference))
                    Callout(
                        if (quote.difference > 0) "warn" else "info",
                        stringResource(R.string.deck_price_change, delta),
                        "${money(total)} → ${money(quote.total(quote.accepted))}",
                    )
                    OpenUiButton(stringResource(R.string.deck_price_accept)) {
                        if (draft.value == quote.review) draft.value = quote.accepted
                    }
                    OpenUiButton(stringResource(R.string.assistant_tasks_action_cancel), "ghost") {
                        if (draft.value == quote.review) draft.value = ""
                    }
                }
                quote.accepted -> Callout("ok", stringResource(R.string.deck_price_saved))
                else -> OpenUiButton(stringResource(R.string.deck_price_compare), "tonal") {
                    if (draft.value == state) draft.value = quote.review
                }
            }
        }
    }
}
