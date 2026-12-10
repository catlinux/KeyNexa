package io.github.catlinux.keynexa.desktop.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.WindowState
import io.github.catlinux.keynexa.desktop.CodesKeyUnwrap
import io.github.catlinux.keynexa.desktop.app.generated.resources.Res
import io.github.catlinux.keynexa.desktop.app.generated.resources.codes_invalidated_message
import io.github.catlinux.keynexa.desktop.app.generated.resources.dialog_ok
import io.github.catlinux.keynexa.desktop.app.generated.resources.settings_codes_hello_failed
import io.github.catlinux.keynexa.platform.codes.CodesOpen
import io.github.catlinux.keynexa.platform.codes.codesAliasFor
import io.github.catlinux.keynexa.session.KnownVault
import io.github.catlinux.keynexa.session.SessionState
import io.github.catlinux.keynexa.vault.CodesSnapshot
import io.github.catlinux.keynexa.vault.Vault
import io.github.catlinux.keynexa.vault.codesSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import java.time.Instant

/** How long a locked codes screen may stay idle when the setting asks for no time limit. */
internal const val LOCKED_CODES_IDLE_MINUTES = 5

/** How often the idle time of the locked codes screen is looked at while it is open. */
private const val IDLE_CHECK_MILLIS = 15_000L

/** What went wrong and closes the screen with a message: never a value from the vault. */
private enum class LockedCodesProblem {
    /** The key or the copy no longer opens: both are deleted and the option stays on. */
    Unreadable,

    /** Hello failed: nothing is deleted. */
    HelloFailed,
}

/** How reading the copy of a locked vault ended. */
private sealed interface OpenedCopy {
    class Ready(
        val snapshot: CodesSnapshot,
    ) : OpenedCopy

    /** The user dismissed the Hello prompt; nothing is shown. */
    data object Cancelled : OpenedCopy

    /** The key and the copy are gone; the message says what to do next. */
    data object Unreadable : OpenedCopy

    /** Hello failed; the message is generic and nothing is deleted. */
    data object HelloFailed : OpenedCopy
}

/**
 * The codes of a vault that stays locked (ADR-0017): the Windows Hello prompt is asked every time and the codes come
 * from the encrypted copy, never from the vault. The decrypted snapshot is zeroed when the screen goes away, when the
 * window is minimised, when Windows locks or suspends, or after the idle time. With the same vault already open, its
 * live codes are shown instead, without a prompt.
 */
@Composable
@Suppress("LongParameterList")
internal fun DesktopLockedCodes(
    container: DesktopContainer,
    vault: KnownVault,
    open: SessionState.Open?,
    view: DesktopVaultState,
    windowState: WindowState,
    idle: IdleTimer,
    idleMinutes: Int,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (open != null && open.vault.location == vault.location) {
        LiveCodes(open.current, view, windowState, idle, idleMinutes, onClose, modifier)
        return
    }
    var snapshot by remember(vault) { mutableStateOf<CodesSnapshot?>(null) }
    var problem by remember(vault) { mutableStateOf<LockedCodesProblem?>(null) }
    DisposableEffect(snapshot) {
        val held = snapshot
        onDispose { held?.wipe() }
    }
    CloseOnMinimise(windowState, onClose)
    CloseWhenIdle(idle, idleMinutes, onClose)
    LaunchedEffect(vault) {
        when (val opened = openCopy(container, vault)) {
            is OpenedCopy.Ready -> snapshot = opened.snapshot
            OpenedCopy.Cancelled -> onClose()
            OpenedCopy.Unreadable -> problem = LockedCodesProblem.Unreadable
            OpenedCopy.HelloFailed -> problem = LockedCodesProblem.HelloFailed
        }
    }
    val held = snapshot
    val failure = problem
    when {
        failure != null -> LockedCodesDialog(problem = failure, onDismiss = onClose, modifier = modifier)
        held != null ->
            DesktopCodesScreen(
                snapshot = held,
                writtenAt = held.writtenAt,
                onCopy = { item, code -> view.copy(code, item.title, sensitive = true) },
                onBack = onClose,
                modifier = modifier,
            )
        // Empty until Hello answers, so nothing of the copy shows before it is open.
        else -> Box(modifier = modifier.fillMaxSize())
    }
}

/** The live codes of the same vault, already open: the screen of the vault menu, without a prompt or a copy. */
@Composable
@Suppress("LongParameterList")
private fun LiveCodes(
    vault: Vault,
    view: DesktopVaultState,
    windowState: WindowState,
    idle: IdleTimer,
    idleMinutes: Int,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snapshot = remember(vault) { vault.codesSnapshot(Instant.now()) }
    DisposableEffect(snapshot) { onDispose { snapshot.wipe() } }
    CloseOnMinimise(windowState, onClose)
    CloseWhenIdle(idle, idleMinutes, onClose)
    DesktopCodesScreen(
        snapshot = snapshot,
        writtenAt = null,
        onCopy = { item, code -> view.copy(code, item.title, sensitive = true) },
        onBack = onClose,
        onEdit = { item ->
            view.editEntry(vault, item.entryId)
            onClose()
        },
        modifier = modifier,
    )
}

/**
 * Asks Hello for the key of the vault's copy and opens it, off the interface thread. A key or a copy that no longer
 * opens deletes both and keeps the option on; a cancel or a Hello failure deletes nothing.
 */
private suspend fun openCopy(
    container: DesktopContainer,
    vault: KnownVault,
): OpenedCopy {
    val location = vault.location.value
    return when (val unwrapped = withContext(Dispatchers.IO) { container.codesKeys.unwrap(codesAliasFor(location)) }) {
        is CodesKeyUnwrap.Ready ->
            when (val opened = withContext(Dispatchers.IO) { container.codesCopy.open(location, unwrapped.cipher) }) {
                is CodesOpen.Ok -> OpenedCopy.Ready(opened.snapshot)
                CodesOpen.Unreadable -> {
                    container.codesCopy.invalidate(location)
                    OpenedCopy.Unreadable
                }
            }
        CodesKeyUnwrap.Cancelled -> OpenedCopy.Cancelled
        CodesKeyUnwrap.Unreadable -> {
            container.codesCopy.invalidate(location)
            OpenedCopy.Unreadable
        }
        is CodesKeyUnwrap.Failed -> OpenedCopy.HelloFailed
    }
}

/** Closes the codes when the window is minimised: they never wait in the taskbar. */
@Composable
private fun CloseOnMinimise(
    windowState: WindowState,
    onClose: () -> Unit,
) {
    LaunchedEffect(windowState) {
        snapshotFlow { windowState.isMinimized }.collect { if (it) onClose() }
    }
}

/** Closes the codes after [minutes] without activity, with the timer the vault lock already uses. */
@Composable
private fun CloseWhenIdle(
    idle: IdleTimer,
    minutes: Int,
    onClose: () -> Unit,
) {
    LaunchedEffect(idle, minutes) {
        while (true) {
            delay(IDLE_CHECK_MILLIS)
            if (idle.isDue(minutes)) {
                onClose()
                return@LaunchedEffect
            }
        }
    }
}

/** Says why the copy did not open; the text never carries a value from the vault. */
@Composable
private fun LockedCodesDialog(
    problem: LockedCodesProblem,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val message =
        when (problem) {
            LockedCodesProblem.Unreadable -> stringResource(Res.string.codes_invalidated_message)
            LockedCodesProblem.HelloFailed -> stringResource(Res.string.settings_codes_hello_failed)
        }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        text = { Text(text = message) },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(Res.string.dialog_ok))
            }
        },
    )
}
