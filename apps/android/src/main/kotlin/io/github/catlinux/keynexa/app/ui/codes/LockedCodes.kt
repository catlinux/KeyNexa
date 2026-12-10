package io.github.catlinux.keynexa.app.ui.codes

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import io.github.catlinux.keynexa.app.AppContainer
import io.github.catlinux.keynexa.app.ClipboardGuard
import io.github.catlinux.keynexa.app.R
import io.github.catlinux.keynexa.app.nav.Screen
import io.github.catlinux.keynexa.platform.codes.CodesOpen
import io.github.catlinux.keynexa.platform.codes.codesAliasFor
import io.github.catlinux.keynexa.session.KnownVault
import io.github.catlinux.keynexa.session.SessionState
import io.github.catlinux.keynexa.vault.CodesSnapshot
import io.github.catlinux.keynexa.vault.codesSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.time.Instant
import javax.crypto.Cipher
import kotlin.coroutines.resume

/** How the attempt to open the copy ended. */
private sealed interface Attempt {
    class Opened(
        val snapshot: CodesSnapshot,
    ) : Attempt

    /** The fingerprint was cancelled or failed; nothing is shown. */
    data object Cancelled : Attempt

    /** The key was invalidated or the copy could not be read; the copy is gone and the message says why. */
    data object Unreadable : Attempt
}

/** The texts of the system prompt: what it asks, the vault it is for, and the way out. */
private class PromptTexts(
    val title: String,
    val subtitle: String,
    val negative: String,
)

/**
 * The codes of a vault that stays locked (ADR-0017): the fingerprint is asked every time and the codes come from the
 * encrypted copy, never from the vault. The decrypted snapshot lives only in this screen and is zeroed when it leaves
 * the front or the app goes to the background. With the same vault already open, its live codes are shown instead.
 */
@Composable
fun LockedCodesScreen(
    container: AppContainer,
    vault: KnownVault,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by container.session.state.collectAsState()
    val live = (state as? SessionState.Open)?.takeIf { it.vault.location == vault.location }
    if (live != null) {
        LiveCodes(container, live, onClose, modifier)
        return
    }
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    var snapshot by remember(vault) { mutableStateOf<CodesSnapshot?>(null) }
    var unreadable by remember(vault) { mutableStateOf(false) }
    var prompt by remember(vault) { mutableStateOf<BiometricPrompt?>(null) }
    val title = stringResource(R.string.codes_prompt_title)
    val negative = stringResource(R.string.codes_prompt_negative)
    val texts = PromptTexts(title, vault.name, negative)
    val lifecycle = activity?.lifecycle

    CloseOnStop(lifecycle) {
        prompt?.cancelAuthentication()
        snapshot?.wipe()
        snapshot = null
        unreadable = false
        onClose()
    }
    DisposableEffect(snapshot) {
        val held = snapshot
        onDispose { held?.wipe() }
    }
    LaunchedEffect(vault) {
        when (val attempt = attempt(container, vault, activity, texts) { prompt = it }) {
            Attempt.Cancelled -> onClose()
            Attempt.Unreadable -> unreadable = true
            is Attempt.Opened -> snapshot = attempt.snapshot
        }
    }
    val loaded = snapshot
    when {
        unreadable -> InvalidationDialog(onDismiss = onClose)
        loaded != null ->
            CodesScreen(
                snapshot = loaded,
                writtenAt = loaded.writtenAt,
                onCopy = { item, code -> copyCode(context, container, item.title, code) },
                onBack = onClose,
                modifier = modifier,
            )
        else -> Box(modifier = modifier.fillMaxSize())
    }
}

/** The live codes of the same vault, already open: the same screen as the vault menu, without a prompt or a copy. */
@Composable
private fun LiveCodes(
    container: AppContainer,
    open: SessionState.Open,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val snapshot = remember(open.current) { open.current.codesSnapshot(Instant.now()) }
    DisposableEffect(snapshot) { onDispose { snapshot.wipe() } }
    val lifecycle = (context as? FragmentActivity)?.lifecycle
    CloseOnStop(lifecycle) {
        snapshot.wipe()
        onClose()
    }
    CodesScreen(
        snapshot = snapshot,
        writtenAt = null,
        onCopy = { item, code -> copyCode(context, container, item.title, code) },
        onBack = onClose,
        onEdit = { container.navigator.push(Screen.EntryEdit(it.entryId, null)) },
        modifier = modifier,
    )
}

