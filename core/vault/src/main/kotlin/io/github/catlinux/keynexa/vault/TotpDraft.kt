package io.github.catlinux.keynexa.vault

/**
 * A two-factor code being edited: its configuration and the account it belongs to. The secret lives in [config] only
 * while an editor is open, and [wipe] zeroes it when the editor goes away. Nothing here prints the secret or the
 * account.
 */
class TotpDraft(
    val config: TotpConfig,
    val account: String?,
) {
    fun wipe() {
        config.secret.fill(0)
    }

    override fun equals(other: Any?): Boolean = other is TotpDraft && config == other.config && account == other.account

    override fun hashCode(): Int = 31 * config.hashCode() + (account?.hashCode() ?: 0)

    override fun toString(): String = "TotpDraft(config=$config, account=redacted)"
}

/** This entry with the code of [draft], or without any code when it is null. */
fun Entry.withTotpDraft(draft: TotpDraft?): Entry =
    if (draft == null) withoutTotp() else withTotp(draft.config, draft.account)
