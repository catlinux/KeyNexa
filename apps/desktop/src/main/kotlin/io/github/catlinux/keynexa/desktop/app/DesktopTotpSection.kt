@file:Suppress("TooManyFunctions")

package io.github.catlinux.keynexa.desktop.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.github.catlinux.keynexa.desktop.app.generated.resources.Res
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_cancel
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_account_label
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_advanced
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_algorithm
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_digits
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_error_malformed
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_error_not_otpauth
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_error_not_totp
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_error_secret
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_error_settings
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_from_clipboard
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_image_export
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_image_failed
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_image_hint
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_image_no_code
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_issuer_label
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_link_label
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_link_title
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_none
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_open_image
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_paste_link
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_period
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_preview
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_remove
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_remove_confirm
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_remove_message
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_remove_title
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_secret_label
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_secret_title
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_title
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_type_secret
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_use
import io.github.catlinux.keynexa.desktop.app.generated.resources.edit_totp_warning
import io.github.catlinux.keynexa.desktop.app.generated.resources.entry_detail_hide
import io.github.catlinux.keynexa.desktop.app.generated.resources.entry_detail_show
import io.github.catlinux.keynexa.desktop.app.generated.resources.entry_detail_totp_expires
import io.github.catlinux.keynexa.qr.QrDecoder
import io.github.catlinux.keynexa.ui.fields.ChoiceField
import io.github.catlinux.keynexa.vault.TotpAlgorithm
import io.github.catlinux.keynexa.vault.TotpConfig
import io.github.catlinux.keynexa.vault.TotpDraft
import io.github.catlinux.keynexa.vault.TotpInvalid
import io.github.catlinux.keynexa.vault.TotpParse
import io.github.catlinux.keynexa.vault.parseOtpAuth
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import java.time.Instant
import javax.imageio.ImageIO

private val SectionGap = 6.dp
private val DialogGap = 8.dp
private const val REFRESH_MILLIS = 1_000L
private const val MAX_IMAGE_BYTES = 20_971_520L
private const val MIGRATION_PREFIX = "otpauth-migration:"
private const val SIX_DIGITS = 6
private const val EIGHT_DIGITS = 8
private val DIGIT_CHOICES = listOf(SIX_DIGITS, EIGHT_DIGITS)

private enum class TotpDialog { Link, Secret, Remove }

private class Notice(
    val text: StringResource,
    val error: Boolean,
)

/**
 * The two-factor code of the entry in the editor: what it is now, and the three ways to give it another one (a pasted
 * link, a typed secret, or a picture of the QR code), plus removing it. Every new code is previewed before it is used.
 */
