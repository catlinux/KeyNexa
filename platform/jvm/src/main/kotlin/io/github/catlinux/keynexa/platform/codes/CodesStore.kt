package io.github.catlinux.keynexa.platform.codes

import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The private files of a vault's codes copy (ADR-0017), in a directory excluded from backup: `<alias>.codes` holds
 * the encrypted copy, `<alias>.on` marks the option as on and `<alias>.codes.tmp` is the file being written. Only
 * the ciphertext ever reaches the disk.
 */
@Suppress("TooManyFunctions")
class CodesStore(
    private val dir: File,
) {
    fun enabled(alias: String): Boolean = marker(alias).isFile

    fun setEnabled(
        alias: String,
        on: Boolean,
    ) {
        if (!on) {
            marker(alias).delete()
            return
        }
        dir.mkdirs()
        marker(alias).writeText(MARKER_CONTENT)
    }

    /** Writes [content] in a temporary file and renames it over the copy, so a failure keeps the previous one. */
    fun write(
        alias: String,
        content: ByteArray,
    ) {
        dir.mkdirs()
        val temp = temp(alias)
        try {
            temp.writeBytes(content)
            moveAtomically(temp, copy(alias))
        } catch (failure: IOException) {
            temp.delete()
            throw failure
        }
    }

    /** The encrypted copy, or null when there is none. */
    fun read(alias: String): ByteArray? = copy(alias).takeIf { it.isFile }?.readBytes()

    /** True when the encrypted copy is on disk; the mark of the option may still say otherwise. */
    fun hasCopy(alias: String): Boolean = copy(alias).isFile

    /** Deletes the copy and any temporary file, keeping the mark of the option. */
    fun deleteCopy(alias: String) {
        copy(alias).delete()
        temp(alias).delete()
    }

    /** Deletes the copy, the temporary file and the mark: nothing of the codes stays. */
    fun delete(alias: String) {
        deleteCopy(alias)
        marker(alias).delete()
    }

    @Suppress("SwallowedException")
    private fun moveAtomically(
        source: File,
        target: File,
    ) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (unsupported: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun copy(alias: String): File = File(dir, alias + COPY_SUFFIX)

    private fun temp(alias: String): File = File(dir, alias + TEMP_SUFFIX)

    private fun marker(alias: String): File = File(dir, alias + MARK_SUFFIX)

    private companion object {
        const val COPY_SUFFIX = ".codes"
        const val TEMP_SUFFIX = ".codes.tmp"
        const val MARK_SUFFIX = ".on"
        const val MARKER_CONTENT = "1"
    }
}
