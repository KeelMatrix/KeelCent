package io.github.keelmatrix.keelcent.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.keelmatrix.keelcent.R
import io.github.keelmatrix.keelcent.data.*
import java.time.LocalDate
import java.time.YearMonth
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.format.DateTimeFormatter
import java.util.Locale

val Indigo = Color(0xFF6366F1)

private val Light = lightColorScheme(
    primary = Indigo, onPrimary = Color.White,
    primaryContainer = Color(0xFFE9E9FF), onPrimaryContainer = Color(0xFF4338CA),
    secondary = Color(0xFF5147CE), onSecondary = Color.White,
    secondaryContainer = Color(0xFFEAEAFF), onSecondaryContainer = Color(0xFF4238B7),
    background = Color(0xFFF8F9FC), onBackground = Color(0xFF161A2D),
    surface = Color.White, onSurface = Color(0xFF161A2D),
    onSurfaceVariant = Color(0xFF60687E), surfaceVariant = Color(0xFFE8EBF3),
    outline = Color(0xFF777E94), outlineVariant = Color(0xFFE1E5EE),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF2F4FA),
    surfaceContainer = Color(0xFFEEF0F7), surfaceContainerHigh = Color(0xFFF7F8FF),
    surfaceContainerHighest = Color(0xFFE6E9F3)
)
private val Dark = darkColorScheme(
    primary = Indigo, onPrimary = Color.White,
    primaryContainer = Color(0xFF313262), onPrimaryContainer = Color(0xFFCBCBFF),
    secondary = Color(0xFFB3B5FF), onSecondary = Color(0xFF151541),
    secondaryContainer = Color(0xFF313262), onSecondaryContainer = Color(0xFFDBDAFF),
    background = Color(0xFF101116), onBackground = Color(0xFFF1F2F8),
    surface = Color(0xFF191B23), onSurface = Color(0xFFF1F2F8),
    onSurfaceVariant = Color(0xFFACB2C7), surfaceVariant = Color(0xFF282C3A),
    outline = Color(0xFF858AA1), outlineVariant = Color(0xFF343745),
    surfaceContainerLowest = Color(0xFF111218), surfaceContainerLow = Color(0xFF222531),
    surfaceContainer = Color(0xFF232532), surfaceContainerHigh = Color(0xFF242633),
    surfaceContainerHighest = Color(0xFF313442)
)

private val defaults = Typography()
private val Type = Typography(
    headlineMedium = defaults.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp),
    titleLarge = defaults.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp),
    titleMedium = defaults.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 17.sp, letterSpacing = (-0.2).sp),
    bodyLarge = defaults.bodyLarge.copy(letterSpacing = 0.sp),
    bodyMedium = defaults.bodyMedium.copy(letterSpacing = 0.sp),
    labelLarge = defaults.labelLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp)
)

@Composable
fun IndigoTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = Type, content = content)
}

@Composable
fun appLocale(): Locale = LocalConfiguration.current.locales[0]

@Composable
fun LocalName.localized() = if (appLocale().language == "ru") ru else en

@Composable
fun Kind.label() = stringResource(when (this) {
    Kind.EXPENSE -> R.string.expense
    Kind.INCOME -> R.string.income
    Kind.TRANSFER -> R.string.transfer
})

@Composable
fun Category.label() = name.localized()

@Composable
internal fun archiveLabel(name: String, archived: Boolean): String =
    if (archived) stringResource(R.string.display_archived, name) else name

fun Category.icon() = icon.icon()

fun Symbol.icon(): ImageVector = when (this) {
    Symbol.GROCERIES -> Icons.Rounded.ShoppingCart
    Symbol.DINING -> Icons.Rounded.Restaurant
    Symbol.TRANSPORT -> Icons.Rounded.DirectionsCar
    Symbol.HOME -> Icons.Rounded.Home
    Symbol.SHOPPING -> Icons.Rounded.ShoppingBag
    Symbol.HEALTH -> Icons.Rounded.MedicalServices
    Symbol.FUN -> Icons.Rounded.Movie
    Symbol.TRAVEL -> Icons.Rounded.Flight
    Symbol.SALARY -> Icons.Rounded.Work
    Symbol.OTHER_INCOME -> Icons.Rounded.Payments
    Symbol.TRANSFER -> Icons.Rounded.SwapHoriz
}

