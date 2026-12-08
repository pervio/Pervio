package app.pervio.core.events

import java.io.ByteArrayOutputStream

/**
 * Turns the bytes a command sends, in whatever pieces the network delivers
 * them, into whole lines of text. The cut is made on the newline byte and each
 * line is decoded on its own, so a character split across two pieces (three
 * bytes of a Chinese character, four of an emoji) is still whole when its line
 * is read.
 */
class LineAssembler {
    private val buffer = ByteArrayOutputStream()

    /** The lines completed by these bytes. What follows the last newline waits for more. */
    fun feed(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size): List<String> {
        var lines: MutableList<String>? = null
        var start = offset
        val end = offset + length
        for (i in offset until end) {
            if (bytes[i] != NEWLINE) continue
            buffer.write(bytes, start, i - start)
            (lines ?: mutableListOf<String>().also { lines = it }) += buffer.toString(Charsets.UTF_8)
            buffer.reset()
            start = i + 1
        }
        if (start < end) buffer.write(bytes, start, end - start)
        return lines ?: emptyList()
    }

    /** What was left when the command ended without a final newline. */
    fun flush(): List<String> {
        if (buffer.size() == 0) return emptyList()
        val rest = buffer.toString(Charsets.UTF_8)
        buffer.reset()
        return listOf(rest)
    }

    private companion object {
        const val NEWLINE: Byte = 0x0A
    }
}
