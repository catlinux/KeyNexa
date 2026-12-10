@file:Suppress("TooManyFunctions", "ThrowsCount")

package io.github.catlinux.keynexa.vault

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.UUID

/**
 * One code of a [CodesSnapshot]: the entry it belongs to, what the codes screen shows and the [config] with the
 * secret. Its [toString] prints neither the secret nor the names of the entry.
 */
class CodeItem(
    val entryId: UUID,
    val title: String,
    val userName: String,
    val account: String?,
    val config: TotpConfig,
) {
    override fun toString(): String =
        "CodeItem(entryId=$entryId, title=redacted, userName=redacted, account=redacted, config=$config)"

    override fun equals(other: Any?): Boolean =
        other is CodeItem &&
            entryId == other.entryId &&
            title == other.title &&
            userName == other.userName &&
            account == other.account &&
            config == other.config

    override fun hashCode(): Int {
        var result = entryId.hashCode()
        result = HASH_MULTIPLIER * result + title.hashCode()
        result = HASH_MULTIPLIER * result + userName.hashCode()
        result = HASH_MULTIPLIER * result + (account?.hashCode() ?: 0)
        result = HASH_MULTIPLIER * result + config.hashCode()
        return result
    }
}

/**
 * The copy of a vault's two-factor codes that the codes screen reads without opening the vault (ADR-0017): for each
 * entry with a code, its id, its title and user name, the issuer and account of the code, and the TOTP settings. It
 * never holds a password, a URL, a note, a custom field, an attachment or a history item, and it is written by
 * [encode] and read back by [decode].
 *
 * The binary format, version 1, every number big-endian:
 *
 * - a version byte with `1`;
 * - [writtenAt] as an int64 with the milliseconds since the epoch;
 * - the number of items as an int32;
 * - per item: the entry id as 16 bytes (the most and then the least significant bits, each an int64); the title,
 *   the user name, the account and the issuer as text; the algorithm as one byte (0 SHA1, 1 SHA256, 2 SHA512); the
 *   digits as one byte; the period as an int32; and the secret as an int32 length followed by its bytes;
 * - and nothing after the last item.
 *
 * A text is an int32 with the length of its UTF-8 bytes followed by those bytes. A length of -1 means null, which
 * only the account and the issuer may be.
 *
 * Reading is strict and applies the same limits as writing: the version must be 1, no byte may be left over, at most
 * 1000 items, a secret of 1 to 128 bytes, texts of at most 512 characters and 2048 bytes of valid UTF-8, and the
 * digits and period ranges the TOTP reader accepts. When writing, an item that breaks a limit is left out rather
 * than truncated, and only the first 1000 items in order are written.
 */
class CodesSnapshot(
    val writtenAt: Instant,
    val items: List<CodeItem>,
) {
    /**
     * The file content for this copy, in version 1 of the format described in this class. The items that break a
     * limit are left out, and only the first 1000 items in order are written.
     */
    fun encode(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(FORMAT_VERSION)
        writeLong(out, writtenAt.toEpochMilli())
        val encodable =
            items
                .take(MAX_ITEMS)
                .mapNotNull(::encodedItemOf)
        writeInt(out, encodable.size)
        encodable.forEach { writeItem(out, it) }
        // The secrets go straight into the stream: the JVM cannot erase the internal buffer of a ByteArrayOutputStream
        // nor the copy toByteArray makes, so the returned array is the one copy the caller owns and must wipe.
        return out.toByteArray()
    }

    /** Zeroes the secret of every item, so the copy leaves nothing behind in memory. */
    fun wipe() {
        items.forEach { it.config.secret.fill(0) }
    }

    override fun toString(): String = "CodesSnapshot(writtenAt=$writtenAt, items=${items.size})"

    override fun equals(other: Any?): Boolean =
        other is CodesSnapshot && writtenAt == other.writtenAt && items == other.items

    override fun hashCode(): Int = HASH_MULTIPLIER * writtenAt.hashCode() + items.hashCode()

    companion object {
        /**
         * The copy in [bytes], or null when it is not a complete version 1 copy this code understands. Never throws:
         * a damaged copy is rejected as a whole, and the secrets read until the failure are zeroed before returning.
         */
        @Suppress("SwallowedException", "TooGenericExceptionCaught")
        fun decode(bytes: ByteArray): CodesSnapshot? {
            val items = mutableListOf<CodeItem>()
            return try {
                readSnapshot(bytes, items)
            } catch (failure: RuntimeException) {
                items.forEach { it.config.secret.fill(0) }
                null
            }
        }
    }
}

/**
 * The copy of this vault's two-factor codes at [now]: one item per entry whose code [Entry.totp] can read, leaving
 * out the recycle bin and its subgroups. The codes the user put in an order ([codesOrder]) come first, in that
 * order, and the rest follow sorted by title without regard to case; an id in the order that names no code is
 * ignored.
 */
