@file:Suppress("TooManyFunctions")

package io.github.catlinux.keynexa.app.ui.edit

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.catlinux.keynexa.app.R
import io.github.catlinux.keynexa.qr.QrDecoder
import io.github.catlinux.keynexa.ui.fields.ChoiceField
import io.github.catlinux.keynexa.vault.TotpAlgorithm
import io.github.catlinux.keynexa.vault.TotpConfig
import io.github.catlinux.keynexa.vault.TotpDraft
import io.github.catlinux.keynexa.vault.TotpInvalid
import io.github.catlinux.keynexa.vault.TotpParse
import io.github.catlinux.keynexa.vault.parseOtpAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant

private val SectionGap = 8.dp
private val DialogGap = 8.dp
private const val REFRESH_MILLIS = 1_000L
private const val MIGRATION_PREFIX = "otpauth-migration:"
private const val SIX_DIGITS = 6
private const val EIGHT_DIGITS = 8
private val DIGIT_CHOICES = listOf(SIX_DIGITS, EIGHT_DIGITS)

/** A picture bigger than this many pixels is read at a lower resolution, so a huge photo cannot exhaust memory. */
private const val MAX_IMAGE_PIXELS = 12_000_000

private enum class TotpDialog { Link, Secret, Remove, Scan }

private class Notice(
    @StringRes val text: Int,
    val error: Boolean,
)

/**
 * The two-factor code of the entry in the editor: what it is now, and the four ways to give it another one (scan the
 * QR code with the camera, paste a link, type the secret or open a picture of the QR code), plus removing it. Every
 * new code is previewed before it is used, and nothing the user scans or pastes is kept once it is used.
 */
