@file:Suppress("TooManyFunctions")

package io.github.catlinux.keynexa.app.ui.codes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.catlinux.keynexa.app.R
import io.github.catlinux.keynexa.app.ui.entry.formatTotpCode
import io.github.catlinux.keynexa.ui.reorder.DragHandleGlyph
import io.github.catlinux.keynexa.ui.reorder.ReorderState
import io.github.catlinux.keynexa.ui.reorder.moved
import io.github.catlinux.keynexa.ui.reorder.rememberReorderState
import io.github.catlinux.keynexa.ui.reorder.reorderHandle
import io.github.catlinux.keynexa.ui.reorder.reorderItem
import io.github.catlinux.keynexa.ui.theme.LocalDarkTheme
import io.github.catlinux.keynexa.vault.CodeItem
import io.github.catlinux.keynexa.vault.CodesSnapshot
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID

/** Spacing and touch targets of the design grid (docs/DESIGN.md). */
private val ScreenPadding = 20.dp
private val ItemGap = 8.dp
private val TextGap = 4.dp
private val TouchTarget = 48.dp

/** The band at the top, as on the settings and group screens. */
private val BandCorner = 24.dp
private val BandPaddingStart = 12.dp
private val BandPaddingEnd = 20.dp
private val BandPaddingTop = 20.dp
private val BandPaddingBottom = 24.dp

/** One row of the list. */
private val RowPaddingVertical = 12.dp
private const val DIVIDER_ALPHA = 0.2f

/** One second, for the clock that keeps every code current. */
private const val SECOND_MILLIS = 1_000L

/** From this many seconds left, the one-time code is shown as running out. */
private const val URGENT_SECONDS = 5

/** What separates the issuer from the account. */
private const val SUBTITLE_SEPARATOR = " · "

/**
 * Every two-factor code of the open vault on one screen (ADR-0017): a row per code with its countdown, a search
 * field, and a tap to copy. A stateless screen: the codes come in [snapshot], which the caller wipes when the screen
 * goes away, and nothing is logged or kept here. [writtenAt] says when a copy was read, or is null for live codes.
 * [onEdit] opens the entry of a code in the editor when the vault is open, and is null when it is not. [onReorder]
 * stores a new order of the codes when the vault is open, and is null when it cannot be changed.
 */
@Composable
@Suppress("LongParameterList", "LongMethod")
fun CodesScreen(
    snapshot: CodesSnapshot,
    writtenAt: Instant?,
    onCopy: (CodeItem, String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onEdit: ((CodeItem) -> Unit)? = null,
    onReorder: ((List<UUID>) -> Boolean)? = null,
) {
    var query by remember { mutableStateOf("") }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var order by remember(snapshot) { mutableStateOf(snapshot.items) }
    val listState = rememberLazyListState()
    val moveItem: (Int, Int) -> Unit = { from, to -> order = order.moved(from, to) }
    val reorderState = rememberReorderState(listState, moveItem)
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(reorderState.draggedKey) {
        if (reorderState.draggedKey != null) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }
    // One clock for the whole screen, aligned to the change of the second: no row keeps its own.
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(SECOND_MILLIS - now % SECOND_MILLIS)
        }
    }
    val shown = remember(snapshot, query) { snapshot.items.filter { matches(it, query) } }
    // Reordering only makes sense on the whole list: a filtered list cannot place a row among the codes it hides.
    val visible = if (query.isEmpty()) order else shown
    val saveOrder: () -> Unit = {
        val ids = order.map { it.entryId }
        if (ids != snapshot.items.map { it.entryId } && onReorder?.invoke(ids) == false) {
            order = snapshot.items
        }
    }
    val reorder =
        if (onReorder != null && query.isEmpty()) {
            CodesReorder(reorderState, moveItem, saveOrder)
        } else {
            null
        }
    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize()) {
            CodesHeader(onBack = onBack)
            Column(modifier = Modifier.fillMaxWidth().weight(1f).padding(top = ItemGap)) {
                CodesSearch(query = query, onQueryChange = { query = it })
                if (writtenAt != null) {
                    Text(
                        text = stringResource(R.string.codes_written_at, formatMoment(writtenAt)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = ScreenPadding, vertical = ItemGap),
                    )
                }
                when {
                    snapshot.items.isEmpty() -> CodesNotice(text = stringResource(R.string.codes_empty))
                    visible.isEmpty() -> CodesNotice(text = stringResource(R.string.search_no_results))
                    else ->
                        CodesList(
                            items = visible,
                            now = now,
                            onCopy = onCopy,
                            onEdit = onEdit,
                            listState = listState,
                            reorder = reorder,
                        )
                }
            }
        }
    }
}