fun Vault.codesSnapshot(now: Instant): CodesSnapshot {
    val bin = meta.recycleBinGroup
    val entries = mutableListOf<Entry>()

    fun walk(group: Group) {
        if (group.id == bin) return
        entries += group.entries
        group.groups.forEach(::walk)
    }
    walk(root)

    val rank = codesOrder().withIndex().associate { (index, id) -> id to index }
    val items =
        entries
            .mapNotNull(::codeItemOf)
            .sortedWith(
                compareBy<CodeItem> { rank[it.entryId] ?: rank.size }
                    .thenBy(String.CASE_INSENSITIVE_ORDER, CodeItem::title),
            )
    return CodesSnapshot(now, items)
}

/** The item of [entry], or null when it has no code this code can read. */
private fun codeItemOf(entry: Entry): CodeItem? =
    entry.totp()?.let { config -> CodeItem(entry.id, entry.title, entry.userName, entry.totpAccount(), config) }

/** An item with its texts already in UTF-8, which is what [CodesSnapshot.encode] writes. */
private class EncodedItem(
    val entryId: UUID,
    val title: ByteArray,
    val userName: ByteArray,
    val account: ByteArray?,
    val issuer: ByteArray?,
    val config: TotpConfig,
)

/** [item] with its texts in UTF-8, or null when the item breaks one of the limits and so cannot be written. */
@Suppress("ReturnCount")
private fun encodedItemOf(item: CodeItem): EncodedItem? {
    val config = item.config
    if (config.secret.size !in MIN_SECRET_BYTES..MAX_SECRET_BYTES) return null
    if (config.digits !in MIN_DIGITS..MAX_DIGITS || config.period <= 0) return null
    val account = if (item.account == null) null else encodeText(item.account) ?: return null
    val issuer = if (config.issuer == null) null else encodeText(config.issuer) ?: return null
    return EncodedItem(
        item.entryId,
        encodeText(item.title) ?: return null,
        encodeText(item.userName) ?: return null,
        account,
        issuer,
        config,
    )
}

private fun writeItem(
    out: ByteArrayOutputStream,
    item: EncodedItem,
) {
    writeLong(out, item.entryId.mostSignificantBits)
    writeLong(out, item.entryId.leastSignificantBits)
    writeText(out, item.title)
    writeText(out, item.userName)
    writeNullableText(out, item.account)
    writeNullableText(out, item.issuer)
    out.write(algorithmCodeOf(item.config.algorithm))
    out.write(item.config.digits)
    writeInt(out, item.config.period)
    writeInt(out, item.config.secret.size)
    out.write(item.config.secret)
}

private fun writeText(
    out: ByteArrayOutputStream,
    text: ByteArray,
) {
    writeInt(out, text.size)
    out.write(text)
}

private fun writeNullableText(
    out: ByteArrayOutputStream,
    text: ByteArray?,
) {
    if (text == null) {
        writeInt(out, NULL_LENGTH)
    } else {
        writeText(out, text)
    }
}

private fun writeInt(
    out: ByteArrayOutputStream,
    value: Int,
) {
    out.write(value ushr SHIFT_24)
    out.write(value ushr SHIFT_16)
    out.write(value ushr SHIFT_8)
    out.write(value)
}

private fun writeLong(
    out: ByteArrayOutputStream,
    value: Long,
) {
    out.write((value ushr SHIFT_56).toInt())
    out.write((value ushr SHIFT_48).toInt())
    out.write((value ushr SHIFT_40).toInt())
    out.write((value ushr SHIFT_32).toInt())
    out.write((value ushr SHIFT_24).toInt())
    out.write((value ushr SHIFT_16).toInt())
    out.write((value ushr SHIFT_8).toInt())
    out.write(value.toInt())
}

/** The UTF-8 bytes of [text], or null when it is longer than a text may be or is not valid Unicode to begin with. */
@Suppress("SwallowedException")
private fun encodeText(text: String): ByteArray? {
    if (text.length > MAX_TEXT_CHARACTERS) return null
    val encoded =
        try {
            StandardCharsets.UTF_8
                .newEncoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .encode(CharBuffer.wrap(text))
        } catch (failure: CharacterCodingException) {
            return null
        }
    if (encoded.remaining() > MAX_TEXT_BYTES) return null
    val bytes = ByteArray(encoded.remaining())
    encoded.get(bytes)
    return bytes
}

private fun algorithmCodeOf(algorithm: TotpAlgorithm): Int =
    when (algorithm) {
        TotpAlgorithm.SHA1 -> ALGORITHM_SHA1
        TotpAlgorithm.SHA256 -> ALGORITHM_SHA256
        TotpAlgorithm.SHA512 -> ALGORITHM_SHA512
    }

