package dev.omalauncher.ui.home.openui

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openui.annotations.OpenUIComponent
import com.openui.compose.LocalOpenUIIsStreaming
import com.openui.compose.OpenUIBinding
import dev.omalauncher.R
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.MonoCode
import java.math.BigDecimal

private val amountPattern = Regex("""(?:[0-9]{1,12}|[0-9]{1,3}(?: [0-9]{3}){1,3})(?:[.,][0-9]{1,2})?""")
private val accountDigits = Regex("""\+?\d[\d ()-]{3,}\d""")

internal fun transferLabel(value: String): String =
    accountDigits.replace(value.trim()) { match -> "•• " + match.value.filter(Char::isDigit).takeLast(4) }

internal fun transferCents(raw: String): Long? {
    val cleaned = raw.trim().replace('\u00a0', ' ').replace('\u202f', ' ').replace('\u2009', ' ')
    if (!amountPattern.matches(cleaned)) return null
    return cleaned.replace(" ", "").replace(',', '.').toBigDecimal().movePointRight(2).longValueExact().takeIf { it > 0 }
}

internal fun transferFee(amount: Long, fee: Double?, quotedAmount: Double?): Long? {
    if (fee == null || !fee.isFinite() || fee < 0 || fee >= 1e12 || quotedAmount == null || !quotedAmount.isFinite()) return null
    if (BigDecimal.valueOf(quotedAmount).compareTo(BigDecimal.valueOf(amount, 2)) != 0) return null
    return runCatching { BigDecimal.valueOf(fee).movePointRight(2).longValueExact() }.getOrNull()
}

@OpenUIComponent
@Composable
fun TransferDraft(
    recipient: String,
    bank: String,
    account: String,
    amount: OpenUIBinding<String>,
    currency: String,
    modifier: Modifier = Modifier,
    fee: Double? = null,
    quotedAmount: Double? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val enabled = !LocalOpenUIIsStreaming.current && !LocalDeckOpenUiBusy.current
    val context = LocalContext.current
    val raw = amount.value
    val cents = transferCents(raw)
    val commission = cents?.let { transferFee(it, fee, quotedAmount) }
    val complete = recipient.isNotBlank() && account.isNotBlank() && bank.isNotBlank() && currency.isNotBlank()
    val title = stringResource(R.string.deck_transfer_choose)
    val amountLabel = stringResource(R.string.deck_transfer_amount)
    val valid = complete && cents != null
    var review by remember(recipient, bank, account, raw, currency, commission) { mutableStateOf(false) }
    var failed by remember(review) { mutableStateOf(false) }
    fun money(value: Long) = "${formatOpenUiNumber(value / 100.0)} $currency"
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(
            Modifier.fillMaxWidth().background(
                Brush.linearGradient(listOf(scheme.primary.copy(alpha = 0.17f), scheme.secondary.copy(alpha = 0.05f))),
                RoundedCornerShape(15.dp),
            ).padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BasicText(
                stringResource(R.string.deck_transfer_title),
                style = MonoCode.copy(color = scheme.primary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
            )
            TransferParty(transferLabel(account), null)
            Canvas(Modifier.padding(start = 11.dp).size(12.dp)) {
                val stroke = 1.6.dp.toPx()
                val tip = Offset(center.x, size.height - stroke)
                drawLine(scheme.primary, Offset(center.x, 0f), tip, stroke, StrokeCap.Round)
                for (dir in listOf(-1, 1)) {
                    drawLine(scheme.primary, tip, tip + Offset(dir * 4.dp.toPx(), -4.dp.toPx()), stroke, StrokeCap.Round)
                }
            }
            TransferParty(transferLabel(recipient), transferLabel(bank))
        }
        if (review && cents != null) {
            BasicText(money(cents), style = Mono.copy(fontWeight = FontWeight.SemiBold, fontSize = 26.sp, color = scheme.onSurface))
        } else {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 54.dp)
                    .background(scheme.onSurface.copy(alpha = 0.055f), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicTextField(
                    value = raw,
                    onValueChange = { if (enabled && it.length <= 20) amount.value = it },
                    enabled = enabled, singleLine = true,
                    modifier = Modifier.weight(1f).semantics { contentDescription = amountLabel },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    textStyle = Mono.copy(fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = scheme.onSurface),
                    cursorBrush = SolidColor(scheme.primary),
                    decorationBox = { input ->
                        Box {
                            if (raw.isEmpty()) BasicText(amountLabel, style = Mono.copy(fontSize = 16.sp, color = scheme.onSurfaceVariant))
                            input()
                        }
                    },
                )
                BasicText(currency, style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 18.sp))
            }
        }
        if (!complete || raw.isNotEmpty() && cents == null) {
            Callout("warn", stringResource(if (complete) R.string.deck_transfer_invalid else R.string.deck_transfer_missing))
        }
        if (commission != null && cents != null) {
            KeyVal(stringResource(R.string.deck_transfer_fee), money(commission))
            KeyVal(stringResource(R.string.deck_transfer_total), money(cents + commission), "accent")
        } else {
            BasicText(stringResource(R.string.deck_transfer_unknown), style = Mono.copy(fontSize = 12.sp, color = scheme.onSurfaceVariant))
        }
        if (review && valid) {
            BasicText(stringResource(R.string.deck_transfer_notice), style = Mono.copy(fontSize = 12.sp, color = scheme.onSurface))
            if (failed) Callout("warn", stringResource(R.string.deck_tool_failed))
            OpenUiButton(title) {
                if (review && amount.value == raw) {
                    val apps = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    failed = runCatching {
                        context.startActivity(Intent.createChooser(apps, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }.isFailure
                    if (!failed) review = false
                }
            }
            OpenUiButton(stringResource(R.string.deck_transfer_edit), "ghost") { review = false }
        } else {
            OpenUiButton(stringResource(R.string.deck_transfer_review), onClick = if (valid) ({ review = true }) else null)
        }
    }
}

@Composable
private fun TransferParty(label: String, bank: String?) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(34.dp).background(if (bank == null) scheme.surface else scheme.primary, CircleShape), contentAlignment = Alignment.Center) {
            if (bank == null) {
                Canvas(Modifier.size(19.dp, 13.dp)) {
                    val corner = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx())
                    drawRoundRect(scheme.primary, cornerRadius = corner)
                    drawLine(scheme.surface, Offset(0f, center.y * 0.7f), Offset(size.width, center.y * 0.7f), 2.dp.toPx())
                }
            } else {
                BasicText(label.take(1).uppercase(), style = Mono.copy(color = scheme.onPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold))
            }
        }
        Column(Modifier.weight(1f)) {
            BasicText(label, style = Mono.copy(color = scheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium))
            if (!bank.isNullOrBlank()) BasicText(bank, style = Mono.copy(color = scheme.onSurfaceVariant, fontSize = 12.sp))
        }
    }
}
