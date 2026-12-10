package io.github.catlinux.keynexa.desktop.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.catlinux.keynexa.desktop.app.generated.resources.Res
import io.github.catlinux.keynexa.desktop.app.generated.resources.codes_back
import io.github.catlinux.keynexa.desktop.app.generated.resources.codes_edit_entry
import io.github.catlinux.keynexa.desktop.app.generated.resources.codes_empty
import io.github.catlinux.keynexa.desktop.app.generated.resources.codes_search_label
import io.github.catlinux.keynexa.desktop.app.generated.resources.codes_title
import io.github.catlinux.keynexa.desktop.app.generated.resources.codes_written_at
import io.github.catlinux.keynexa.desktop.app.generated.resources.entry_detail_totp_expires
import io.github.catlinux.keynexa.desktop.app.generated.resources.entry_detail_untitled
import io.github.catlinux.keynexa.desktop.app.generated.resources.search_no_results
import io.github.catlinux.keynexa.vault.CodeItem
import io.github.catlinux.keynexa.vault.CodesSnapshot
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val ScreenPadding = 20.dp
private val BlockGap = 16.dp
private val ItemGap = 8.dp
private val TextGap = 2.dp
private val TouchTarget = 44.dp

/** The pencil of a code is a full touch target on its own, as the design grid asks for every button. */
private val EditTarget = 48.dp
private val RowPaddingVertical = 10.dp
private const val SECOND_MILLIS = 1_000L
private const val URGENT_SECONDS = 5
private const val DIVIDER_ALPHA = 0.2f
private const val SUBTITLE_SEPARATOR = " · "

/**
 * The pencil of the *Edit entry* button. The desktop build has no Material icons dependency, so the shape is drawn
 * here: a small pencil with its tip at the bottom left, tinted by [Icon].
 */
private val PencilIcon: ImageVector =
    ImageVector
        .Builder(
            name = "Pencil",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).addPath(
            pathData = addPathNodes("M3.8 20.2 L4.6 15.6 L16 4.2 L19.8 8 L8.4 19.4 Z"),
            fill = SolidColor(Color.Black),
        ).build()

/**
 * Every two-factor code of the open vault on one screen (ADR-0017), as on Android: a row per code with its countdown,
 * a search field and a click to copy. A stateless screen: the codes come in [snapshot], which the caller wipes when
 * the screen goes away, and nothing is logged or kept here. [writtenAt] says when a copy was read, or is null for live
 * codes. [onEdit] opens the entry of a code in the editor when the vault is open, and is null when it is not.
 */
@Suppress("LongParameterList")
@Composable
internal fun DesktopCodesScreen(
    snapshot: CodesSnapshot,
    writtenAt: Instant?,
    onCopy: (CodeItem, String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onEdit: ((CodeItem) -> Unit)? = null,
) {
    var query by remember { mutableStateOf("") }
    var nowMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    // One clock for the whole screen, aligned to the change of the second: no row keeps its own.
    LaunchedEffect(Unit) {
        while (true) {
            nowMillis = System.currentTimeMillis()
            delay(SECOND_MILLIS - nowMillis % SECOND_MILLIS)
        }
    }
    val shown = remember(snapshot, query) { snapshot.items.filter { matches(it, query) } }
    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = ScreenPadding, vertical = BlockGap),
        verticalArrangement = Arrangement.spacedBy(BlockGap),
    ) {
        CodesHeader(onBack = onBack)
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(text = stringResource(Res.string.codes_search_label)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth().heightIn(min = TouchTarget),
        )
        writtenAt?.let {
            Text(
                text = stringResource(Res.string.codes_written_at, formatMoment(it)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            when {
                snapshot.items.isEmpty() -> CodesNotice(text = stringResource(Res.string.codes_empty))
                shown.isEmpty() -> CodesNotice(text = stringResource(Res.string.search_no_results))
                else -> CodesList(items = shown, nowMillis = nowMillis, onCopy = onCopy, onEdit = onEdit)
            }
        }
    }
}

/** The title and the way back. */
@Composable
private fun CodesHeader(onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ItemGap),
    ) {
        Text(
            text = stringResource(Res.string.codes_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(onClick = onBack, modifier = Modifier.heightIn(min = TouchTarget)) {
            Text(text = stringResource(Res.string.codes_back))
        }
    }
}

/** The codes that pass the filter, one row each. */
@Composable
private fun CodesList(
    items: List<CodeItem>,
    nowMillis: Long,
    onCopy: (CodeItem, String) -> Unit,
    onEdit: ((CodeItem) -> Unit)?,
) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(items, key = { it.entryId }) { item ->
            CodeRow(item = item, nowMillis = nowMillis, onCopy = { code -> onCopy(item, code) }, onEdit = onEdit)
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = DIVIDER_ALPHA))
        }
    }
}

