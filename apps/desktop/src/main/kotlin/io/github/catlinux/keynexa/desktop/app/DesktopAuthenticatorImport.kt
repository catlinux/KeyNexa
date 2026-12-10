package io.github.catlinux.keynexa.desktop.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.catlinux.keynexa.desktop.app.generated.resources.Res
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_cancel
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_from_clipboard
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_image_failed
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_image_no_code
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_open_image
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_paste_link
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_use
import io.github.catlinux.keynexa.desktop.app.generated.resources.import_action
import io.github.catlinux.keynexa.desktop.app.generated.resources.import_intro
import io.github.catlinux.keynexa.desktop.app.generated.resources.import_new_group
import io.github.catlinux.keynexa.desktop.app.generated.resources.import_paste_label
import io.github.catlinux.keynexa.desktop.app.generated.resources.import_paste_title
import io.github.catlinux.keynexa.desktop.app.generated.resources.import_pick_existing
import io.github.catlinux.keynexa.desktop.app.generated.resources.import_pick_label
import io.github.catlinux.keynexa.desktop.app.generated.resources.import_pick_new
import io.github.catlinux.keynexa.desktop.app.generated.resources.import_pick_skip
import io.github.catlinux.keynexa.desktop.app.generated.resources.import_read_count
import io.github.catlinux.keynexa.desktop.app.generated.resources.import_replace_confirm
import io.github.catlinux.keynexa.desktop.app.generated.resources.import_replace_message
import io.github.catlinux.keynexa.desktop.app.generated.resources.import_replace_title
import io.github.catlinux.keynexa.desktop.app.generated.resources.import_shared_message
import io.github.catlinux.keynexa.desktop.app.generated.resources.import_shared_ok
import io.github.catlinux.keynexa.desktop.app.generated.resources.import_shared_title
import io.github.catlinux.keynexa.desktop.app.generated.resources.import_title
import io.github.catlinux.keynexa.desktop.app.generated.resources.import_unnamed
import io.github.catlinux.keynexa.desktop.app.generated.resources.import_unsupported_algorithm
import io.github.catlinux.keynexa.desktop.app.generated.resources.import_unsupported_digits
import io.github.catlinux.keynexa.desktop.app.generated.resources.import_unsupported_hotp
import io.github.catlinux.keynexa.desktop.app.generated.resources.import_unsupported_secret
import io.github.catlinux.keynexa.desktop.app.generated.resources.import_wrong_qr
import io.github.catlinux.keynexa.session.findEntry
import io.github.catlinux.keynexa.ui.fields.ChoiceField
import io.github.catlinux.keynexa.vault.AuthenticatorMigration
import io.github.catlinux.keynexa.vault.ImportChoice
import io.github.catlinux.keynexa.vault.ImportItem
import io.github.catlinux.keynexa.vault.MigratedAccount
import io.github.catlinux.keynexa.vault.MigrationResult
import io.github.catlinux.keynexa.vault.MigrationUnsupported
import io.github.catlinux.keynexa.vault.Vault
import io.github.catlinux.keynexa.vault.VaultEditor
import io.github.catlinux.keynexa.vault.applyAuthenticatorImport
import io.github.catlinux.keynexa.vault.defaultTarget
import io.github.catlinux.keynexa.vault.groupChoices
import io.github.catlinux.keynexa.vault.newEntryTitle
import io.github.catlinux.keynexa.vault.replacesDifferentCode
import io.github.catlinux.keynexa.vault.sharedTargets
import io.github.catlinux.keynexa.vault.suggestEntries
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import java.awt.Frame
import java.util.UUID

private val DialogGap = 8.dp
private val ListMaxHeight = 380.dp

/** What the user chose to do with one account. */
internal sealed interface ImportPick {
    data object Skip : ImportPick

    data class Existing(
        val entryId: UUID,
    ) : ImportPick

    data object NewEntry : ImportPick
}

/** What the last attempt to read a QR code gave, for the line under the buttons. */
private class ImportNotice(
    val text: StringResource,
    val count: Int? = null,
    val error: Boolean = false,
)

/**
 * Imports the accounts of a Google Authenticator export: the user opens a picture of each QR code of the export (or
 * pastes its link) and then decides for every account whether to add its code to an entry that already exists, to
 * create a new entry for it, or to leave it out. Nothing changes until *Import* is pressed, and then every choice is
 * saved in one step. The secrets live only in this dialog's memory and are zeroed when it closes.
 */
