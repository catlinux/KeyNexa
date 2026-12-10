package io.github.catlinux.keynexa.app.nav

import java.util.UUID

/** What the system back gesture does on a screen. */
enum class BackAction {
    /** Go back one screen, as the back arrow of that screen does. */
    Back,

    /** Clear the clipboard, lock the vault (or dismiss the failed unlock) and return to the start. */
    LockAndReset,

    /** The app does not take the gesture: the system leaves the app. */
    None,
}

/**
 * The system back gesture on [screen], which must do the same as the screen's own back arrow. The root group of an
 * open vault and the unlock screen are the exceptions: there the gesture leaves the vault. [rootGroupId] is the root
 * group of the open vault, when there is one, so a group screen that shows the root is told apart from a subgroup.
 */
fun backActionFor(
    screen: Screen,
    rootGroupId: UUID? = null,
): BackAction =
    when (screen) {
        Screen.Home -> BackAction.None
        is Screen.Unlock -> BackAction.LockAndReset
        is Screen.Group ->
            if (screen.groupId == null || screen.groupId == rootGroupId) BackAction.LockAndReset else BackAction.Back
        is Screen.LockedCodes -> BackAction.Back
        else -> BackAction.Back
    }