@Composable
private fun tone(light: Long, dark: Long) =
    Color(if (MaterialTheme.colorScheme.background.luminance() < 0.5f) dark else light)

@Composable
fun Kind.color() = when (this) {
    Kind.INCOME -> tone(0xFF087D59, 0xFF59DBAC)
    Kind.EXPENSE -> tone(0xFFCB384A, 0xFFFF8690)
    Kind.TRANSFER -> tone(0xFF2463C7, 0xFF7BB5FF)
}

@Composable
fun Category.color() = tint.color()

@Composable
fun Symbol.color() = when (this) {
    Symbol.GROCERIES -> tone(0xFF118461, 0xFF4FD3A5)
    Symbol.DINING -> tone(0xFFCB671D, 0xFFFFAB68)
    Symbol.TRANSPORT -> tone(0xFF3277CA, 0xFF77BDFF)
    Symbol.HOME -> tone(0xFF6355DE, 0xFFA599FF)
    Symbol.SHOPPING -> tone(0xFFC64685, 0xFFFF8FC2)
    Symbol.HEALTH -> tone(0xFFD04452, 0xFFFF818D)
    Symbol.FUN -> tone(0xFF914CC4, 0xFFCF8BFF)
    Symbol.TRAVEL -> tone(0xFF04889D, 0xFF51CEEB)
    Symbol.SALARY, Symbol.OTHER_INCOME -> Kind.INCOME.color()
    Symbol.TRANSFER -> Kind.TRANSFER.color()
}

private val avatarPalette = listOf(
    Symbol.HOME, Symbol.SHOPPING, Symbol.TRAVEL, Symbol.DINING,
    Symbol.FUN, Symbol.TRANSPORT, Symbol.HEALTH, Symbol.GROCERIES
)

@Composable
fun Member.color() = avatarPalette[Math.floorMod(id.hashCode(), avatarPalette.size)].color()

@Composable
fun CategoryBadge(category: Category, size: Dp = 40.dp) {
    val color = category.color()
    Box(Modifier.size(size).background(color.copy(alpha = 0.12f), RoundedCornerShape(size * 0.34f)),
        contentAlignment = Alignment.Center) {
        Icon(category.icon(), null, Modifier.size(size * 0.55f), tint = color)
    }
}

@Composable
fun MemberAvatar(member: Member, size: Dp = 32.dp) {
    val color = member.color()
    Box(Modifier.size(size).background(color.copy(alpha = 0.16f), CircleShape), contentAlignment = Alignment.Center) {
        Text(member.name.localized().take(1), color = color, fontSize = (size.value * 0.43f).sp,
            fontWeight = FontWeight.Bold, maxLines = 1)
    }
}



internal fun formatMoney(amount: Long, unit: MoneyUnit, locale: Locale): String {
    val number = NumberFormat.getNumberInstance(locale).apply {
        val hideFraction = unit == MoneyUnit.KZT && amount % 100 == 0L
        minimumFractionDigits = if (hideFraction) 0 else unit.scale
        maximumFractionDigits = unit.scale
    }.format(BigDecimal.valueOf(amount, unit.scale).abs())
    val sign = if (amount < 0) "−" else ""
    return sign + when {
        unit == MoneyUnit.KZT -> number + " ₸"
        unit != MoneyUnit.USD -> number + " " + unit.name
        locale.language == "ru" -> number + " $"
        else -> "$" + number
    }
}

@Composable
fun money(amount: Long, unit: MoneyUnit): String {
    val locale = appLocale()
    return remember(amount, unit, locale) { formatMoney(amount, unit, locale) }
}

@Composable
fun displayDate(date: LocalDate): String = date.format(DateTimeFormatter.ofPattern(
    if (appLocale().language == "ru") "d MMM yyyy" else "MMM d, yyyy", appLocale()
))

@Composable
fun monthName(month: YearMonth): String {
    val locale = appLocale()
    return month.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale))
        .replaceFirstChar { it.titlecase(locale) }
}
