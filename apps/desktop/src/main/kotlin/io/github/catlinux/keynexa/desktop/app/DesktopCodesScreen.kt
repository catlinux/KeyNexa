@file:Suppress("TooManyFunctions")

package io.github.catlinux.keynexa.desktop.app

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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.catlinux.keynexa.desktop.app.generated.resources.Res
import io.github.catlinux.keynexa.desktop.app.generated.resources.codes_back
import io.github.catlinux.keynexa.desktop.app.generated.resources.codes_edit_entry
import io.github.catlinux.keynexa.desktop.app.generated.resources.codes_empty
import io.github.catlinux.keynexa.desktop.app.generated.resources.codes_move_down
import io.github.catlinux.keynexa.desktop.app.generated.resources.codes_move_up
import io.github.catlinux.keynexa.desktop.app.generated.resources.codes_search_label
import io.github.catlinux.keynexa.desktop.app.generated.resources.codes_title
import io.github.catlinux.keynexa.desktop.app.generated.resources.codes_written_at
import io.github.catlinux.keynexa.desktop.app.generated.resources.entry_detail_totp_expires
import io.github.catlinux.keynexa.desktop.app.generated.resources.entry_detail_untitled
import io.github.catlinux.keynexa.desktop.app.generated.resources.search_no_results
import io.github.catlinux.keynexa.ui.reorder.DragHandleGlyph
import io.github.catlinux.keynexa.ui.reorder.ReorderState
import io.github.catlinux.keynexa.ui.reorder.moved
import io.github.catlinux.keynexa.ui.reorder.rememberReorderState
import io.github.catlinux.keynexa.ui.reorder.reorderHandle
import io.github.catlinux.keynexa.ui.reorder.reorderItem
import io.github.catlinux.keynexa.vault.CodeItem
import io.github.catlinux.keynexa.vault.CodesSnapshot
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID

private val ScreenPadding = 20.dp
private val BlockGap = 16.dp
private val ItemGap = 8.dp
private val TextGap = 2.dp
private val TouchTarget = 44.dp

/** The pencil and the drag handle are full touch targets on their own, as the design grid asks for every button. */
private val IconTarget = 48.dp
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
 * [onReorder] stores a new order of the codes when the vault is open, and is null when it cannot be changed.
 */
@Suppress("LongMethod", "LongParameterList")
@Composable
internal fun DesktopCodesScreen(
    snapshot: CodesSnapshot,
    writtenAt: Instant?,
    onCopy: (CodeItem, String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onEdit: ((CodeItem) -> Unit)? = null,
    onReorder: ((List<UUID>) -> Boolean)? = null,
) {
    var query by remember { mutableStateOf("") }
    var nowMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var order by remember(snapshot) { mutableStateOf(snapshot.items) }
    val listState = rememberLazyListState()
    val moveItem: (Int, Int) -> Unit = { from, to -> order = order.moved(from, to) }
    val reorderState = rememberReorderState(listState, moveItem)
    // One clock for the whole screen, aligned to the change of the second: no row keeps its own.
    LaunchedEffect(Unit) {
        while (true) {
            nowMillis = System.currentTimeMillis()
            delay(SECOND_MILLIS - nowMillis % SECOND_MILLIS)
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
                visible.isEmpty() -> CodesNotice(text = stringResource(Res.string.search_no_results))
                else ->
                    CodesList(
                        items = visible,
                        nowMillis = nowMillis,
                        onCopy = onCopy,
                        onEdit = onEdit,
                        listState = listState,
                        reorder = reorder,
                    )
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
    nowMillis: Long,
    onCopy: (CodeItem, String) -> Unit,
    onEdit: ((CodeItem) -> Unit)?,
    listState: LazyListState,
    reorder: CodesReorder?,
) {
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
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
                    nowMillis = nowMillis,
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
 * One code: its title, its user name and account, the current code and the seconds it has left. The whole row copies
 * the code; the code never goes into a description or a notice. The pencil, when there is one, opens the entry instead
 * of copying. When the order can change, [reorder] adds the moves for a screen reader and the handle that starts a
 * drag.
 */
@Composable
@Suppress("LongMethod", "LongParameterList")
private fun CodeRow(
    item: CodeItem,
    nowMillis: Long,
    onCopy: (String) -> Unit,
    onEdit: ((CodeItem) -> Unit)?,
    reorder: CodeRowReorder? = null,
) {
    val totp = item.config.codeAt(Instant.ofEpochMilli(nowMillis))
    val urgent = totp.secondsRemaining <= URGENT_SECONDS
    val title = item.title.ifEmpty { stringResource(Res.string.entry_detail_untitled) }
    val rowModifier =
        if (reorder == null) Modifier else Modifier.reorderActions(title, reorder.onMoveUp, reorder.onMoveDown)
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
                text = stringResource(Res.string.entry_detail_totp_expires, totp.secondsRemaining),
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
    val upLabel = stringResource(Res.string.codes_move_up, title)
    val downLabel = stringResource(Res.string.codes_move_down, title)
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
 * The six-dot handle that starts the drag of a row. A click on it is swallowed here: otherwise it would reach the row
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
                .size(IconTarget)
                .reorderHandle(reorder.state, key, reorder.onEnd)
                .pointerInput(key) { detectTapGestures { } },
        contentAlignment = Alignment.Center,
    ) {
        DragHandleGlyph(color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The pencil that opens the entry of [item]: its own button, so a click on it never copies the code. */
@Composable
private fun EditEntryButton(
    item: CodeItem,
    title: String,
    onEdit: (CodeItem) -> Unit,
) {
    IconButton(onClick = { onEdit(item) }, modifier = Modifier.size(IconTarget)) {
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