@Suppress("LongMethod", "CyclomaticComplexMethod")
@Composable
internal fun AuthenticatorImportDialog(
    vault: Vault,
    view: DesktopVaultState,
    parent: Frame,
    onClose: () -> Unit,
) {
    val accounts = remember { mutableStateListOf<MigratedAccount>() }
    val picks = remember { mutableStateMapOf<Int, ImportPick>() }
    val groups = remember(vault) { groupChoices(vault) }
    var newGroup by remember { mutableStateOf(vault.root.id) }
    var notice by remember { mutableStateOf<ImportNotice?>(null) }
    var pasting by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    var sharedTitles by remember { mutableStateOf<List<String>?>(null) }

    DisposableEffect(Unit) {
        onDispose { accounts.forEach { it.config?.secret?.fill(0) } }
    }

    fun add(text: String): ImportNotice =
        when (val result = AuthenticatorMigration.parse(text)) {
            is MigrationResult.Invalid -> ImportNotice(Res.string.import_wrong_qr, error = true)
            is MigrationResult.Ok -> {
                var added = 0
                for (account in result.batch.accounts) {
                    if (account in accounts) {
                        account.config?.secret?.fill(0)
                        continue
                    }
                    accounts.add(account)
                    picks[accounts.lastIndex] = defaultPick(account, vault, takenEntries(accounts, picks))
                    added++
                }
                ImportNotice(Res.string.import_read_count, added)
            }
        }

    fun run(items: List<ImportItem>) {
        // A save already running rejects this one: the dialog stays open with the choices, so nothing is lost
        // without the user knowing (closing would also zero the secrets of the accounts).
        val imported = items.count { it.account.config != null && it.choice != ImportChoice.Skip }
        if (view.save { current -> VaultEditor().applyAuthenticatorImport(current, items) }) {
            view.importedCount = imported
            onClose()
        }
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(text = stringResource(Res.string.import_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(DialogGap)) {
                Text(
                    text = stringResource(Res.string.import_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(verticalArrangement = Arrangement.spacedBy(DialogGap)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(DialogGap)) {
                        TextButton(
                            onClick = {
                                notice =
                                    when (val read = decodeQrImage(parent)) {
                                        QrImageText.Cancelled -> null
                                        QrImageText.Failed ->
                                            ImportNotice(
                                                Res.string.edit_totp_image_failed,
                                                error = true,
                                            )
                                        QrImageText.NoCode ->
                                            ImportNotice(
                                                Res.string.edit_totp_image_no_code,
                                                error = true,
                                            )
                                        is QrImageText.Text -> add(read.text)
                                    }
                            },
                        ) {
                            Text(text = stringResource(Res.string.edit_totp_open_image))
                        }
                        TextButton(onClick = { pasting = true }) {
                            Text(text = stringResource(Res.string.edit_totp_paste_link))
                        }
                    }
                    notice?.let { shown ->
                        Text(
                            text =
                                if (shown.count != null) {
                                    stringResource(shown.text, shown.count)
                                } else {
                                    stringResource(shown.text)
                                },
                            style = MaterialTheme.typography.bodyMedium,
                            color =
                                if (shown.error) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                        )
                    }
                }
                if (accounts.isNotEmpty()) {
                    ChoiceField(
                        selected = newGroup,
                        options = groups.map { it.id to it.label },
                        onSelect = { newGroup = it },
                        label = stringResource(Res.string.import_new_group),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Column(
                        modifier = Modifier.heightIn(max = ListMaxHeight).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(DialogGap),
                    ) {
                        accounts.forEachIndexed { index, account ->
                            ImportAccountCard(
                                account = account,
                                vault = vault,
                                pick = picks[index] ?: ImportPick.Skip,
                                onPick = { picks[index] = it },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = picks.values.any { it != ImportPick.Skip },
                onClick = {
                    val items = importItems(accounts, picks, newGroup)
                    val shared = sharedTargets(items)
                    when {
                        shared.isNotEmpty() ->
                            sharedTitles = shared.mapNotNull { vault.root.findEntry(it)?.title }
                        items.any { replacement(vault, it) } -> confirming = true
                        else -> run(items)
                    }
                },
            ) {
                Text(text = stringResource(Res.string.import_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onClose) {
                Text(text = stringResource(Res.string.edit_cancel))
            }
        },
    )
    if (pasting) {
        ImportPasteDialog(
            onUse = { text ->
                pasting = false
                notice = add(text)
            },
            onDismiss = { pasting = false },
        )
    }
    if (sharedTitles != null) {
        AlertDialog(
            onDismissRequest = { sharedTitles = null },
            title = { Text(text = stringResource(Res.string.import_shared_title)) },
            text = {
                Text(
                    text =
                        stringResource(
                            Res.string.import_shared_message,
                            sharedTitles.orEmpty().joinToString(", "),
                        ),
                )
            },
            confirmButton = {
                TextButton(onClick = { sharedTitles = null }) {
                    Text(text = stringResource(Res.string.import_shared_ok))
                }
            },
        )
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(text = stringResource(Res.string.import_replace_title)) },
            text = { Text(text = stringResource(Res.string.import_replace_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = false
                        run(importItems(accounts, picks, newGroup))
                    },
                ) {
                    Text(text = stringResource(Res.string.import_replace_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) {
                    Text(text = stringResource(Res.string.edit_cancel))
                }
            },
        )
    }
}

internal fun importItems(
    accounts: List<MigratedAccount>,
    picks: Map<Int, ImportPick>,
    newGroup: UUID,
): List<ImportItem> =
    accounts.mapIndexed { index, account ->
        val choice =
            when (val pick = picks[index] ?: ImportPick.Skip) {
                ImportPick.Skip -> ImportChoice.Skip
                is ImportPick.Existing -> ImportChoice.AddTo(pick.entryId)
                ImportPick.NewEntry -> ImportChoice.NewEntry(newGroup)
            }
        ImportItem(account, choice)
    }

private fun replacement(
    vault: Vault,
    item: ImportItem,
): Boolean {
    val choice = item.choice as? ImportChoice.AddTo ?: return false
    val entry = vault.root.findEntry(choice.entryId) ?: return false
    return replacesDifferentCode(entry, item.account)
}

/** The entries already chosen as [ImportPick.Existing] by the accounts, so no two take the same one. */
private fun takenEntries(
    accounts: List<MigratedAccount>,
    picks: Map<Int, ImportPick>,
): Set<UUID> = accounts.indices.mapNotNull { (picks[it] as? ImportPick.Existing)?.entryId }.toSet()

/** The entry that certainly belongs to the account and is not taken yet, else a new entry. */
internal fun defaultPick(
    account: MigratedAccount,
    vault: Vault,
    taken: Set<UUID>,
): ImportPick =
    when {
        account.config == null -> ImportPick.Skip
        else -> defaultTarget(account, vault, taken)?.let { ImportPick.Existing(it) } ?: ImportPick.NewEntry
    }

/** One account: who it is and, when it can be imported, where its code goes. */
@Composable
private fun ImportAccountCard(
    account: MigratedAccount,
    vault: Vault,
    pick: ImportPick,
    onPick: (ImportPick) -> Unit,
) {
    val who = listOfNotNull(account.issuer?.takeIf { it.isNotBlank() }, account.account?.takeIf { it.isNotBlank() })
    val unsupported = account.unsupported
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(DialogGap), verticalArrangement = Arrangement.spacedBy(DialogGap)) {
            Text(
                text = who.joinToString(" · ").ifEmpty { stringResource(Res.string.import_unnamed) },
                style = MaterialTheme.typography.titleMedium,
            )
            if (unsupported != null) {
                Text(
                    text = stringResource(unsupportedMessage(unsupported)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val skip = stringResource(Res.string.import_pick_skip)
                val create = stringResource(Res.string.import_pick_new, newEntryTitle(account))
                val suggestions = remember(account, vault) { suggestEntries(account, vault) }
                val options =
                    buildList<Pair<ImportPick, String>> {
                        suggestions.forEach { id ->
                            val title =
                                vault.root
                                    .findEntry(id)
                                    ?.title
                                    .orEmpty()
                            add(ImportPick.Existing(id) to stringResource(Res.string.import_pick_existing, title))
                        }
                        add(ImportPick.NewEntry to create)
                        add(ImportPick.Skip to skip)
                    }
                ChoiceField(
                    selected = pick,
                    options = options,
                    onSelect = onPick,
                    label = stringResource(Res.string.import_pick_label),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

private fun unsupportedMessage(reason: MigrationUnsupported): StringResource =
    when (reason) {
        MigrationUnsupported.HOTP -> Res.string.import_unsupported_hotp
        MigrationUnsupported.ALGORITHM -> Res.string.import_unsupported_algorithm
        MigrationUnsupported.DIGITS -> Res.string.import_unsupported_digits
        MigrationUnsupported.BAD_SECRET -> Res.string.import_unsupported_secret
    }

/** Asks for the `otpauth-migration://` link, hidden while typed. */
@Composable
private fun ImportPasteDialog(
    onUse: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(Res.string.import_paste_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(DialogGap)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(text = stringResource(Res.string.import_paste_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = { readClipboardText()?.let { text = it.trim() } }) {
                    Text(text = stringResource(Res.string.edit_totp_from_clipboard))
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = text.isNotBlank(),
                onClick = {
                    clearClipboardIfHolds(text.trim())
                    onUse(text.trim())
                },
            ) {
                Text(text = stringResource(Res.string.edit_totp_use))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(Res.string.edit_cancel))
            }
        },
    )
}