/** The coloured band with the title and the way back. */
@Composable
private fun CodesHeader(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = LocalDarkTheme.current
    val container = if (dark) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.primary
    val content = if (dark) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onPrimary
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = container,
        contentColor = content,
        shape = RoundedCornerShape(bottomStart = BandCorner, bottomEnd = BandCorner),
    ) {
        Row(
            modifier =
                Modifier.padding(
                    start = BandPaddingStart,
                    end = BandPaddingEnd,
                    top = BandPaddingTop,
                    bottom = BandPaddingBottom,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ItemGap),
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.codes_back),
                )
            }
            Text(
                text = stringResource(R.string.codes_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** The box that filters the codes; it never autocorrects. */
@Composable
private fun CodesSearch(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        label = { Text(text = stringResource(R.string.codes_search_label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
        leadingIcon = {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
            )
        },
        modifier = modifier.fillMaxWidth().padding(horizontal = ScreenPadding),
    )
}

/** What one row needs to be dragged, and to be moved by the accessibility actions instead. */
private class CodeRowReorder(
    val state: ReorderState,
    val onEnd: () -> Unit,
    val onMoveUp: (() -> Unit)?,
    val onMoveDown: (() -> Unit)?,
)

/** What the list needs to reorder its rows: the drag, the way to move a row and the way to save. */
private class CodesReorder(
    val state: ReorderState,
    val onMove: (Int, Int) -> Unit,
    val onEnd: () -> Unit,
)

/** The codes that pass the filter, one row each; [reorder] is null when the order cannot be changed. */
@Composable
@Suppress("LongParameterList")
private fun CodesList(
    items: List<CodeItem>,
    now: Long,
    onCopy: (CodeItem, String) -> Unit,
    onEdit: ((CodeItem) -> Unit)?,
    listState: LazyListState,
    reorder: CodesReorder?,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize().padding(horizontal = ScreenPadding),
    ) {
        itemsIndexed(items, key = { _, item -> item.entryId }) { index, item ->
            val rowReorder =
                reorder?.let { allowed ->
                    val up =
                        if (index > 0) {
                            {
                                allowed.onMove(index, index - 1)
                                allowed.onEnd()
                            }
                        } else {
                            null
                        }
                    val down =
                        if (index < items.lastIndex) {
                            {
                                allowed.onMove(index, index + 1)
                                allowed.onEnd()
                            }
                        } else {
                            null
                        }
                    CodeRowReorder(allowed.state, allowed.onEnd, up, down)
                }
            val dragged = rowReorder?.state?.draggedKey == item.entryId
            val itemModifier =
                if (rowReorder == null) {
                    Modifier
                } else {
                    Modifier
                        .reorderItem(rowReorder.state, item.entryId)
                        .then(if (dragged) Modifier else Modifier.animateItem())
                }
            Column(modifier = itemModifier.fillMaxWidth()) {
                CodeRow(
                    item = item,
                    now = now,
                    onCopy = { code -> onCopy(item, code) },
                    onEdit = onEdit,
                    reorder = rowReorder,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = DIVIDER_ALPHA))
            }
        }
    }
}

/**
 * One code: its title, its issuer and account (or its user name), the current code and the seconds it has left.
 * The whole row copies the code; the code never goes into a description or a notice. The pencil, when there is
 * one, opens the entry instead of copying. When the order can change, [reorder] adds the moves for a screen reader
 * and the handle that starts a drag.
 */
@Composable
@Suppress("LongMethod", "LongParameterList")
private fun CodeRow(
    item: CodeItem,
    now: Long,
    onCopy: (String) -> Unit,
    onEdit: ((CodeItem) -> Unit)?,
    modifier: Modifier = Modifier,
    reorder: CodeRowReorder? = null,
) {
    val totp = item.config.codeAt(Instant.ofEpochMilli(now))
    val urgent = totp.secondsRemaining <= URGENT_SECONDS
    val title = item.title.ifEmpty { stringResource(R.string.search_untitled) }
    val rowModifier =
        if (reorder == null) modifier else modifier.reorderActions(title, reorder.onMoveUp, reorder.onMoveDown)
    Row(
        modifier =
            rowModifier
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
                text = stringResource(R.string.entry_detail_totp_expires, totp.secondsRemaining),
                style = MaterialTheme.typography.bodySmall,
                color = if (urgent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (onEdit != null) {
            EditEntryButton(item = item, title = title, onEdit = onEdit)
        }
        if (reorder != null) {
            ReorderHandle(reorder = reorder, key = item.entryId)
        }
    }
}

/** The moves a screen reader offers for [title]: up to the start of the list and down to its end. */
@Composable
private fun Modifier.reorderActions(
    title: String,
    up: (() -> Unit)?,
    down: (() -> Unit)?,
): Modifier {
    val upLabel = stringResource(R.string.codes_move_up, title)
    val downLabel = stringResource(R.string.codes_move_down, title)
    return semantics {
        customActions =
            buildList {
                if (up != null) {
                    add(
                        CustomAccessibilityAction(upLabel) {
                            up()
                            true
                        },
                    )
                }
                if (down != null) {
                    add(
                        CustomAccessibilityAction(downLabel) {
                            down()
                            true
                        },
                    )
                }
            }
    }
}

/**
 * The six-dot handle that starts the drag of a row. A tap on it is swallowed here: otherwise it would reach the row
 * and copy the code, and the handle never copies nor opens anything.
 */
@Composable
private fun ReorderHandle(
    reorder: CodeRowReorder,
    key: UUID,
) {
    Box(
        modifier =
            Modifier
                .size(TouchTarget)
                .reorderHandle(reorder.state, key, reorder.onEnd)
                .pointerInput(key) { detectTapGestures { } },
        contentAlignment = Alignment.Center,
    ) {
        DragHandleGlyph(color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The pencil that opens the entry of [item]: its own button, so tapping it never copies the code. */
@Composable
private fun EditEntryButton(
    item: CodeItem,
    title: String,
    onEdit: (CodeItem) -> Unit,
) {
    IconButton(onClick = { onEdit(item) }, modifier = Modifier.size(TouchTarget)) {
        Icon(
            imageVector = Icons.Default.Edit,
            contentDescription = stringResource(R.string.codes_edit_entry, title),
        )
    }
}

/** What the screen says when there is nothing to list. */
@Composable
private fun CodesNotice(
    text: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxSize().padding(ScreenPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, style = MaterialTheme.typography.bodyLarge)
    }
}

/** The issuer and the account of [item], or its user name when it has neither. */
private fun detailOf(item: CodeItem): String {
    val parts = listOfNotNull(item.config.issuer, item.account).filter { it.isNotBlank() }
    return if (parts.isEmpty()) item.userName else parts.joinToString(SUBTITLE_SEPARATOR)
}

/** True when [item] matches [query] by its title, issuer, account or user name, ignoring case. */
private fun matches(
    item: CodeItem,
    query: String,
): Boolean {
    val needle = query.trim()
    if (needle.isEmpty()) return true
    return listOfNotNull(item.title, item.config.issuer, item.account, item.userName)
        .any { it.contains(needle, ignoreCase = true) }
}

/** The moment, written the way the device's locale writes dates. */
private fun formatMoment(instant: Instant): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault()).format(instant)