@OptIn(ExperimentalLayoutApi::class)
@Suppress("LongMethod", "CyclomaticComplexMethod")
@Composable
internal fun TotpSection(
    draft: TotpDraft?,
    onChange: (TotpDraft?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val windowInfo = LocalWindowInfo.current
    var dialog by remember { mutableStateOf<TotpDialog?>(null) }
    var dialogsClosed by remember { mutableStateOf(0) }
    var notice by remember { mutableStateOf<Notice?>(null) }
    var scanProblem by remember { mutableStateOf<String?>(null) }
    val hasCamera = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
    val exportMessage = stringResource(R.string.edit_totp_image_export)
    val scanWrongMessage = stringResource(R.string.edit_totp_scan_wrong)
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                scanProblem = null
                dialog = TotpDialog.Scan
            } else {
                notice = Notice(R.string.edit_totp_camera_denied, error = true)
            }
        }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                scope.launch {
                    when (val read = withContext(Dispatchers.IO) { readQrImage(context, uri) }) {
                        ImageRead.Failed -> notice = Notice(R.string.edit_totp_image_failed, error = true)
                        ImageRead.NoCode -> notice = Notice(R.string.edit_totp_image_no_code, error = true)
                        ImageRead.Export -> notice = Notice(R.string.edit_totp_image_export, error = true)
                        is ImageRead.Invalid -> notice = Notice(invalidMessage(read.reason), error = true)
                        is ImageRead.Found -> {
                            onChange(read.draft)
                            notice = Notice(R.string.edit_totp_image_hint, error = false)
                        }
                    }
                }
            }
        }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(SectionGap)) {
        if (draft == null) {
            Text(
                text = stringResource(R.string.edit_totp_none),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            TotpPreview(draft = draft)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(SectionGap)) {
            if (hasCamera) {
                TextButton(
                    onClick = {
                        notice = null
                        val granted =
                            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                                PackageManager.PERMISSION_GRANTED
                        if (granted) {
                            scanProblem = null
                            dialog = TotpDialog.Scan
                        } else {
                            permission.launch(Manifest.permission.CAMERA)
                        }
                    },
                ) {
                    Text(text = stringResource(R.string.edit_totp_scan))
                }
            }
            TextButton(onClick = { dialog = TotpDialog.Link }) {
                Text(text = stringResource(R.string.edit_totp_paste_link))
            }
            TextButton(onClick = { dialog = TotpDialog.Secret }) {
                Text(text = stringResource(R.string.edit_totp_type_secret))
            }
            TextButton(
                onClick = {
                    notice = null
                    picker.launch(arrayOf("image/*"))
                },
            ) {
                Text(text = stringResource(R.string.edit_totp_open_image))
            }
            if (draft != null) {
                TextButton(onClick = { dialog = TotpDialog.Remove }) {
                    Text(text = stringResource(R.string.edit_totp_remove))
                }
            }
        }
        notice?.let { shown ->
            Text(
                text = stringResource(shown.text),
                style = MaterialTheme.typography.bodyMedium,
                color =
                    if (shown.error) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
            )
        }
        Text(
            text = stringResource(R.string.edit_totp_warning),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    // A dialog holds the focus while it is open: closing it must not hand the focus back to another field of the form.
    // Each dialog is a window of its own, so the system gives the focus back to this window after the click, and the
    // text field that had it before (Notes) takes it again and opens the keyboard. Clearing the focus in the click is
    // too early to stick; it is cleared once the dialog is gone, the window has the focus back and a frame has passed.
    LaunchedEffect(dialogsClosed) {
        if (dialogsClosed == 0) return@LaunchedEffect
        snapshotFlow { windowInfo.isWindowFocused }.first { focused -> focused }
        withFrameNanos { }
        focusManager.clearFocus()
    }
    val dismissDialog: () -> Unit = {
        dialog = null
        dialogsClosed++
    }
    when (dialog) {
        TotpDialog.Link ->
            TotpLinkDialog(
                onUse = {
                    dismissDialog()
                    notice = null
                    onChange(it)
                },
                onDismiss = dismissDialog,
            )
        TotpDialog.Secret ->
            TotpSecretDialog(
                onUse = {
                    dismissDialog()
                    notice = null
                    onChange(it)
                },
                onDismiss = dismissDialog,
            )
        TotpDialog.Remove ->
            AlertDialog(
                onDismissRequest = dismissDialog,
                title = { Text(text = stringResource(R.string.edit_totp_remove_title)) },
                text = { Text(text = stringResource(R.string.edit_totp_remove_message)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            dismissDialog()
                            notice = null
                            onChange(null)
                        },
                    ) {
                        Text(text = stringResource(R.string.edit_totp_remove_confirm))
                    }
                },
                dismissButton = {
                    TextButton(onClick = dismissDialog) {
                        Text(text = stringResource(R.string.edit_totp_cancel))
                    }
                },
            )
        TotpDialog.Scan ->
            QrScannerDialog(
                problem = scanProblem,
                onCode = { text ->
                    scannedDraft(text, exportMessage, scanWrongMessage).let { result ->
                        if (result.draft != null) {
                            dismissDialog()
                            notice = null
                            onChange(result.draft)
                        } else {
                            scanProblem = result.problem
                        }
                        result.draft != null
                    }
                },
                onClose = dismissDialog,
            )
        null -> Unit
    }
}

/** What a scanned code gave: a draft to use, or the reason to show while the scanner keeps looking. */
private class Scanned(
    val draft: TotpDraft?,
    val problem: String?,
)

private fun scannedDraft(
    text: String,
    exportMessage: String,
    wrongMessage: String,
): Scanned =
    when (val read = interpretQr(text)) {
        is ImageRead.Found -> Scanned(read.draft, null)
        ImageRead.Export -> Scanned(null, exportMessage)
        else -> Scanned(null, wrongMessage)
    }

/** What the text of a QR code is: a two-factor code, an export from another app, or something else. */
private fun interpretQr(text: String): ImageRead {
    if (text.startsWith(MIGRATION_PREFIX, ignoreCase = true)) return ImageRead.Export
    return when (val parsed = parseOtpAuth(text)) {
        is TotpParse.Ok -> ImageRead.Found(TotpDraft(parsed.config, parsed.account))
        is TotpParse.Invalid -> ImageRead.Invalid(parsed.reason)
    }
}

/** The service and account of a code, and its current value counting down. */
@Composable
private fun TotpPreview(
    draft: TotpDraft,
    modifier: Modifier = Modifier,
) {
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(draft) {
        while (true) {
            now = Instant.now()
            delay(REFRESH_MILLIS)
        }
    }
    val code = draft.config.codeAt(now)
    val who = listOfNotNull(draft.config.issuer, draft.account).joinToString(" · ")
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (who.isNotEmpty()) Text(text = who, style = MaterialTheme.typography.bodyMedium)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DialogGap),
        ) {
            Text(
                text = formatCode(code.code),
                style =
                    MaterialTheme.typography.titleLarge.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                    ),
            )
            Text(
                text = stringResource(R.string.entry_detail_totp_expires, code.secondsRemaining),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The one-time code with a space in the middle, which is how it is read out. */
private fun formatCode(code: String): String {
    if (code.length < 2) return code
    val half = code.length / 2
    return code.substring(0, half) + " " + code.substring(half)
}

/** The live code of a draft under a small heading, so a wrong secret shows before it replaces the old one. */
@Composable
private fun PreviewBlock(draft: TotpDraft) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(top = SectionGap)) {
        Text(
            text = stringResource(R.string.edit_totp_preview),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TotpPreview(draft = draft)
    }
}

