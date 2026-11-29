package com.ytstyle.bili.data.extcache

import android.os.ParcelFileDescriptor
import com.ytstyle.bili.data.log.AppLog
import java.io.File

import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile

/**
 * Works around a Media3 1.5.1 crash on HEVC tracks whose `hvcC` carries a
 * prefix SEI NAL unit.
 *
 * ## The bug
 *
 * `HevcConfig.parseImpl` (Media3 1.5.1 through at least 1.8.0) reads a
 * `PREFIX_SEI` NAL from `hvcC` and then does:
 *
 * ```java
 * seiData.leftViewId == currentVpsData.layerInfos.get(0).viewId
 * ```
 *
 * For a **single-layer** HEVC stream `vps_max_layers_minus1 == 0`, and
 * `parseH265VpsNalUnitPayload` returns an empty `layerInfos`, so `.get(0)`
 * throws `IndexOutOfBoundsException: index (0) must be less than size (0)`.
 * Most HEVC tracks ship only VPS/SPS/PPS in `hvcC`, which is why the bug is
 * invisible until a file like this one arrives with a 95-byte prefix SEI
 * (3D reference display info) glued into the configuration record.
 *
 * ## The workaround
 *
 * Rewrite the NAL-array descriptor for that SEI inside `hvcC` from
 * `nal_unit_type = 39` to `40` (`SUFFIX_SEI`). The descriptor is the single
 * byte before the array's NAL list; `HevcConfig` reads its type from there, so
 * changing only the NAL's own header byte does nothing. The bytes are the same
 * length, every box size stays correct, VPS/SPS/PPS are untouched, and SEI is
 * not needed for decoding — Media3 simply no longer takes the 3D branch. The
 * patch is applied to the bytes on their way to the extractor, so the official
 * client's cache file is never modified.
 */
object HevcSeiFix {

    /** One byte to substitute at an absolute file offset. */
    data class BytePatch(val offset: Long, val value: Byte)

    /** Enough to hold `moov` for the caches this app plays; hvcC is ~550 B in. */
    private const val HEAD_BYTES = 128 * 1024

    private const val PREFIX_SEI = 39
    private const val SUFFIX_SEI = 40

    /** `hvcC` payload: 22 fixed bytes, then the number of NAL arrays. */
    private const val CONFIG_FIXED_BYTES = 22

    /** Reads the head of a local file and applies the patch in place. */
    fun patchLocalFile(file: File): Int {
        val patches = runCatching { patchesForFile(file) }.getOrDefault(emptyList())
        if (patches.isEmpty()) return 0
        return runCatching {
            RandomAccessFile(file, "rw").use { raf ->
                var applied = 0
                for (patch in patches) {
                    if (patch.offset >= raf.length()) continue
                    raf.seek(patch.offset)
                    val current = raf.read()
                    if (current < 0 || current.toByte() == patch.value) continue
                    raf.seek(patch.offset)
                    raf.write(patch.value.toInt() and 0xFF)
                    applied++
                }
                applied
            }
        }.getOrElse {
            AppLog.w("download", "hvcC patch failed: ${it.javaClass.simpleName}")
            0
        }
    }

    fun patchesForFile(file: File): List<BytePatch> =
        file.inputStream().use(::readHead).let(::patchesFromHead)

    /**
     * Reads the head through the Shizuku service.
     *
     * IO failures propagate: the caller is already on the path that reports
     * "cannot read this cache", and swallowing them here would hide the real
     * reason behind a later, vaguer extractor error.
     */
    fun patchesForService(service: IExtCacheService, path: String): List<BytePatch> {
        val descriptor: ParcelFileDescriptor = service.openAt(path, 0)
        // AutoCloseInputStream closes the descriptor as well; closing the
        // ParcelFileDescriptor again in a `use` block would be harmless, but
        // one owner is easier to reason about.
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { stream ->
            patchesFromHead(readHead(stream))
        }
    }

    /**
     * Parses the first `hvcC` box in [head] and returns the NAL-header patches.
     *
     * Fully defensive: a missing, truncated or nonsensical box yields an empty
     * list, which means "play it as-is" rather than corrupting the stream.
     */
    fun patchesFromHead(head: ByteArray): List<BytePatch> {
        val typeIndex = indexOfHvcC(head)
        if (typeIndex < 4) return emptyList()

        val boxStart = typeIndex - 4
        val boxSize = readU32(head, boxStart)
        if (boxSize < 8 + CONFIG_FIXED_BYTES + 1) return emptyList()
        val boxEnd = boxStart.toLong() + boxSize
        if (boxEnd > head.size.toLong()) return emptyList()

        val payload = typeIndex + 4
        val arrayCount = head[payload + CONFIG_FIXED_BYTES].toInt() and 0xFF
        if (arrayCount <= 0 || arrayCount > 32) return emptyList()

        val patches = ArrayList<BytePatch>(2)
        var position = payload + CONFIG_FIXED_BYTES + 1
        repeat(arrayCount) {
            if (position + 3L > boxEnd) return emptyList()
            val arrayHeader = head[position].toInt() and 0xFF
            val nalType = arrayHeader and 0x3F
            val nalCount = readU16(head, position + 1)
            if (nalType == PREFIX_SEI) {
                // The byte that matters is the *array* header, not the NAL
                // header inside it: HevcConfig reads it as
                // `completeness(1) | reserved(1) | nal_unit_type(6)` and picks
                // the parse branch from that. Flipping only the NAL header
                // leaves the crash in place.
                patches += BytePatch(
                    position.toLong(),
                    ((arrayHeader and 0xC0) or SUFFIX_SEI).toByte(),
                )
            }
            position += 3
            repeat(nalCount) {
                if (position + 2L > boxEnd) return emptyList()
                val nalLength = readU16(head, position)
                position += 2
                if (nalLength < 2 || position + nalLength.toLong() > boxEnd) return emptyList()
                position += nalLength
            }
        }
        return patches
    }

    /** First `hvcC` type field in [head], or -1. */
    private fun indexOfHvcC(head: ByteArray): Int {
        val limit = head.size - 4
        var i = 4
        while (i <= limit) {
            if (head[i] == 'h'.code.toByte() &&
                head[i + 1] == 'v'.code.toByte() &&
                head[i + 2] == 'c'.code.toByte() &&
                head[i + 3] == 'C'.code.toByte()
            ) {
                return i
            }
            i++
        }
        return -1
    }

    private fun readHead(stream: InputStream): ByteArray {
        val buffer = ByteArray(HEAD_BYTES)
        var total = 0
        while (total < buffer.size) {
            val read = stream.read(buffer, total, buffer.size - total)
            if (read <= 0) break
            total += read
        }
        return if (total == buffer.size) buffer else buffer.copyOf(total)
    }

    private fun readU32(bytes: ByteArray, offset: Int): Long {
        if (offset < 0 || offset + 4 > bytes.size) throw IOException("truncated u32")
        return ((bytes[offset].toLong() and 0xFF) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 8) or
            (bytes[offset + 3].toLong() and 0xFF)
    }

    private fun readU16(bytes: ByteArray, offset: Int): Int {
        if (offset < 0 || offset + 2 > bytes.size) return 0
        return ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
    }
}