@OptIn(ExperimentalLayoutApi::class)
@Suppress("LongMethod", "CyclomaticComplexMethod")
@Composable
internal fun TotpSection(
    draft: TotpDraft?,
    onChange: (TotpDraft?) -> Unit,
    parent: Frame,
    modifier: Modifier = Modifier,
) {
    var dialog by remember { mutableStateOf<TotpDialog?>(null) }
    var notice by remember { mutableStateOf<Notice?>(null) }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(SectionGap)) {
        Text(text = stringResource(Res.string.edit_totp_title), style = MaterialTheme.typography.titleMedium)
        if (draft == null) {
            Text(
                text = stringResource(Res.string.edit_totp_none),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            TotpPreview(draft = draft)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(SectionGap)) {
            TextButton(onClick = { dialog = TotpDialog.Link }) {
                Text(text = stringResource(Res.string.edit_totp_paste_link))
            }
            TextButton(onClick = { dialog = TotpDialog.Secret }) {
                Text(text = stringResource(Res.string.edit_totp_type_secret))
            }
            TextButton(
                onClick = {
                    notice = null
                    when (val read = readQrImage(parent)) {
                        ImageRead.Cancelled -> Unit
                        ImageRead.Failed -> notice = Notice(Res.string.edit_totp_image_failed, error = true)
                        ImageRead.NoCode -> notice = Notice(Res.string.edit_totp_image_no_code, error = true)
                        ImageRead.Export -> notice = Notice(Res.string.edit_totp_image_export, error = true)
                        is ImageRead.Invalid -> notice = Notice(invalidMessage(read.reason), error = true)
                        is ImageRead.Found -> {
                            onChange(read.draft)
                            notice = Notice(Res.string.edit_totp_image_hint, error = false)
                        }
                    }
                },
            ) {
                Text(text = stringResource(Res.string.edit_totp_open_image))
            }
            if (draft != null) {
                TextButton(onClick = { dialog = TotpDialog.Remove }) {
                    Text(text = stringResource(Res.string.edit_totp_remove))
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
            text = stringResource(Res.string.edit_totp_warning),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    when (dialog) {
        TotpDialog.Link ->
            TotpLinkDialog(
                onUse = {
                    dialog = null
                    notice = null
                    onChange(it)
                },
                onDismiss = { dialog = null },
            )
        TotpDialog.Secret ->
            TotpSecretDialog(
                onUse = {
                    dialog = null
                    notice = null
                    onChange(it)
                },
                onDismiss = { dialog = null },
            )
        TotpDialog.Remove ->
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(text = stringResource(Res.string.edit_totp_remove_title)) },
                text = { Text(text = stringResource(Res.string.edit_totp_remove_message)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            dialog = null
                            notice = null
                            onChange(null)
                        },
                    ) {
                        Text(text = stringResource(Res.string.edit_totp_remove_confirm))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { dialog = null }) {
                        Text(text = stringResource(Res.string.edit_cancel))
                    }
                },
            )
        null -> Unit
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
                text = formatTotpCode(code.code),
                style =
                    MaterialTheme.typography.titleLarge.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                    ),
            )
            Text(
                text = stringResource(Res.string.entry_detail_totp_expires, code.secondsRemaining),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Asks for an `otpauth://` link, hidden while typed, and accepts it only when it gives a usable code. */
@Composable
private fun TotpLinkDialog(
    onUse: (TotpDraft) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var shown by remember { mutableStateOf(false) }
    val parsed = remember(text) { if (text.isBlank()) null else parseOtpAuth(text) }
    val draft = (parsed as? TotpParse.Ok)?.let { TotpDraft(it.config, it.account) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(Res.string.edit_totp_link_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(DialogGap)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(text = stringResource(Res.string.edit_totp_link_label)) },
                    singleLine = true,
                    visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
                    isError = parsed is TotpParse.Invalid,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(SectionGap)) {
                    TextButton(onClick = { readClipboardText()?.let { text = it.trim() } }) {
                        Text(text = stringResource(Res.string.edit_totp_from_clipboard))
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
                        clearClipboardIfHolds(text.trim())
                        onUse(it)
                    }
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
            period == null || period <= 0 -> Res.string.edit_totp_error_settings
            config == null -> Res.string.edit_totp_error_secret
            else -> null
        }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(Res.string.edit_totp_secret_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(DialogGap)) {
                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    label = { Text(text = stringResource(Res.string.edit_totp_secret_label)) },
                    singleLine = true,
                    visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
                    isError = problem != null,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = { shown = !shown }) {
                    Text(text = stringResource(showLabel(shown)))
                }
                OutlinedTextField(
                    value = issuer,
                    onValueChange = { issuer = it },
                    label = { Text(text = stringResource(Res.string.edit_totp_issuer_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = account,
                    onValueChange = { account = it },
                    label = { Text(text = stringResource(Res.string.edit_totp_account_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = { advanced = !advanced }) {
                    Text(text = stringResource(Res.string.edit_totp_advanced))
                }
                if (advanced) {
                    ChoiceField(
                        selected = algorithm,
                        options = TotpAlgorithm.entries.map { it to it.name },
                        onSelect = { algorithm = it },
                        label = { Text(text = stringResource(Res.string.edit_totp_algorithm)) },
                    )
                    ChoiceField(
                        selected = digits,
                        options = DIGIT_CHOICES.map { it to it.toString() },
                        onSelect = { digits = it },
                        label = { Text(text = stringResource(Res.string.edit_totp_digits)) },
                    )
                    OutlinedTextField(
                        value = periodText,
                        onValueChange = { periodText = it },
                        label = { Text(text = stringResource(Res.string.edit_totp_period)) },
                        singleLine = true,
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

/** The live code of a draft under a small heading, so a wrong secret shows before it replaces the old one. */
@Composable
private fun PreviewBlock(draft: TotpDraft) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(top = SectionGap)) {
        Text(
            text = stringResource(Res.string.edit_totp_preview),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TotpPreview(draft = draft)
    }
}

private fun showLabel(shown: Boolean): StringResource =
    if (shown) Res.string.entry_detail_hide else Res.string.entry_detail_show

private fun invalidMessage(reason: TotpInvalid): StringResource =
    when (reason) {
        TotpInvalid.NOT_OTPAUTH -> Res.string.edit_totp_error_not_otpauth
        TotpInvalid.NOT_TOTP -> Res.string.edit_totp_error_not_totp
        TotpInvalid.BAD_SECRET -> Res.string.edit_totp_error_secret
        TotpInvalid.BAD_PERIOD, TotpInvalid.BAD_DIGITS, TotpInvalid.BAD_ALGORITHM -> Res.string.edit_totp_error_settings
        TotpInvalid.MALFORMED -> Res.string.edit_totp_error_malformed
    }

/** What reading a QR code from a picture answered. */
private sealed interface ImageRead {
    data object Cancelled : ImageRead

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

private fun readQrImage(parent: Frame): ImageRead =
    when (val read = decodeQrImage(parent)) {
        QrImageText.Cancelled -> ImageRead.Cancelled
        QrImageText.Failed -> ImageRead.Failed
        QrImageText.NoCode -> ImageRead.NoCode
        is QrImageText.Text -> interpretQr(read.text)
    }

/** What looking for a QR code in a picture the user chose gave: the text of the code, or why there is none. */
internal sealed interface QrImageText {
    data object Cancelled : QrImageText

    data object Failed : QrImageText

    data object NoCode : QrImageText

    class Text(
        val text: String,
    ) : QrImageText
}

/** Asks for a picture and finds a QR code in it in memory only. The pixels are zeroed afterwards. */
@Suppress("ReturnCount", "TooGenericExceptionCaught", "SwallowedException")
internal fun decodeQrImage(parent: Frame): QrImageText {
    val file = chooseFile(parent, null) ?: return QrImageText.Cancelled
    if (file.length() > MAX_IMAGE_BYTES) return QrImageText.Failed
    val image =
        try {
            readBoundedImage(file)
        } catch (failure: IOException) {
            null
        } catch (failure: RuntimeException) {
            null
        } ?: return QrImageText.Failed
    val width = image.width
    val height = image.height
    val pixels = IntArray(width * height)
    image.getRGB(0, 0, width, height, pixels, 0, width)
    val text = QrDecoder.decodeArgb(pixels, width, height)
    pixels.fill(0)
    return if (text == null) QrImageText.NoCode else QrImageText.Text(text)
}

/**
 * The first picture in [file], or null when it is not one or is larger than the decoder takes. The size is read from
 * the header before any pixel is decoded, so a small file that declares a huge picture cannot exhaust the memory.
 */
@Suppress("ReturnCount")
internal fun readBoundedImage(file: File): BufferedImage? {
    val input = ImageIO.createImageInputStream(file) ?: return null
    input.use {
        val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: return null
        try {
            reader.setInput(input, true, true)
            val width = reader.getWidth(0)
            val height = reader.getHeight(0)
            if (width !in 1..QrDecoder.MAX_SIDE || height !in 1..QrDecoder.MAX_SIDE) return null
            return reader.read(0)
        } finally {
            reader.dispose()
        }
    }
}

/** What the text of a QR code is: a two-factor code, an export from another app, or something else. */
private fun interpretQr(text: String): ImageRead {
    if (text.startsWith(MIGRATION_PREFIX, ignoreCase = true)) return ImageRead.Export
    return when (val parsed = parseOtpAuth(text)) {
        is TotpParse.Ok -> ImageRead.Found(TotpDraft(parsed.config, parsed.account))
        is TotpParse.Invalid -> ImageRead.Invalid(parsed.reason)
    }
}

/** The text on the system clipboard, or null when it holds something else or cannot be read. */
@Suppress("SwallowedException")
internal fun readClipboardText(): String? =
    try {
        Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String
    } catch (failure: UnsupportedFlavorException) {
        null
    } catch (failure: IOException) {
        null
    } catch (failure: IllegalStateException) {
        null
    }

/** Empties the clipboard when it still holds [text], so a pasted link does not stay there after it is used. */
@Suppress("SwallowedException")
internal fun clearClipboardIfHolds(text: String) {
    if (text.isEmpty() || readClipboardText()?.trim() != text) return
    try {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(""), null)
    } catch (failure: IllegalStateException) {
        // The clipboard is busy; the link stays there until something else replaces it.
    }
}
