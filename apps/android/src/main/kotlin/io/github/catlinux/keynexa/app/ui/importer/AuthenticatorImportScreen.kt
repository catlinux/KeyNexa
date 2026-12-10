package io.github.catlinux.keynexa.app.ui.importer

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.catlinux.keynexa.app.R
import io.github.catlinux.keynexa.app.ui.edit.QrImageText
import io.github.catlinux.keynexa.app.ui.edit.QrScannerDialog
import io.github.catlinux.keynexa.app.ui.edit.clearClipboardIfHolds
import io.github.catlinux.keynexa.app.ui.edit.clipboardText
import io.github.catlinux.keynexa.app.ui.edit.decodeQrImage
import io.github.catlinux.keynexa.session.findEntry
import io.github.catlinux.keynexa.ui.fields.ChoiceField
import io.github.catlinux.keynexa.vault.AuthenticatorMigration
import io.github.catlinux.keynexa.vault.ImportChoice
import io.github.catlinux.keynexa.vault.ImportItem
import io.github.catlinux.keynexa.vault.MigratedAccount
import io.github.catlinux.keynexa.vault.MigrationResult
import io.github.catlinux.keynexa.vault.MigrationUnsupported
import io.github.catlinux.keynexa.vault.Vault
import io.github.catlinux.keynexa.vault.defaultTarget
import io.github.catlinux.keynexa.vault.groupChoices
import io.github.catlinux.keynexa.vault.newEntryTitle
import io.github.catlinux.keynexa.vault.replacesDifferentCode
import io.github.catlinux.keynexa.vault.sharedTargets
import io.github.catlinux.keynexa.vault.suggestEntries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private val ScreenPadding = 16.dp
private val ItemGap = 8.dp
private val TouchTarget = 48.dp

/** What the user chose to do with one account. */
private sealed interface Pick {
    data object Skip : Pick

    data class Existing(
        val entryId: UUID,
    ) : Pick

    data object NewEntry : Pick
}

private class Notice(
    @StringRes val text: Int,
    val count: Int? = null,
    val error: Boolean = false,
)

/**
 * Imports the accounts of a Google Authenticator export: the user scans or opens each QR code of the export, and then
 * decides for every account whether to add its code to an entry that already exists, to create a new entry for it, or
 * to leave it out. Nothing is changed until the user presses *Import*, and then [onImport] gets every choice at once.
 *
 * The secrets of the accounts live only in this screen's memory and are zeroed when it goes away.
 */
