package io.github.catlinux.keynexa.vault

import java.util.Locale
import java.util.UUID

/** Most entries offered as a suggestion for one account. */
private const val MAX_SUGGESTIONS = 3

private const val USER_NAME_POINTS = 2
private const val TITLE_POINTS = 2
private const val HOST_POINTS = 1

/**
 * The entries of [vault] that probably belong to [account] of an authenticator export, best first, at most three.
 *
 * It only suggests: the user decides. An entry scores when its user name equals the account, when its title and the
 * issuer contain one another, and when the issuer appears in the host of its URL; the case does not matter. Entries in
 * the recycle bin are never offered.
 */
fun suggestEntries(
    account: MigratedAccount,
    vault: Vault,
): List<UUID> {
    val issuer = account.issuer?.let(::folded)?.takeIf { it.isNotEmpty() }
    val name = account.account?.let(::folded)?.takeIf { it.isNotEmpty() }
    if (issuer == null && name == null) return emptyList()
    return candidateEntries(vault)
        .map { it to scoreOf(it, issuer, name) }
        .filter { (_, points) -> points > 0 }
        .sortedByDescending { (_, points) -> points }
        .take(MAX_SUGGESTIONS)
        .map { (entry, _) -> entry.id }
}

/**
 * The entry of [vault] that [account] belongs to without a doubt, or null when no entry matches for sure.
 *
 * An entry qualifies only when its user name equals the account and its title or the host of its URL matches the
 * issuer, so two accounts of the same service do not fall into the same entry. Entries of [taken], already chosen
 * for another account of the same export, and entries in the recycle bin are never returned. The entry with the most
 * points wins, and on a tie the first one in tree order.
 */
fun defaultTarget(
    account: MigratedAccount,
    vault: Vault,
    taken: Set<UUID>,
): UUID? {
    val issuer = account.issuer?.let(::folded)?.takeIf { it.isNotEmpty() } ?: return null
    val name = account.account?.let(::folded)?.takeIf { it.isNotEmpty() } ?: return null
    return candidateEntries(vault)
        .filter { it.id !in taken }
        .map { it to scoreOf(it, issuer, name) }
        .filter { (entry, points) -> folded(entry.userName) == name && points > USER_NAME_POINTS }
        .sortedByDescending { (_, points) -> points }
        .firstOrNull()
        ?.first
        ?.id
}

private fun scoreOf(
    entry: Entry,
    issuer: String?,
    name: String?,
): Int {
    var points = 0
    if (name != null && folded(entry.userName) == name) points += USER_NAME_POINTS
    if (issuer != null) {
        val title = folded(entry.title)
        if (title.isNotEmpty() && (title.contains(issuer) || issuer.contains(title))) points += TITLE_POINTS
        if (hostOf(entry.url).contains(issuer)) points += HOST_POINTS
    }
    return points
}

private fun candidateEntries(vault: Vault): List<Entry> {
    val bin = vault.meta.recycleBinGroup
    val found = mutableListOf<Entry>()

    fun walk(group: Group) {
        if (group.id == bin) return
        found += group.entries
        group.groups.forEach(::walk)
    }
    walk(vault.root)
    return found
}

private fun folded(text: String): String = text.trim().lowercase(Locale.ROOT)

/** The part of a URL between the scheme and the first path, query or port separator, in lower case. */
private fun hostOf(url: String): String {
    val withoutScheme = url.substringAfter("://", url)
    return folded(withoutScheme.takeWhile { it != '/' && it != '?' && it != '#' && it != ':' })
}
