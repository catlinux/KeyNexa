package io.github.catlinux.keynexa.desktop.app

import io.github.catlinux.keynexa.vault.Entry
import io.github.catlinux.keynexa.vault.FieldValue
import io.github.catlinux.keynexa.vault.Group
import io.github.catlinux.keynexa.vault.ImportChoice
import io.github.catlinux.keynexa.vault.MigratedAccount
import io.github.catlinux.keynexa.vault.MigrationUnsupported
import io.github.catlinux.keynexa.vault.NewVault
import io.github.catlinux.keynexa.vault.TotpConfig
import io.github.catlinux.keynexa.vault.Vault
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

/** Turning the choices made in the import dialog into what the vault editor applies. */
class DesktopAuthenticatorImportTest {
    private val groupId = UUID(0L, 1L)
    private val entryId = UUID(0L, 2L)

    private fun account(
        issuer: String?,
        name: String?,
    ) = MigratedAccount(TotpConfig("12345678901234567890".toByteArray()), issuer, name, null)

    private fun vaultWith(entry: Entry): Vault =
        NewVault().create("Test").let { created ->
            created.copy(root = Group(id = created.root.id, name = "Test", entries = listOf(entry)))
        }

    @Test
    fun anAccountMatchingAnEntryDefaultsToThatEntryAndOtherwiseToANewOne() {
        val entry =
            Entry(
                id = entryId,
                fields =
                    mapOf(
                        Entry.TITLE to FieldValue("GitHub"),
                        Entry.USER_NAME to FieldValue("ana"),
                    ),
            )
        val vault = vaultWith(entry)

        assertEquals(ImportPick.Existing(entryId), defaultPick(account("GitHub", "ana"), vault, emptySet()))
        assertEquals(ImportPick.NewEntry, defaultPick(account("Zzz", "ana"), vault, emptySet()))
        assertEquals(ImportPick.NewEntry, defaultPick(account("GitHub", "bob"), vault, emptySet()))
        assertEquals(ImportPick.NewEntry, defaultPick(account("GitHub", "ana"), vault, setOf(entryId)))
    }

    @Test
    fun anAccountTheAppCannotReadIsLeftOut() {
        val unreadable = MigratedAccount(null, "Old", "x", MigrationUnsupported.HOTP)
        val vault = vaultWith(Entry(id = entryId))

        assertEquals(ImportPick.Skip, defaultPick(unreadable, vault, emptySet()))
    }

    @Test
    fun theChoicesBecomeEditorChoicesInOrderWithTheChosenGroupForNewEntries() {
        val accounts = listOf(account("A", "a"), account("B", "b"), account("C", "c"))
        val picks = mapOf(0 to ImportPick.Existing(entryId), 1 to ImportPick.NewEntry)

        val items = importItems(accounts, picks, groupId)

        assertEquals(
            listOf(ImportChoice.AddTo(entryId), ImportChoice.NewEntry(groupId), ImportChoice.Skip),
            items.map { it.choice },
        )
    }
}
