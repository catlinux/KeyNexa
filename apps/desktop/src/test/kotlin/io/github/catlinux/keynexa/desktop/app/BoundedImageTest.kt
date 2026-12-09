package io.github.catlinux.keynexa.desktop.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.CRC32
import javax.imageio.ImageIO

/** The picture reader behind "Open image…": the size is checked before any pixel is decoded. */
class BoundedImageTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun readsAPictureWithinTheLimit() {
        val file = folder.newFile("small.png")
        ImageIO.write(BufferedImage(32, 16, BufferedImage.TYPE_INT_RGB), "png", file)

        val image = readBoundedImage(file)

        assertNotNull(image)
        assertEquals(32, image!!.width)
        assertEquals(16, image.height)
    }

    @Test
    fun refusesAHeaderThatDeclaresAHugePicture() {
        // A few dozen bytes that announce 100000 x 100000 pixels: decoding them would ask for about 40 GB.
        val file = folder.newFile("bomb.png")
        file.writeBytes(pngHeaderOnly(width = 100_000, height = 100_000))

        assertNull(readBoundedImage(file))
    }

    @Test
    fun refusesAFileThatIsNotAPicture() {
        val file = folder.newFile("notes.txt")
        file.writeText("not a picture")

        assertNull(readBoundedImage(file))
    }

    /** The PNG signature and a valid IHDR chunk, with no pixel data after it. */
    private fun pngHeaderOnly(
        width: Int,
        height: Int,
    ): ByteArray {
        val ihdr = ByteArrayOutputStream()
        DataOutputStream(ihdr).apply {
            writeInt(width)
            writeInt(height)
            writeByte(8) // bit depth
            writeByte(2) // colour type: truecolour
            writeByte(0) // compression
            writeByte(0) // filter
            writeByte(0) // interlace
        }
        val type = "IHDR".toByteArray(Charsets.US_ASCII)
        val crc =
            CRC32().apply {
                update(type)
                update(ihdr.toByteArray())
            }
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))
            writeInt(ihdr.size())
            write(type)
            write(ihdr.toByteArray())
            writeInt(crc.value.toInt())
        }
        return out.toByteArray()
    }
}
