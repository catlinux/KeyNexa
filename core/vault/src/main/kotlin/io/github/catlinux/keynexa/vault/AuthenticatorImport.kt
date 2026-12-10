package io.github.catlinux.keynexa.vault

import java.util.UUID

/** What to do with one account of an authenticator export. */
sealed interface ImportChoice {
    /** Leave the account out. */
    data object Skip : ImportChoice

    /** Put its code in the existing entry [entryId], replacing the code that entry has. */
    data class AddTo(
        val entryId: UUID,
    ) : ImportChoice

    /** Create an entry for it in the group [groupId]. */
    data class NewEntry(
        val groupId: UUID,
    ) : ImportChoice
}

/** An account of an export together with the choice made for it. */
class ImportItem(
    val account: MigratedAccount,
    val choice: ImportChoice,
)

/** True when [entry] already has a code that is not the one in [account], so replacing it needs a confirmation. */
fun replacesDifferentCode(
    entry: Entry,
    account: MigratedAccount,
): Boolean {
    val current = entry.totp() ?: return false
    return account.config?.let { current != it } ?: false
}

/** The title of the entry created for [account]: its issuer, else its account name, else a generic one. */
fun newEntryTitle(account: MigratedAccount): String =
    account.issuer?.takeIf { it.isNotBlank() } ?: account.account?.takeIf { it.isNotBlank() } ?: DEFAULT_TITLE

private const val DEFAULT_TITLE = "Authenticator"

/** The entry ids that more than one item with [ImportChoice.AddTo] targets, ignoring accounts without configuration. */
fun sharedTargets(items: List<ImportItem>): Set<UUID> {
    val targets =
        items
            .filter { it.account.config != null }
            .mapNotNull { (it.choice as? ImportChoice.AddTo)?.entryId }
    return targets
        .groupingBy { it }
        .eachCount()
        .filterValues { it > 1 }
        .keys
}

/**
 * [vault] with every item of [items] applied, as one new vault.
 *
 * Skipped accounts and accounts the app cannot read (no configuration) are ignored. An existing entry gets the code
 * through [withTotp] and is edited through [VaultEditor.editEntry], so it keeps its history; a new entry is created
 * with its title, its user name and the code already in place. An unknown entry or group, or more than one item
 * aimed at the same existing entry (see [sharedTargets]), fails with [IllegalArgumentException] and nothing is
 * applied.
 */
fun VaultEditor.applyAuthenticatorImport(
    vault: Vault,
    items: List<ImportItem>,
): Vault {
    require(sharedTargets(items).isEmpty()) { "More than one account targets the same entry" }
    var result = vault
    for (item in items) {
        val config = item.account.config ?: continue
        when (val choice = item.choice) {
            ImportChoice.Skip -> Unit
            is ImportChoice.AddTo ->
                result = editEntry(result, choice.entryId) { it.withTotp(config, item.account.account) }
            is ImportChoice.NewEntry -> result = addEntry(result, choice.groupId, newEntryFields(item.account, config))
        }
    }
    return result
}

private fun newEntryFields(
    account: MigratedAccount,
    config: TotpConfig,
): Map<String, FieldValue> {
    val base = mutableMapOf(Entry.TITLE to FieldValue(newEntryTitle(account)))
    account.account?.takeIf { it.isNotBlank() }?.let { base[Entry.USER_NAME] = FieldValue(it) }
    val entry = Entry(id = UUID(0, 0), fields = base).withTotp(config, account.account)
    return entry.fields
}