@OptIn(ExperimentalLayoutApi::class)
@Suppress("LongMethod", "CyclomaticComplexMethod")
@Composable
fun AuthenticatorImportScreen(
    vault: Vault,
    onImport: (List<ImportItem>) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accounts = remember { mutableStateListOf<MigratedAccount>() }
    val picks = remember { mutableStateMapOf<Int, Pick>() }
    val groups = remember(vault) { groupChoices(vault) }
    var newGroup by remember { mutableStateOf(vault.root.id) }
    var notice by remember { mutableStateOf<Notice?>(null) }
    var scanProblem by remember { mutableStateOf<String?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var pasting by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    var sharedTitles by remember { mutableStateOf<List<String>?>(null) }
    val hasCamera = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
    val wrongMessage = stringResource(R.string.import_wrong_qr)

    DisposableEffect(Unit) {
        onDispose { accounts.forEach { it.config?.secret?.fill(0) } }
    }

    fun add(text: String): Notice? =
        when (val result = AuthenticatorMigration.parse(text)) {
            is MigrationResult.Invalid -> Notice(R.string.import_wrong_qr, error = true)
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
                Notice(R.string.import_read_count, added)
            }
        }

    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                scanProblem = null
                scanning = true
            } else {
                notice = Notice(R.string.edit_totp_camera_denied, error = true)
            }
        }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                scope.launch {
                    notice =
                        when (val read = withContext(Dispatchers.IO) { decodeQrImage(context, uri) }) {
                            QrImageText.Failed -> Notice(R.string.edit_totp_image_failed, error = true)
                            QrImageText.NoCode -> Notice(R.string.edit_totp_image_no_code, error = true)
                            is QrImageText.Text -> add(read.text)
                        }
                }
            }
        }

    Surface(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(ScreenPadding),
            verticalArrangement = Arrangement.spacedBy(ItemGap),
        ) {
            Header(onBack = onBack)
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(ItemGap),
            ) {
                Text(
                    text = stringResource(R.string.import_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(ItemGap)) {
                    if (hasCamera) {
                        TextButton(
                            onClick = {
                                notice = null
                                val granted =
                                    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                                        PackageManager.PERMISSION_GRANTED
                                if (granted) {
                                    scanProblem = null
                                    scanning = true
                                } else {
                                    permission.launch(Manifest.permission.CAMERA)
                                }
                            },
                        ) {
                            Text(text = stringResource(R.string.edit_totp_scan))
                        }
                    }
                    TextButton(
                        onClick = {
                            notice = null
                            picker.launch(arrayOf("image/*"))
                        },
                    ) {
                        Text(text = stringResource(R.string.edit_totp_open_image))
                    }
                    TextButton(onClick = { pasting = true }) {
                        Text(text = stringResource(R.string.edit_totp_paste_link))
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
                if (accounts.isNotEmpty()) {
                    ChoiceField(
                        selected = newGroup,
                        options = groups.map { it.id to it.label },
                        onSelect = { newGroup = it },
                        label = stringResource(R.string.import_new_group),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                accounts.forEachIndexed { index, account ->
                    AccountCard(
                        account = account,
                        vault = vault,
                        pick = picks[index] ?: Pick.Skip,
                        onPick = { picks[index] = it },
                    )
                }
            }
            Button(
                onClick = {
                    val items = items(accounts, picks, newGroup)
                    val shared = sharedTargets(items)
                    when {
                        shared.isNotEmpty() ->
                            sharedTitles = shared.mapNotNull { vault.root.findEntry(it)?.title }
                        items.any { replacement(vault, it) } -> confirming = true
                        else -> onImport(items)
                    }
                },
                enabled = picks.values.any { it != Pick.Skip },
                modifier = Modifier.fillMaxWidth().heightIn(min = TouchTarget),
            ) {
                Text(text = stringResource(R.string.import_action))
            }
        }
    }
    if (scanning) {
        QrScannerDialog(
            problem = scanProblem,
            onCode = { text ->
                val migration = AuthenticatorMigration.parse(text) is MigrationResult.Ok
                if (migration) {
                    scanning = false
                    notice = add(text)
                } else {
                    scanProblem = wrongMessage
                }
                migration
            },
            onClose = { scanning = false },
        )
    }
    if (pasting) {
        PasteDialog(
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
            title = { Text(text = stringResource(R.string.import_shared_title)) },
            text = {
                Text(text = stringResource(R.string.import_shared_message, sharedTitles.orEmpty().joinToString(", ")))
            },
            confirmButton = {
                TextButton(onClick = { sharedTitles = null }) {
                    Text(text = stringResource(R.string.import_shared_ok))
                }
            },
        )
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(text = stringResource(R.string.import_replace_title)) },
            text = { Text(text = stringResource(R.string.import_replace_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = false
                        onImport(items(accounts, picks, newGroup))
                    },
                ) {
                    Text(text = stringResource(R.string.import_replace_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) {
                    Text(text = stringResource(R.string.edit_totp_cancel))
                }
            },
        )
    }
}

private fun items(
    accounts: List<MigratedAccount>,
    picks: Map<Int, Pick>,
    newGroup: UUID,
): List<ImportItem> =
    accounts.mapIndexed { index, account ->
        val choice =
            when (val pick = picks[index] ?: Pick.Skip) {
                Pick.Skip -> ImportChoice.Skip
                is Pick.Existing -> ImportChoice.AddTo(pick.entryId)
                Pick.NewEntry -> ImportChoice.NewEntry(newGroup)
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

/** The entries already chosen as [Pick.Existing] by the accounts of the list, so no two take the same one. */
private fun takenEntries(
    accounts: List<MigratedAccount>,
    picks: Map<Int, Pick>,
): Set<UUID> = accounts.indices.mapNotNull { (picks[it] as? Pick.Existing)?.entryId }.toSet()

/** The entry that certainly belongs to the account and is not taken yet, else a new entry. */
private fun defaultPick(
    account: MigratedAccount,
    vault: Vault,
    taken: Set<UUID>,
): Pick =
    when {
        account.config == null -> Pick.Skip
        else -> defaultTarget(account, vault, taken)?.let { Pick.Existing(it) } ?: Pick.NewEntry
    }

@Composable
private fun Header(onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ItemGap),
    ) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.bin_back),
            )
        }
        Text(
            text = stringResource(R.string.import_title),
            style = MaterialTheme.typography.headlineSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** One account: who it is and, when it can be imported, where its code goes. */
@Composable
private fun AccountCard(
    account: MigratedAccount,
    vault: Vault,
    pick: Pick,
    onPick: (Pick) -> Unit,
) {
    val who = listOfNotNull(account.issuer?.takeIf { it.isNotBlank() }, account.account?.takeIf { it.isNotBlank() })
    val unsupported = account.unsupported
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(ItemGap), verticalArrangement = Arrangement.spacedBy(ItemGap)) {
            Text(
                text = who.joinToString(" · ").ifEmpty { stringResource(R.string.import_unnamed) },
                style = MaterialTheme.typography.titleMedium,
            )
            if (unsupported != null) {
                Text(
                    text = stringResource(unsupportedMessage(unsupported)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val skip = stringResource(R.string.import_pick_skip)
                val create = stringResource(R.string.import_pick_new, newEntryTitle(account))
                val suggestions = remember(account, vault) { suggestEntries(account, vault) }
                val options =
                    buildList<Pair<Pick, String>> {
                        suggestions.forEach { id ->
                            val title =
                                vault.root
                                    .findEntry(id)
                                    ?.title
                                    .orEmpty()
                            add(Pick.Existing(id) to stringResource(R.string.import_pick_existing, title))
                        }
                        add(Pick.NewEntry to create)
                        add(Pick.Skip to skip)
                    }
                ChoiceField(
                    selected = pick,
                    options = options,
                    onSelect = onPick,
                    label = stringResource(R.string.import_pick_label),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@StringRes
private fun unsupportedMessage(reason: MigrationUnsupported): Int =
    when (reason) {
        MigrationUnsupported.HOTP -> R.string.import_unsupported_hotp
        MigrationUnsupported.ALGORITHM -> R.string.import_unsupported_algorithm
        MigrationUnsupported.DIGITS -> R.string.import_unsupported_digits
        MigrationUnsupported.BAD_SECRET -> R.string.import_unsupported_secret
    }

/** Asks for the `otpauth-migration://` link, hidden while typed. */
@Composable
private fun PasteDialog(
    onUse: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.import_paste_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(ItemGap)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(text = stringResource(R.string.import_paste_label)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = { clipboardText(context)?.let { text = it.trim() } }) {
                    Text(text = stringResource(R.string.edit_totp_from_clipboard))
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = text.isNotBlank(),
                onClick = {
                    clearClipboardIfHolds(context, text.trim())
                    onUse(text.trim())
                },
            ) {
                Text(text = stringResource(R.string.edit_totp_use))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.edit_totp_cancel))
            }
        },
    )
}
