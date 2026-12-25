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
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign

@Composable
fun Home(
    profile: Profile, today: LocalDate, masked: Boolean, onMask: () -> Unit,
    onPanel: (Panel) -> Unit, onEntry: (Entry) -> Unit, onHistory: () -> Unit,
    onFilter: (HistoryFilter) -> Unit
) {
    val month = YearMonth.from(today)
    val summary = remember(profile, month) { profile.monthSummary(month) }
    val expenses = summary.spent
    val limit = profile.budgets.values.checkedSum()
    val top = remember(summary, profile.budgets) {
        profile.budgets.filterValues { it > 0L }
            .map { (category, _) -> category to (summary.categories[category] ?: 0L) }
            .sortedByDescending { it.second }.take(3)
    }
    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clip(CircleShape).clickable(onClickLabel = stringResource(R.string.select_profile)) {
                    onPanel(Panel.PROFILES)
                }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(38.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                        contentAlignment = Alignment.Center) {
                        Icon(if (profile.activeMembers.size > 1) Icons.Rounded.Groups else Icons.Rounded.Person, null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(profile.name.localized(), Modifier.weight(1f, fill = false),
                        fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Rounded.ExpandMore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(Modifier.heightIn(min = 48.dp).clip(CircleShape)
                    .clickable(onClickLabel = stringResource(R.string.members)) { onPanel(Panel.PAYERS) },
                    horizontalArrangement = Arrangement.spacedBy((-7).dp), verticalAlignment = Alignment.CenterVertically) {
                    profile.activeMembers.take(3).forEach { person ->
                        Box(Modifier.background(MaterialTheme.colorScheme.background, CircleShape).padding(2.dp)) {
                            MemberAvatar(person, 31.dp)
                        }
                    }
                }
            }
            Balance(profile, month, summary, masked, onMask, { onPanel(Panel.ACCOUNTS) }) {
                onFilter(HistoryFilter(month, it))
            }
            Spacer(Modifier.height(14.dp))
            Surface(shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.padding(horizontal = 18.dp).padding(top = 10.dp, bottom = 12.dp)) {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable { onPanel(Panel.BUDGETS) }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(if (limit == 0L) R.string.no_budget else if (expenses > limit) R.string.over_budget else R.string.remaining),
                                style = MaterialTheme.typography.titleMedium)
                            if (limit > 0) {
                                Spacer(Modifier.height(4.dp))
                                Fitted(money(kotlin.math.abs(limit - expenses), profile.unit),
                                    MaterialTheme.typography.titleLarge.copy(fontSize = 24.sp, fontWeight = FontWeight.Bold,
                                        color = if (expenses > limit) Kind.EXPENSE.color() else MaterialTheme.colorScheme.onSurface))
                            }
                        }
                        Icon(Icons.Rounded.ChevronRight, stringResource(R.string.budgets),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (limit > 0) {
                        Progress(expenses, limit, Indigo, 8)
                        Spacer(Modifier.height(7.dp))
                        Text(stringResource(R.string.spent_of, money(expenses, profile.unit), money(limit, profile.unit)),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (top.isNotEmpty()) Spacer(Modifier.height(8.dp))
                        top.forEach { (category, spent) ->
                            val budget = profile.budgets.getValue(category)
                            Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).clip(RoundedCornerShape(10.dp))
                                .clickable { onFilter(HistoryFilter(month, Kind.EXPENSE, category)) },
                                verticalAlignment = Alignment.CenterVertically) {
                                CategoryBadge(category, 32.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(category.label(), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(money(spent, profile.unit), style = MaterialTheme.typography.labelLarge,
                                            color = if (spent > budget) Kind.EXPENSE.color() else MaterialTheme.colorScheme.onSurface)
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Progress(spent, budget, category.color(), 4)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.recent), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onHistory, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.secondary)) {
                    Text(stringResource(R.string.all_entries))
                    Icon(Icons.Rounded.ChevronRight, null, Modifier.size(17.dp))
                }
            }
            if (profile.entries.isEmpty()) {
                Text(stringResource(R.string.empty), color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(top = 8.dp))
                Text(stringResource(R.string.display_start), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            }
        }
        items(profile.entries.take(5), key = { it.id }) { entry ->
            TransactionRow(profile, entry) { onEntry(entry) }
        }
        item {
            Spacer(Modifier.height(20.dp))
            Text(stringResource(R.string.members), style = MaterialTheme.typography.titleMedium)
            profile.activeMembers.forEach { member ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .clickable { onFilter(HistoryFilter(memberId = member.id)) }.heightIn(min = 56.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    MemberAvatar(member)
                    Spacer(Modifier.width(12.dp))
                    Text(member.name.localized(), Modifier.weight(1f))
                    Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun Progress(spent: Long, limit: Long, color: Color, height: Int) {
    val value by animateFloatAsState((spent.toFloat() / limit).coerceIn(0f, 1f), label = "budget")
    Box(Modifier.fillMaxWidth().height(height.dp).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(value).background(color, CircleShape))
    }
}

@Composable
private fun Balance(
    profile: Profile, month: YearMonth, summary: MonthSummary, masked: Boolean, onMask: () -> Unit,
    accounts: () -> Unit, filter: (Kind) -> Unit
) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Color(0xFF504CCE))) {
        Canvas(Modifier.matchParentSize()) {
            val center = Offset(size.width * 1.06f, -size.height * 0.16f)
            repeat(4) { index ->
                drawCircle(Color.White.copy(alpha = 0.08f), size.height * (0.51f + 0.16f * index),
                    center, style = Stroke(1.4.dp.toPx()))
            }
        }
        Column(Modifier.padding(horizontal = 20.dp).padding(top = 6.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.total_balance), style = MaterialTheme.typography.bodyMedium, color = Color.White)
                IconButton(onClick = onMask) {
                    Icon(if (masked) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        stringResource(if (masked) R.string.show_balance else R.string.hide_balance),
                        Modifier.size(19.dp), tint = Color.White.copy(alpha = 0.9f))
                }
                Spacer(Modifier.weight(1f))
                Text(monthName(month), style = MaterialTheme.typography.labelMedium, color = Color.White)
            }
            Fitted(if (masked) "••••••" else money(profile.balance, profile.unit),
                MaterialTheme.typography.headlineLarge.copy(fontSize = 37.sp, fontWeight = FontWeight.Bold,
                    letterSpacing = (-1).sp, color = Color.White),
                Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.accounts), onClick = accounts)
                    .heightIn(min = 48.dp), min = 17)
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = Color.White.copy(alpha = 0.22f))
            Spacer(Modifier.height(7.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(Kind.INCOME, Kind.EXPENSE).forEach { kind ->
                    val income = kind == Kind.INCOME
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable { filter(kind) }
                        .padding(vertical = 5.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (income) Icons.Rounded.SouthWest else Icons.Rounded.NorthEast, null,
                                Modifier.size(17.dp), tint = if (income) Color(0xFF99F9CB) else Color(0xFFFFC2C6))
                            Spacer(Modifier.width(5.dp))
                            Text(stringResource(if (income) R.string.income else R.string.expenses),
                                color = Color.White, fontSize = 13.sp, lineHeight = 18.sp)
                        }
                        Spacer(Modifier.height(3.dp))
                        Fitted(if (masked) "••••" else money(if (income) summary.income else summary.spent, profile.unit),
                            MaterialTheme.typography.titleMedium.copy(color = Color.White, textAlign = TextAlign.Start),
                            Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}
