package io.github.catlinux.keynexa.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.UUID

/** Suggesting the entry of an exported account and applying the choices made for a whole export. */
class AuthenticatorImportTest {
    private val ids = TestIds()

    private val github =
        testEntry(
            ids(),
            "GitHub",
            mapOf(
                Entry.USER_NAME to FieldValue("ana@example.org"),
                Entry.URL to FieldValue("https://github.com/login"),
            ),
        )
    private val mail = testEntry(ids(), "Mail", mapOf(Entry.USER_NAME to FieldValue("ana@example.org")))
    private val other = testEntry(ids(), "Bank", mapOf(Entry.USER_NAME to FieldValue("bob")))
    private val binned = testEntry(ids(), "GitHub old", mapOf(Entry.USER_NAME to FieldValue("ana@example.org")))
    private val bin = testGroup(ids(), "Recycle Bin", entries = listOf(binned))
    private val work = testGroup(ids(), "Work", entries = listOf(other))
    private val vault =
        testVault(
            testGroup(ROOT_ID, VAULT_NAME, groups = listOf(work, bin), entries = listOf(github, mail)),
            VaultMeta(name = VAULT_NAME, recycleBinGroup = bin.id),
        )

    private fun account(
        issuer: String? = "GitHub",
        name: String? = "ana@example.org",
        secret: String = "12345678901234567890",
    ) = MigratedAccount(TotpConfig(secret.toByteArray(StandardCharsets.US_ASCII)), issuer, name, null)

    @Test
    fun suggestsTheEntryWithTheSameIssuerAndUserFirst() {
        assertEquals(listOf(github.id, mail.id), suggestEntries(account(), vault))
    }

    @Test
    fun ignoresCaseAndMatchesTheHostOfTheUrl() {
        val lower = account(issuer = "github", name = null)

        assertEquals(listOf(github.id), suggestEntries(lower, vault))
    }

    @Test
    fun neverOffersAnEntryOfTheRecycleBin() {
        assertFalse(binned.id in suggestEntries(account(), vault))
    }

    @Test
    fun suggestsNothingWhenNothingMatchesOrTheAccountHasNoNames() {
        assertEquals(emptyList<UUID>(), suggestEntries(account(issuer = "Zzz", name = "nobody"), vault))
        assertEquals(emptyList<UUID>(), suggestEntries(account(issuer = null, name = null), vault))
        assertEquals(emptyList<UUID>(), suggestEntries(account(issuer = " ", name = ""), vault))
    }

    @Test
    fun aDefaultTargetNeedsTheSameUserAndService() {
        assertEquals(github.id, defaultTarget(account(), vault, emptySet()))
        assertEquals(null, defaultTarget(account(name = "otra@example.org"), vault, emptySet()))
        assertEquals(null, defaultTarget(account(name = "carla"), vault, emptySet()))
        assertEquals(null, defaultTarget(account(issuer = null, name = "ana@example.org"), vault, emptySet()))
    }

    @Test
    fun aDefaultTargetSkipsEntriesAlreadyTakenOrBinned() {
        assertEquals(null, defaultTarget(account(), vault, setOf(github.id)))
        val binnedOnly =
            testVault(
                testGroup(ROOT_ID, VAULT_NAME, groups = listOf(bin)),
                VaultMeta(name = VAULT_NAME, recycleBinGroup = bin.id),
            )
        assertEquals(null, defaultTarget(account(), binnedOnly, emptySet()))
    }

    @Test
    fun sharedTargetsFindsOnlyEntriesWithMoreThanOneAddTo() {
        val items =
            listOf(
                ImportItem(account(), ImportChoice.AddTo(github.id)),
                ImportItem(account(name = "otra@example.org"), ImportChoice.AddTo(github.id)),
                ImportItem(account(name = "tercera@example.org"), ImportChoice.AddTo(mail.id)),
                ImportItem(account(name = "cuarta@example.org"), ImportChoice.Skip),
                ImportItem(account(name = "quinta@example.org"), ImportChoice.NewEntry(work.id)),
            )

        assertEquals(setOf(github.id), sharedTargets(items))
    }

