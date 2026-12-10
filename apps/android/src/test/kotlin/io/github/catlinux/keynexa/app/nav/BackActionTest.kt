package io.github.catlinux.keynexa.app.nav

import io.github.catlinux.keynexa.session.KnownVault
import io.github.catlinux.keynexa.vault.VaultLocation
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

/** The system back gesture on each screen: the same as its back arrow, except at the root of the vault. */
class BackActionTest {
    private val rootGroup = UUID.randomUUID()
    private val subgroup = UUID.randomUUID()
    private val entry = UUID.randomUUID()
    private val vault = KnownVault("test", VaultLocation("content://test/vault.kdbx"))

    @Test
    fun theStartScreenDoesNotTakeTheGesture() {
        assertEquals(BackAction.None, backActionFor(Screen.Home))
    }

    @Test
    fun theScreensOutsideTheVaultGoBackOneScreen() {
        assertEquals(BackAction.Back, backActionFor(Screen.Settings))
        assertEquals(BackAction.Back, backActionFor(Screen.CreateVault))
    }

    @Test
    fun unlockingLeavesTheVault() {
        assertEquals(BackAction.LockAndReset, backActionFor(Screen.Unlock(vault), rootGroup))
    }

    @Test
    fun theRootGroupLocksTheVault() {
        assertEquals(BackAction.LockAndReset, backActionFor(Screen.Group(null), rootGroup))
        assertEquals(BackAction.LockAndReset, backActionFor(Screen.Group(rootGroup), rootGroup))
    }

    @Test
    fun aSubgroupGoesBackOneScreen() {
        assertEquals(BackAction.Back, backActionFor(Screen.Group(subgroup), rootGroup))
    }

    @Test
    fun aGroupScreenWithoutAnOpenVaultIsNotTheRoot() {
        assertEquals(BackAction.Back, backActionFor(Screen.Group(subgroup), null))
    }

    @Test
    fun searchRecycleBinAndImportGoBackOneScreen() {
        assertEquals(BackAction.Back, backActionFor(Screen.Search(null), rootGroup))
        assertEquals(BackAction.Back, backActionFor(Screen.Search(rootGroup), rootGroup))
        assertEquals(BackAction.Back, backActionFor(Screen.RecycleBin, rootGroup))
        assertEquals(BackAction.Back, backActionFor(Screen.AuthenticatorImport, rootGroup))
    }

    @Test
    fun anEntryAndItsEditorGoBackOneScreen() {
        assertEquals(BackAction.Back, backActionFor(Screen.EntryDetail(entry), rootGroup))
        assertEquals(BackAction.Back, backActionFor(Screen.EntryEdit(entry, null), rootGroup))
        assertEquals(BackAction.Back, backActionFor(Screen.EntryEdit(null, rootGroup), rootGroup))
    }

    @Test
    fun theCodesOfALockedVaultGoBackOneScreen() {
        assertEquals(BackAction.Back, backActionFor(Screen.LockedCodes(vault), rootGroup))
    }
}