/** Asks for an `otpauth://` link, hidden while typed, and accepts it only when it gives a usable code. */
@Composable
private fun TotpLinkDialog(
    onUse: (TotpDraft) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var shown by remember { mutableStateOf(false) }
    val parsed = remember(text) { if (text.isBlank()) null else parseOtpAuth(text) }
    val draft = (parsed as? TotpParse.Ok)?.let { TotpDraft(it.config, it.account) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.edit_totp_link_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(DialogGap)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(text = stringResource(R.string.edit_totp_link_label)) },
                    singleLine = true,
                    visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    isError = parsed is TotpParse.Invalid,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(SectionGap)) {
                    TextButton(onClick = { clipboardText(context)?.let { text = it.trim() } }) {
                        Text(text = stringResource(R.string.edit_totp_from_clipboard))
                    }
                    TextButton(onClick = { shown = !shown }) {
                        Text(text = stringResource(showLabel(shown)))
                    }
                }
                if (parsed is TotpParse.Invalid) {
                    Text(
                        text = stringResource(invalidMessage(parsed.reason)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (draft != null) PreviewBlock(draft)
            }
        },
        confirmButton = {
            TextButton(
                enabled = draft != null,
                onClick = {
                    draft?.let {
                        clearClipboardIfHolds(context, text.trim())
                        onUse(it)
                    }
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

/** Asks for the Base32 secret, the service and the account, and for the settings only when asked. */
@Suppress("LongMethod", "CyclomaticComplexMethod")
@Composable
private fun TotpSecretDialog(
    onUse: (TotpDraft) -> Unit,
    onDismiss: () -> Unit,
) {
    var secret by remember { mutableStateOf("") }
    var shown by remember { mutableStateOf(false) }
    var issuer by remember { mutableStateOf("") }
    var account by remember { mutableStateOf("") }
    var advanced by remember { mutableStateOf(false) }
    var algorithm by remember { mutableStateOf(TotpAlgorithm.SHA1) }
    var digits by remember { mutableStateOf(DIGIT_CHOICES.first()) }
    var periodText by remember { mutableStateOf("30") }
    val period = periodText.trim().toIntOrNull()
    val config =
        if (period == null) null else TotpConfig.fromBase32(secret, algorithm, digits, period, issuer.trim())
    val draft = config?.let { TotpDraft(it, account.trim().takeIf { name -> name.isNotEmpty() }) }
    val problem =
        when {
            secret.isBlank() -> null
            period == null || period <= 0 -> R.string.edit_totp_error_settings
            config == null -> R.string.edit_totp_error_secret
            else -> null
        }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.edit_totp_secret_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(DialogGap)) {
                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    label = { Text(text = stringResource(R.string.edit_totp_secret_label)) },
                    singleLine = true,
                    visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    isError = problem != null,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = { shown = !shown }) {
                    Text(text = stringResource(showLabel(shown)))
                }
                OutlinedTextField(
                    value = issuer,
                    onValueChange = { issuer = it },
                    label = { Text(text = stringResource(R.string.edit_totp_issuer_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = account,
                    onValueChange = { account = it },
                    label = { Text(text = stringResource(R.string.edit_totp_account_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = { advanced = !advanced }) {
                    Text(text = stringResource(R.string.edit_totp_advanced))
                }
                if (advanced) {
                    ChoiceField(
                        selected = algorithm,
                        options = TotpAlgorithm.entries.map { it to it.name },
                        onSelect = { algorithm = it },
                        label = { Text(text = stringResource(R.string.edit_totp_algorithm)) },
                    )
                    ChoiceField(
                        selected = digits,
                        options = DIGIT_CHOICES.map { it to it.toString() },
                        onSelect = { digits = it },
                        label = { Text(text = stringResource(R.string.edit_totp_digits)) },
                    )
                    OutlinedTextField(
                        value = periodText,
                        onValueChange = { periodText = it },
                        label = { Text(text = stringResource(R.string.edit_totp_period)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (problem != null) {
                    Text(
                        text = stringResource(problem),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (draft != null) PreviewBlock(draft)
            }
        },
        confirmButton = {
            TextButton(enabled = draft != null, onClick = { draft?.let(onUse) }) {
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

@StringRes
private fun showLabel(shown: Boolean): Int = if (shown) R.string.edit_totp_hide else R.string.edit_totp_show

@StringRes
private fun invalidMessage(reason: TotpInvalid): Int =
    when (reason) {
        TotpInvalid.NOT_OTPAUTH -> R.string.edit_totp_error_not_otpauth
        TotpInvalid.NOT_TOTP -> R.string.edit_totp_error_not_totp
        TotpInvalid.BAD_SECRET -> R.string.edit_totp_error_secret
        TotpInvalid.BAD_PERIOD, TotpInvalid.BAD_DIGITS, TotpInvalid.BAD_ALGORITHM -> R.string.edit_totp_error_settings
        TotpInvalid.MALFORMED -> R.string.edit_totp_error_malformed
    }

/** What reading a QR code from a picture answered. */
private sealed interface ImageRead {
    data object Failed : ImageRead

    data object NoCode : ImageRead

    data object Export : ImageRead

    class Invalid(
        val reason: TotpInvalid,
    ) : ImageRead

    class Found(
        val draft: TotpDraft,
    ) : ImageRead
}

private fun readQrImage(
    context: Context,
    uri: Uri,
): ImageRead =
    when (val read = decodeQrImage(context, uri)) {
        QrImageText.Failed -> ImageRead.Failed
        QrImageText.NoCode -> ImageRead.NoCode
        is QrImageText.Text -> interpretQr(read.text)
    }

/** What looking for a QR code in a picture gave: the text of the code, or why there is none. */
internal sealed interface QrImageText {
    data object Failed : QrImageText

    data object NoCode : QrImageText

    class Text(
        val text: String,
    ) : QrImageText
}

/**
 * Reads the picture the user chose, in memory only (nothing is copied to a file), and finds a QR code in it. A large
 * picture is decoded at a lower resolution, and the pixels are zeroed afterwards.
 */
@Suppress("ReturnCount", "SwallowedException")
internal fun decodeQrImage(
    context: Context,
    uri: Uri,
): QrImageText {
    val sample = sampleSizeOf(context, uri) ?: return QrImageText.Failed
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val bitmap =
        try {
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        } catch (failure: IOException) {
            null
        } ?: return QrImageText.Failed
    val width = bitmap.width
    val height = bitmap.height
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    bitmap.recycle()
    val text = QrDecoder.decodeArgb(pixels, width, height)
    pixels.fill(0)
    return if (text == null) QrImageText.NoCode else QrImageText.Text(text)
}

/** The power of two to shrink the picture by so it stays within the decoder's limits, or null if it cannot be read. */
@Suppress("SwallowedException")
private fun sampleSizeOf(
    context: Context,
    uri: Uri,
): Int? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    try {
        val stream = context.contentResolver.openInputStream(uri) ?: return null
        stream.use { BitmapFactory.decodeStream(it, null, bounds) }
    } catch (failure: IOException) {
        return null
    }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / sample > QrDecoder.MAX_SIDE ||
        bounds.outHeight / sample > QrDecoder.MAX_SIDE ||
        (bounds.outWidth / sample).toLong() * (bounds.outHeight / sample) > MAX_IMAGE_PIXELS
    ) {
        sample *= 2
    }
    return sample
}

/** The text on the clipboard, or null when it holds something else. Only called after the user pressed a button. */
internal fun clipboardText(context: Context): String? {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    val clip = manager.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    return clip.getItemAt(0).coerceToText(context)?.toString()
}

/** Empties the clipboard when it still holds [text], so a pasted link does not stay there after it is used. */
internal fun clearClipboardIfHolds(
    context: Context,
    text: String,
) {
    if (text.isEmpty() || clipboardText(context)?.trim() != text) return
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        manager.clearPrimaryClip()
    } else {
        manager.setPrimaryClip(ClipData.newPlainText("", ""))
    }
}