private fun algorithmOf(code: Int): TotpAlgorithm =
    when (code) {
        ALGORITHM_SHA1 -> TotpAlgorithm.SHA1
        ALGORITHM_SHA256 -> TotpAlgorithm.SHA256
        ALGORITHM_SHA512 -> TotpAlgorithm.SHA512
        else -> throw MalformedSnapshot()
    }

/** Reads a whole copy into [items]; the secrets read before a failure stay there for [CodesSnapshot.decode]. */
private fun readSnapshot(
    bytes: ByteArray,
    items: MutableList<CodeItem>,
): CodesSnapshot {
    val reader = SnapshotReader(bytes)
    if (reader.readByte() != FORMAT_VERSION) throw MalformedSnapshot()
    val writtenAt = Instant.ofEpochMilli(reader.readLong())
    val count = reader.readInt()
    if (count !in 0..MAX_ITEMS) throw MalformedSnapshot()
    repeat(count) { items += readItem(reader) }
    if (reader.remaining != 0) throw MalformedSnapshot()
    return CodesSnapshot(writtenAt, items)
}

private fun readItem(reader: SnapshotReader): CodeItem {
    val entryId = reader.readUuid()
    val title = requireNotNull(reader.readText(nullable = false))
    val userName = requireNotNull(reader.readText(nullable = false))
    val account = reader.readText(nullable = true)
    val issuer = reader.readText(nullable = true)
    val algorithm = algorithmOf(reader.readByte())
    val digits = reader.readByte()
    if (digits !in MIN_DIGITS..MAX_DIGITS) throw MalformedSnapshot()
    val period = reader.readInt()
    if (period <= 0) throw MalformedSnapshot()
    val secret = reader.readSecret()
    return CodeItem(entryId, title, userName, account, TotpConfig(secret, algorithm, digits, period, issuer))
}

/**
 * Unwinds a damaged copy without a stack trace, so hostile input stays cheap to reject; [CodesSnapshot.decode] turns
 * it into null.
 */
private class MalformedSnapshot : RuntimeException() {
    override fun fillInStackTrace(): Throwable = this
}

/** A cursor over [bytes] that never reads past the end and rejects every length it cannot honour. */
private class SnapshotReader(
    private val bytes: ByteArray,
) {
    private var position = 0

    val remaining: Int get() = bytes.size - position

    fun readByte(): Int {
        if (remaining < BYTE_BYTES) throw MalformedSnapshot()
        return bytes[position++].toInt() and BYTE_MASK
    }

    fun readInt(): Int {
        var value = 0
        repeat(INT_BYTES) { value = (value shl BYTE_BITS) or readByte() }
        return value
    }

    fun readLong(): Long {
        var value = 0L
        repeat(LONG_BYTES) { value = (value shl BYTE_BITS) or readByte().toLong() }
        return value
    }

    fun readUuid(): UUID = UUID(readLong(), readLong())

    /** The text of the next field, null when its length is -1 and [nullable], or a rejection of the whole copy. */
    fun readText(nullable: Boolean): String? {
        val length = readInt()
        if (length == NULL_LENGTH) {
            if (!nullable) throw MalformedSnapshot()
            return null
        }
        if (length < 0 || length > MAX_TEXT_BYTES || length > remaining) throw MalformedSnapshot()
        val text = decodeText(bytes, position, length)
        position += length
        if (text.length > MAX_TEXT_CHARACTERS) throw MalformedSnapshot()
        return text
    }

    fun readSecret(): ByteArray {
        val length = readInt()
        if (length !in MIN_SECRET_BYTES..MAX_SECRET_BYTES) throw MalformedSnapshot()
        if (length > remaining) throw MalformedSnapshot()
        val start = position
        position += length
        return bytes.copyOfRange(start, position)
    }
}

@Suppress("SwallowedException")
private fun decodeText(
    bytes: ByteArray,
    start: Int,
    length: Int,
): String =
    try {
        StandardCharsets.UTF_8
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes, start, length))
            .toString()
    } catch (failure: CharacterCodingException) {
        throw MalformedSnapshot()
    }

private const val FORMAT_VERSION = 1
private const val NULL_LENGTH = -1
private const val MAX_ITEMS = 1000
private const val MIN_SECRET_BYTES = 1
private const val MAX_SECRET_BYTES = 128
private const val MAX_TEXT_CHARACTERS = 512
private const val MAX_TEXT_BYTES = 2048
private const val BYTE_MASK = 0xFF
private const val BYTE_BITS = 8
private const val BYTE_BYTES = 1
private const val INT_BYTES = 4
private const val LONG_BYTES = 8
private const val SHIFT_56 = 56
private const val SHIFT_48 = 48
private const val SHIFT_40 = 40
private const val SHIFT_32 = 32
private const val SHIFT_24 = 24
private const val SHIFT_16 = 16
private const val SHIFT_8 = 8
private const val HASH_MULTIPLIER = 31
private const val ALGORITHM_SHA1 = 0
private const val ALGORITHM_SHA256 = 1
private const val ALGORITHM_SHA512 = 2