/** Runs [close] when the activity stops, this change included: the codes never outlive the front of the app. */
@Composable
private fun CloseOnStop(
    lifecycle: Lifecycle?,
    close: () -> Unit,
) {
    DisposableEffect(lifecycle) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) close()
            }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
}

/** The copy as a sensitive clip, cleared by the clipboard timer, without ever showing or logging the code. */
private fun copyCode(
    context: Context,
    container: AppContainer,
    title: String,
    code: String,
) {
    ClipboardGuard.copy(
        context,
        title.ifBlank { context.getString(R.string.codes_title) },
        code,
        sensitive = true,
        clearAfterSeconds = container.settings.values.clipboardSeconds,
    )
}

/** Explains that the copy is gone and that the next unlock with the master password writes it again. */
@Composable
private fun InvalidationDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(text = stringResource(R.string.codes_invalidated_message)) },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(text = stringResource(R.string.codes_invalidated_ok)) }
        },
    )
}

/**
 * Asks for the fingerprint around [container.codesKeys]'s cipher, then opens the copy. A key that was invalidated or
 * is missing, and a copy that does not decrypt or parse, delete the copy and the key but keep the option on.
 */
private suspend fun attempt(
    container: AppContainer,
    vault: KnownVault,
    activity: FragmentActivity?,
    texts: PromptTexts,
    keep: (BiometricPrompt?) -> Unit,
): Attempt {
    val location = vault.location.value
    val cipher = decryptCipherOrNull(container, location)
    if (cipher == null) {
        container.codesCopy.invalidate(location)
        return Attempt.Unreadable
    }
    if (activity == null) return Attempt.Cancelled
    val authorised = prompt(activity, cipher, texts, keep) ?: return Attempt.Cancelled
    return when (val result = withContext(Dispatchers.IO) { container.codesCopy.open(location, authorised) }) {
        is CodesOpen.Ok -> Attempt.Opened(result.snapshot)
        CodesOpen.Unreadable -> {
            container.codesCopy.invalidate(location)
            Attempt.Unreadable
        }
    }
}

/**
 * The cipher of the vault's codes key, or null when the key is missing, was invalidated by new fingerprints
 * (KeyPermanentlyInvalidatedException) or the Keystore fails underneath: the copy cannot be opened either way.
 */
@Suppress("SwallowedException")
private fun decryptCipherOrNull(
    container: AppContainer,
    location: String,
): Cipher? =
    try {
        container.codesKeys.decryptCipher(codesAliasFor(location))
    } catch (unusable: GeneralSecurityException) {
        null
    } catch (unusable: ProviderException) {
        null
    }

/**
 * The system prompt with BIOMETRIC_STRONG only, and a crypto object so the cipher is usable only after it. Returns the
 * authorised cipher, or null when the user cancelled or the prompt failed.
 */
private suspend fun prompt(
    activity: FragmentActivity,
    cipher: Cipher,
    texts: PromptTexts,
    keep: (BiometricPrompt?) -> Unit,
): Cipher? =
    suspendCancellableCoroutine { continuation ->
        val callback =
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    continuation.resume(result.cryptoObject?.cipher)
                }

                override fun onAuthenticationError(
                    errorCode: Int,
                    errString: CharSequence,
                ) {
                    continuation.resume(null)
                }
            }
        val info =
            BiometricPrompt.PromptInfo
                .Builder()
                .setTitle(texts.title)
                .setSubtitle(texts.subtitle)
                .setNegativeButtonText(texts.negative)
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                .setConfirmationRequired(false)
                .build()
        val biometric = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback)
        keep(biometric)
        continuation.invokeOnCancellation { biometric.cancelAuthentication() }
        biometric.authenticate(info, BiometricPrompt.CryptoObject(cipher))
    }