/**
 * One code: its title, its user name and account, the current code and the seconds it has left. The whole row copies
 * the code; the code never goes into a description or a notice. The pencil, when there is one, opens the entry instead
 * of copying.
 */
@Composable
private fun CodeRow(
    item: CodeItem,
    nowMillis: Long,
    onCopy: (String) -> Unit,
    onEdit: ((CodeItem) -> Unit)?,
) {
    val totp = item.config.codeAt(Instant.ofEpochMilli(nowMillis))
    val urgent = totp.secondsRemaining <= URGENT_SECONDS
    val title = item.title.ifEmpty { stringResource(Res.string.entry_detail_untitled) }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = TouchTarget)
                .clickable(role = Role.Button) { onCopy(totp.code) }
                .padding(vertical = RowPaddingVertical),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ItemGap),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(TextGap),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val detail = detailOf(item)
            if (detail.isNotEmpty()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(TextGap),
        ) {
            Text(
                text = formatTotpCode(totp.code),
                style = MaterialTheme.typography.headlineSmall.copy(fontFamily = FontFamily.Monospace),
                color = if (urgent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
            Text(
                text = stringResource(Res.string.entry_detail_totp_expires, totp.secondsRemaining),
                style = MaterialTheme.typography.bodySmall,
                color = if (urgent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (onEdit != null) {
            EditEntryButton(item = item, title = title, onEdit = onEdit)
        }
    }
}

/** The pencil that opens the entry of [item]: its own button, so a click on it never copies the code. */
@Composable
private fun EditEntryButton(
    item: CodeItem,
    title: String,
    onEdit: (CodeItem) -> Unit,
) {
    IconButton(onClick = { onEdit(item) }, modifier = Modifier.size(EditTarget)) {
        Icon(
            imageVector = PencilIcon,
            contentDescription = stringResource(Res.string.codes_edit_entry, title),
        )
    }
}

/** What the screen says when there is nothing to list. */
@Composable
private fun CodesNotice(text: String) {
    Box(
        modifier = Modifier.fillMaxSize().padding(ScreenPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, style = MaterialTheme.typography.bodyLarge)
    }
}

/** The user name and the account of [item], when it has either. */
private fun detailOf(item: CodeItem): String =
    listOf(item.userName, item.account.orEmpty())
        .filter { it.isNotBlank() }
        .joinToString(SUBTITLE_SEPARATOR)

/** True when [item] matches [query] by its title, user name or account, ignoring case. */
private fun matches(
    item: CodeItem,
    query: String,
): Boolean {
    val needle = query.trim()
    if (needle.isEmpty()) return true
    return listOf(item.title, item.userName, item.account.orEmpty())
        .any { it.contains(needle, ignoreCase = true) }
}

/** The moment, written the way the device writes dates. */
private fun formatMoment(instant: Instant): String =
    DateTimeFormatter
        .ofLocalizedDateTime(FormatStyle.MEDIUM)
        .withZone(ZoneId.systemDefault())
        .format(instant)