    @Test
    fun aSharedTargetFailsWithoutChangingTheVault() {
        val items =
            listOf(
                ImportItem(account(), ImportChoice.AddTo(github.id)),
                ImportItem(account(name = "otra@example.org"), ImportChoice.AddTo(github.id)),
            )
        val failed = runCatching { VaultEditor().applyAuthenticatorImport(vault, items) }

        assertTrue(failed.exceptionOrNull() is IllegalArgumentException)
        assertTrue(requireNotNull(vault.root.findEntry(github.id)).history.isEmpty())
        assertEquals(null, requireNotNull(vault.root.findEntry(github.id)).totp())
    }

    @Test
    fun twoAccountsWithNewEntriesBecomeTwoEntries() {
        val items =
            listOf(
                ImportItem(account(issuer = "Acme", name = "carla"), ImportChoice.NewEntry(work.id)),
                ImportItem(account(issuer = "Acme", name = "dani"), ImportChoice.NewEntry(work.id)),
            )

        val edited = VaultEditor().applyAuthenticatorImport(vault, items)

        val added = requireNotNull(edited.root.findGroup(work.id)).entries.filter { it.id != other.id }
        assertEquals(setOf("carla", "dani"), added.map { it.userName }.toSet())
        added.forEach {
            assertNotNull(it.totp())
            assertEquals(it.userName, it.totpAccount())
        }
    }

    @Test
    fun addsTheCodeToAnExistingEntryAndKeepsItsHistory() {
        val items = listOf(ImportItem(account(), ImportChoice.AddTo(github.id)))

        val edited = VaultEditor().applyAuthenticatorImport(vault, items)

        val entry = requireNotNull(edited.root.findEntry(github.id))
        assertNotNull(entry.totp())
        assertTrue(requireNotNull(entry.fields[OTP_FIELD]).protected)
        assertEquals("GitHub", entry.title)
        assertEquals(1, entry.history.size)
    }

    @Test
    fun createsANewEntryWithTitleUserAndCode() {
        val items = listOf(ImportItem(account(issuer = "Acme", name = "carla"), ImportChoice.NewEntry(work.id)))

        val edited = VaultEditor().applyAuthenticatorImport(vault, items)

        val added = requireNotNull(edited.root.findGroup(work.id)).entries.single { it.id != other.id }
        assertEquals("Acme", added.title)
        assertEquals("carla", added.userName)
        assertNotNull(added.totp())
        assertEquals("carla", added.totpAccount())
        assertTrue(added.history.isEmpty())
    }

    @Test
    fun aNewEntryWithoutIssuerIsNamedAfterTheAccount() {
        assertEquals("carla", newEntryTitle(account(issuer = null, name = "carla")))
        assertEquals("Authenticator", newEntryTitle(account(issuer = " ", name = null)))
    }

    @Test
    fun skippedAndUnreadableAccountsChangeNothing() {
        val unreadable = MigratedAccount(null, "Old", "x", MigrationUnsupported.HOTP)
        val items =
            listOf(
                ImportItem(account(), ImportChoice.Skip),
                ImportItem(unreadable, ImportChoice.AddTo(github.id)),
                ImportItem(unreadable, ImportChoice.NewEntry(work.id)),
            )

        assertSame(vault, VaultEditor().applyAuthenticatorImport(vault, items))
    }

    @Test
    fun anUnknownEntryOrGroupFailsWithoutApplyingAnything() {
        val items = listOf(ImportItem(account(), ImportChoice.AddTo(ids())))
        val failed = runCatching { VaultEditor().applyAuthenticatorImport(vault, items) }

        assertTrue(failed.exceptionOrNull() is IllegalArgumentException)
        val noGroup = listOf(ImportItem(account(), ImportChoice.NewEntry(ids())))
        assertTrue(runCatching { VaultEditor().applyAuthenticatorImport(vault, noGroup) }.isFailure)
    }

    @Test
    fun aDifferentExistingCodeNeedsConfirmationAndTheSameOneDoesNot() {
        val imported = account()
        val withSame = requireNotNull(imported.config).let { github.withTotp(it, "ana@example.org") }
        val withOther = github.withTotp(TotpConfig("abcdefghijklmnopqrst".toByteArray()), null)

        assertFalse(replacesDifferentCode(github, imported))
        assertFalse(replacesDifferentCode(withSame, imported))
        assertTrue(replacesDifferentCode(withOther, imported))
    }
}
