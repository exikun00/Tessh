package com.exikun00.tessh.core.network.viewer

import android.graphics.BitmapFactory
import com.exikun00.tessh.domain.model.ViewerFrameBuffer
import java.io.IOException

/**
 * Decodes JPEG payloads (from `SPICE_IMAGE_TYPE_JPEG`, `JPEG_ALPHA`, and `MJPEG` streams)
 * into ARGB_8888 pixels. Injectable so JVM unit tests can substitute a pure-JVM fake/stub.
 */
fun interface SpiceJpegDecoder {
    fun decodeJpeg(jpegBytes: ByteArray, expectedWidth: Int, expectedHeight: Int): IntArray?
}

object AndroidSpiceJpegDecoder : SpiceJpegDecoder {
    override fun decodeJpeg(
        jpegBytes: ByteArray,
        expectedWidth: Int,
        expectedHeight: Int
    ): IntArray? {
        val bitmap = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size) ?: return null
        return try {
            val outW = expectedWidth.coerceAtLeast(1)
            val outH = expectedHeight.coerceAtLeast(1)
            val copyW = minOf(bitmap.width, outW)
            val copyH = minOf(bitmap.height, outH)
            val pixels = IntArray(outW * outH)
            bitmap.getPixels(pixels, 0, outW, 0, 0, copyW, copyH)
            pixels
        } finally {
            bitmap.recycle()
        }
    }
}

class SpiceSurface(
    val id: Int,
    val width: Int,
    val height: Int,
    val format: Int,
    val isPrimary: Boolean,
    val pixels: IntArray = IntArray(width * height) { OPAQUE_BLACK }
) {
    companion object {
        const val OPAQUE_BLACK = 0xFF000000.toInt()
    }
}

data class SpiceDecodedImage(
    val width: Int,
    val height: Int,
    val pixels: IntArray,
    val hasAlpha: Boolean = false
)

data class SpiceVideoStream(
    val id: Int,
    val surfaceId: Int,
    val codecType: Int,
    val width: Int,
    val height: Int,
    val dest: SpiceRect,
    val topDown: Boolean,
    val clipRects: List<SpiceRect>? = null
)

/**
 * SPICE Display Channel canvas managing:
 * - Primary (`id == 0`) and offscreen ARGB surfaces
 * - Bounded LRU pixmap cache (`CACHE_ME` / `FROM_CACHE` / `INVAL_LIST` / `INVAL_ALL_PIXMAPS`)
 * - Palette cache (`PAL_CACHE_ME` / `PAL_FROM_CACHE`)
 * - Active MJPEG video streams (`STREAM_CREATE` / `STREAM_DATA` / `STREAM_DATA_SIZED` / `STREAM_DESTROY`)
 * - Drawing operations with safe bounds & clip-rect clipping:
 *   `SURFACE_CREATE`, `SURFACE_DESTROY`, `DRAW_FILL`, `DRAW_COPY`, `DRAW_OPAQUE`, `DRAW_ALPHA_BLEND`,
 *   `DRAW_BLACKNESS`, `DRAW_WHITENESS`, `DRAW_INVERS`, and `COPY_BITS`.
 */
class SpiceCanvas(
    private val jpegDecoder: SpiceJpegDecoder = AndroidSpiceJpegDecoder,
    private val maxCachedImages: Int = DEFAULT_IMAGE_CACHE_LIMIT,
    private val maxCachePixels: Long = DEFAULT_IMAGE_CACHE_MAX_PIXELS
) {
    private val surfaces = HashMap<Int, SpiceSurface>()
    private var cachedPixelsTotal: Long = 0L
    private val imageCache = LinkedHashMap<Long, SpiceDecodedImage>(128, 0.75f, true)
    private val paletteCache = HashMap<Long, IntArray>()
    private val streams = HashMap<Int, SpiceVideoStream>()
    private var frameSequence: Long = 0L

    // 3-slot reusable pixel ring buffer to eliminate 8.3 MB per-frame heap allocations & GC pauses
    private var snapshotRing: Array<IntArray?> = arrayOfNulls(SNAPSHOT_RING_SIZE)
    private var snapshotRingWidth: Int = 0
    private var snapshotRingHeight: Int = 0
    private var snapshotRingIndex: Int = 0

    // Accumulated dirty bounding box on primary surface since last snapshotPrimary()
    private var hasDirtyRect: Boolean = false
    private var dirtyLeft: Int = 0
    private var dirtyTop: Int = 0
    private var dirtyRight: Int = 0
    private var dirtyBottom: Int = 0

    fun primarySurface(): SpiceSurface? = surfaces[PRIMARY_SURFACE_ID]

    fun getSurface(surfaceId: Int): SpiceSurface? = surfaces[surfaceId]

    fun getCachedImage(id: Long): SpiceDecodedImage? = imageCache[id]

    fun snapshotPrimary(forceFullDirty: Boolean = false): ViewerFrameBuffer? {
        val primary = surfaces[PRIMARY_SURFACE_ID] ?: return null
        val w = primary.width
        val h = primary.height
        val pixelCount = w * h
        if (snapshotRingWidth != w || snapshotRingHeight != h) {
            snapshotRing = arrayOfNulls(SNAPSHOT_RING_SIZE)
            snapshotRingWidth = w
            snapshotRingHeight = h
            snapshotRingIndex = 0
        }
        val slot = snapshotRingIndex
        snapshotRingIndex = (snapshotRingIndex + 1) % SNAPSHOT_RING_SIZE
        val destPixels = snapshotRing[slot]?.takeIf { it.size == pixelCount }
            ?: IntArray(pixelCount).also { snapshotRing[slot] = it }

        System.arraycopy(primary.pixels, 0, destPixels, 0, pixelCount)
        frameSequence++

        val outLeft: Int
        val outTop: Int
        val outRight: Int
        val outBottom: Int
        if (!forceFullDirty && hasDirtyRect) {
            outLeft = dirtyLeft.coerceIn(0, w)
            outTop = dirtyTop.coerceIn(0, h)
            outRight = dirtyRight.coerceIn(outLeft, w)
            outBottom = dirtyBottom.coerceIn(outTop, h)
        } else {
            outLeft = 0
            outTop = 0
            outRight = w
            outBottom = h
        }
        hasDirtyRect = false

        return ViewerFrameBuffer(
            width = w,
            height = h,
            pixels = destPixels,
            sequence = frameSequence,
            dirtyLeft = outLeft,
            dirtyTop = outTop,
            dirtyRight = outRight,
            dirtyBottom = outBottom
        )
    }

    private fun markPrimaryDirty(left: Int, top: Int, right: Int, bottom: Int, surfaceW: Int, surfaceH: Int) {
        val l = left.coerceIn(0, surfaceW)
        val t = top.coerceIn(0, surfaceH)
        val r = right.coerceIn(0, surfaceW)
        val b = bottom.coerceIn(0, surfaceH)
        if (r <= l || b <= t) return
        if (!hasDirtyRect) {
            dirtyLeft = l
            dirtyTop = t
            dirtyRight = r
            dirtyBottom = b
            hasDirtyRect = true
        } else {
            if (l < dirtyLeft) dirtyLeft = l
            if (t < dirtyTop) dirtyTop = t
            if (r > dirtyRight) dirtyRight = r
            if (b > dirtyBottom) dirtyBottom = b
        }
    }

    private fun putCachedImage(id: Long, image: SpiceDecodedImage) {
        val removed = imageCache.remove(id)
        if (removed != null) {
            cachedPixelsTotal = (cachedPixelsTotal - removed.pixels.size.toLong()).coerceAtLeast(0L)
        }
        val imgPixels = image.pixels.size.toLong()
        if (imgPixels > maxCachePixels) return
        imageCache[id] = image
        cachedPixelsTotal += imgPixels

        val iterator = imageCache.entries.iterator()
        while (iterator.hasNext() && (imageCache.size > maxCachedImages || cachedPixelsTotal > maxCachePixels)) {
            val eldest = iterator.next()
            if (eldest.key == id && imageCache.size == 1) break
            cachedPixelsTotal = (cachedPixelsTotal - eldest.value.pixels.size.toLong()).coerceAtLeast(0L)
            iterator.remove()
        }
    }

    private fun removeCachedImage(id: Long) {
        val removed = imageCache.remove(id)
        if (removed != null) {
            cachedPixelsTotal = (cachedPixelsTotal - removed.pixels.size.toLong()).coerceAtLeast(0L)
        }
    }

    private fun clearImageCache() {
        imageCache.clear()
        cachedPixelsTotal = 0L
    }

    fun handleSurfaceCreate(payload: ByteArray): SpiceSurface? {
        val reader = SpiceByteReader(payload)
        if (reader.remaining < 20) return null
        val surfaceId = reader.readInt32()
        val width = reader.readInt32().coerceIn(1, MAX_SURFACE_DIM)
        val height = reader.readInt32().coerceIn(1, MAX_SURFACE_DIM)
        val format = reader.readInt32()
        val flags = reader.readInt32()
        val isPrimary = surfaceId == PRIMARY_SURFACE_ID ||
            (flags and SpiceConstants.SURFACE_FLAGS_PRIMARY) != 0
        val surface = SpiceSurface(
            id = surfaceId,
            width = width,
            height = height,
            format = format,
            isPrimary = isPrimary
        )
        surfaces[surfaceId] = surface
        if (isPrimary) {
            markPrimaryDirty(0, 0, width, height, width, height)
        }
        return surface
    }

    fun handleSurfaceDestroy(payload: ByteArray): Int {
        val reader = SpiceByteReader(payload)
        if (reader.remaining < 4) return -1
        val surfaceId = reader.readInt32()
        surfaces.remove(surfaceId)
        return surfaceId
    }

    fun handleDisplayMode(payload: ByteArray): SpiceSurface? {
        // Legacy SPICE_MSG_DISPLAY_MODE (101): width (u32), height (u32), bits (u32)
        val reader = SpiceByteReader(payload)
        if (reader.remaining < 12) return null
        val width = reader.readInt32().coerceIn(1, MAX_SURFACE_DIM)
        val height = reader.readInt32().coerceIn(1, MAX_SURFACE_DIM)
        val surface = SpiceSurface(
            id = PRIMARY_SURFACE_ID,
            width = width,
            height = height,
            format = SpiceConstants.SURFACE_FMT_32_XRGB,
            isPrimary = true
        )
        surfaces[PRIMARY_SURFACE_ID] = surface
        markPrimaryDirty(0, 0, width, height, width, height)
        return surface
    }

    fun handleDrawFill(payload: ByteArray): Boolean {
        val reader = SpiceByteReader(payload)
        val base = readDisplayBase(reader)
        val surface = surfaces[base.surfaceId] ?: return false
        val brush = readBrush(reader, payload)
        if (reader.remaining >= 2) reader.readUInt16() // rop_descriptor
        // SpiceQMask ignored for basic fill

        when (brush) {
            is ParsedBrush.Solid -> {
                fillSurfaceRects(surface, base.box, base.clipRects, brush.argb)
            }
            is ParsedBrush.Pattern -> {
                val patternImg = brush.image ?: return false
                tileSurfaceRects(surface, base.box, base.clipRects, patternImg, brush.pos)
            }
            ParsedBrush.None -> return false
        }
        return surface.isPrimary
    }

    fun handleDrawCopy(payload: ByteArray): Boolean {
        val reader = SpiceByteReader(payload)
        val base = readDisplayBase(reader)
        val surface = surfaces[base.surfaceId] ?: return false
        val srcBitmapOffset = reader.readInt32()
        val srcArea = reader.readRect()
        if (reader.remaining >= 2) reader.readUInt16() // rop_descriptor
        if (reader.remaining >= 1) reader.readUInt8() // scale_mode

        val image = decodeImageAtOffset(payload, srcBitmapOffset) ?: return false
        blitImageToSurface(
            surface = surface,
            destBox = base.box,
            srcArea = srcArea,
            clipRects = base.clipRects,
            image = image,
            alphaBlend = false,
            globalAlpha = 255
        )
        return surface.isPrimary
    }

    fun handleDrawOpaque(payload: ByteArray): Boolean {
        val reader = SpiceByteReader(payload)
        val base = readDisplayBase(reader)
        val surface = surfaces[base.surfaceId] ?: return false
        val srcBitmapOffset = reader.readInt32()
        val srcArea = reader.readRect()
        readBrush(reader, payload) // brush (optional for rop)
        if (reader.remaining >= 2) reader.readUInt16() // rop_descriptor
        if (reader.remaining >= 1) reader.readUInt8() // scale_mode

        val image = decodeImageAtOffset(payload, srcBitmapOffset) ?: return false
        blitImageToSurface(
            surface = surface,
            destBox = base.box,
            srcArea = srcArea,
            clipRects = base.clipRects,
            image = image,
            alphaBlend = false,
            globalAlpha = 255
        )
        return surface.isPrimary
    }

    fun handleDrawAlphaBlend(payload: ByteArray): Boolean {
        val reader = SpiceByteReader(payload)
        val base = readDisplayBase(reader)
        val surface = surfaces[base.surfaceId] ?: return false
        if (reader.remaining < 3 + 4 + 16) return false
        val alphaFlags = reader.readUInt16()
        val alpha = reader.readUInt8()
        val srcBitmapOffset = reader.readInt32()
        val srcArea = reader.readRect()
        val image = decodeImageAtOffset(payload, srcBitmapOffset) ?: return false
        val usePerPixelAlpha = (alphaFlags and 1) != 0 || image.hasAlpha
        blitImageToSurface(
            surface = surface,
            destBox = base.box,
            srcArea = srcArea,
            clipRects = base.clipRects,
            image = image,
            alphaBlend = usePerPixelAlpha || alpha < 255,
            globalAlpha = alpha
        )
        return surface.isPrimary
    }

    fun handleDrawBlackness(payload: ByteArray): Boolean {
        val reader = SpiceByteReader(payload)
        val base = readDisplayBase(reader)
        val surface = surfaces[base.surfaceId] ?: return false
        fillSurfaceRects(surface, base.box, base.clipRects, 0xFF000000.toInt())
        return surface.isPrimary
    }

    fun handleDrawWhiteness(payload: ByteArray): Boolean {
        val reader = SpiceByteReader(payload)
        val base = readDisplayBase(reader)
        val surface = surfaces[base.surfaceId] ?: return false
        fillSurfaceRects(surface, base.box, base.clipRects, 0xFFFFFFFF.toInt())
        return surface.isPrimary
    }

    fun handleDrawInvers(payload: ByteArray): Boolean {
        val reader = SpiceByteReader(payload)
        val base = readDisplayBase(reader)
        val surface = surfaces[base.surfaceId] ?: return false
        val regions = effectiveRegions(base.box, base.clipRects, surface.width, surface.height)
        for (r in regions) {
            for (y in r.top until r.bottom) {
                val rowOff = y * surface.width
                for (x in r.left until r.right) {
                    val p = surface.pixels[rowOff + x]
                    surface.pixels[rowOff + x] = (0xFF shl 24) or ((p xor 0x00FFFFFF) and 0x00FFFFFF)
                }
            }
            if (surface.isPrimary) {
                markPrimaryDirty(r.left, r.top, r.right, r.bottom, surface.width, surface.height)
            }
        }
        return surface.isPrimary
    }

    fun handleCopyBits(payload: ByteArray): Boolean {
        val reader = SpiceByteReader(payload)
        val base = readDisplayBase(reader)
        val surface = surfaces[base.surfaceId] ?: return false
        val srcPos = reader.readPoint()
        val boxW = base.box.width
        val boxH = base.box.height
        if (boxW <= 0 || boxH <= 0) return false

        // Copy via temporary buffer so overlapping scroll regions never corrupt each other
        val dx = base.box.left
        val dy = base.box.top
        val copyW = minOf(boxW, surface.width - dx, surface.width - srcPos.x)
        val copyH = minOf(boxH, surface.height - dy, surface.height - srcPos.y)
        if (copyW <= 0 || copyH <= 0) return false

        val startCol = maxOf(0, -dx, -srcPos.x)
        val startRow = maxOf(0, -dy, -srcPos.y)
        val actualW = copyW - startCol
        val actualH = copyH - startRow
        if (actualW <= 0 || actualH <= 0) return false

        val temp = IntArray(actualW * actualH)
        for (row in 0 until actualH) {
            val sy = srcPos.y + startRow + row
            val sx = srcPos.x + startCol
            System.arraycopy(surface.pixels, sy * surface.width + sx, temp, row * actualW, actualW)
        }

        val dstOriginX = dx + startCol
        val dstOriginY = dy + startRow
        val regions = effectiveRegions(
            SpiceRect(dstOriginY, dstOriginX, dstOriginY + actualH, dstOriginX + actualW),
            base.clipRects,
            surface.width,
            surface.height
        )
        for (r in regions) {
            val spanW = r.right - r.left
            for (y in r.top until r.bottom) {
                val srcRow = y - dstOriginY
                val srcCol = r.left - dstOriginX
                System.arraycopy(
                    temp,
                    srcRow * actualW + srcCol,
                    surface.pixels,
                    y * surface.width + r.left,
                    spanW
                )
            }
            if (surface.isPrimary) {
                markPrimaryDirty(r.left, r.top, r.right, r.bottom, surface.width, surface.height)
            }
        }
        return surface.isPrimary
    }

    fun handleInvalList(payload: ByteArray) {
        val reader = SpiceByteReader(payload)
        if (reader.remaining < 2) return
        val count = reader.readUInt16()
        for (i in 0 until count) {
            if (reader.remaining < 9) break
            val type = reader.readUInt8()
            val id = reader.readInt64()
            if (type == SpiceConstants.RES_TYPE_PIXMAP) {
                removeCachedImage(id)
            }
        }
    }

    fun handleInvalAllPixmaps() {
        clearImageCache()
    }

    fun handleInvalPalette(payload: ByteArray) {
        val reader = SpiceByteReader(payload)
        if (reader.remaining >= 8) {
            paletteCache.remove(reader.readInt64())
        }
    }

    fun handleInvalAllPalettes() {
        paletteCache.clear()
    }

    fun handleReset() {
        clearImageCache()
        paletteCache.clear()
        streams.clear()
    }

    fun handleStreamCreate(payload: ByteArray) {
        val reader = SpiceByteReader(payload)
        if (reader.remaining < 57) return
        val surfaceId = reader.readInt32()
        val id = reader.readInt32()
        val flags = reader.readInt32()
        val codecType = reader.readInt32()
        reader.readInt64() // stamp
        val streamWidth = reader.readInt32()
        val streamHeight = reader.readInt32()
        val srcWidth = reader.readInt32()
        val srcHeight = reader.readInt32()
        val dest = reader.readRect()
        val clipRects = readClip(reader)
        streams[id] = SpiceVideoStream(
            id = id,
            surfaceId = surfaceId,
            codecType = codecType,
            width = if (srcWidth > 0) srcWidth else streamWidth,
            height = if (srcHeight > 0) srcHeight else streamHeight,
            dest = dest,
            topDown = (flags and 1) != 0,
            clipRects = clipRects
        )
    }

    fun handleStreamData(payload: ByteArray): Boolean {
        val reader = SpiceByteReader(payload)
        if (reader.remaining < 12) return false
        val id = reader.readInt32()
        reader.readInt32() // multi_media_time
        val dataSize = reader.readInt32()
        if (dataSize <= 0 || reader.remaining < dataSize) return false
        val stream = streams[id] ?: return false
        if (stream.codecType != SpiceConstants.VIDEO_CODEC_TYPE_MJPEG) return false
        val data = reader.readBytes(dataSize)
        return renderMjpegFrame(stream, data, stream.width, stream.height, stream.dest)
    }

    fun handleStreamDataSized(payload: ByteArray): Boolean {
        val reader = SpiceByteReader(payload)
        if (reader.remaining < 36) return false
        val id = reader.readInt32()
        reader.readInt32() // multi_media_time
        val dataSize = reader.readInt32()
        val width = reader.readInt32()
        val height = reader.readInt32()
        val dest = reader.readRect()
        if (dataSize <= 0 || reader.remaining < dataSize) return false
        val stream = streams[id] ?: return false
        if (stream.codecType != SpiceConstants.VIDEO_CODEC_TYPE_MJPEG) return false
        val data = reader.readBytes(dataSize)
        return renderMjpegFrame(stream, data, width, height, dest)
    }

    fun handleStreamClip(payload: ByteArray) {
        val reader = SpiceByteReader(payload)
        if (reader.remaining < 5) return
        val id = reader.readInt32()
        val clipRects = readClip(reader)
        streams[id]?.let { existing ->
            streams[id] = existing.copy(clipRects = clipRects)
        }
    }

    fun handleStreamDestroy(payload: ByteArray) {
        val reader = SpiceByteReader(payload)
        if (reader.remaining >= 4) {
            streams.remove(reader.readInt32())
        }
    }

    fun handleStreamDestroyAll() {
        streams.clear()
    }

    fun release() {
        surfaces.clear()
        clearImageCache()
        paletteCache.clear()
        streams.clear()
        snapshotRing = arrayOfNulls(SNAPSHOT_RING_SIZE)
        snapshotRingWidth = 0
        snapshotRingHeight = 0
        hasDirtyRect = false
    }

    private fun renderMjpegFrame(
        stream: SpiceVideoStream,
        jpegBytes: ByteArray,
        width: Int,
        height: Int,
        dest: SpiceRect
    ): Boolean {
        val surface = surfaces[stream.surfaceId] ?: return false
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val pixels = jpegDecoder.decodeJpeg(jpegBytes, w, h) ?: return false
        val image = SpiceDecodedImage(width = w, height = h, pixels = pixels, hasAlpha = false)
        blitImageToSurface(
            surface = surface,
            destBox = dest,
            srcArea = SpiceRect(top = 0, left = 0, bottom = h, right = w),
            clipRects = stream.clipRects,
            image = image,
            alphaBlend = false,
            globalAlpha = 255
        )
        return surface.isPrimary
    }

    /**
     * Decodes a `SpiceImage` descriptor + payload located at [offset] inside [messagePayload].
     */
    fun decodeImageAtOffset(messagePayload: ByteArray, offset: Int): SpiceDecodedImage? {
        if (offset <= 0 || offset + 18 > messagePayload.size) return null
        val reader = SpiceByteReader(messagePayload, offset)
        val id = reader.readInt64()
        val type = reader.readUInt8()
        val flags = reader.readUInt8()
        val width = reader.readInt32()
        val height = reader.readInt32()

        val decoded: SpiceDecodedImage? = when (type) {
            SpiceConstants.IMAGE_TYPE_FROM_CACHE,
            SpiceConstants.IMAGE_TYPE_FROM_CACHE_LOSSLESS -> imageCache[id]

            SpiceConstants.IMAGE_TYPE_BITMAP -> decodeBitmap(reader, messagePayload)

            SpiceConstants.IMAGE_TYPE_LZ_RGB -> {
                if (reader.remaining < 4) return null
                val dataSize = reader.readInt32()
                if (dataSize <= 0 || reader.remaining < dataSize) return null
                val lzBytes = reader.readBytes(dataSize)
                SpiceLzDecoder.decodeLz(lzBytes)
            }

            SpiceConstants.IMAGE_TYPE_LZ_PLT -> decodeLzPlt(reader, messagePayload)

            SpiceConstants.IMAGE_TYPE_QUIC -> {
                if (reader.remaining < 4) return null
                val dataSize = reader.readInt32()
                if (dataSize <= 0 || reader.remaining < dataSize) return null
                val quicBytes = reader.readBytes(dataSize)
                SpiceQuicDecoder.decodeQuic(quicBytes)
            }

            SpiceConstants.IMAGE_TYPE_JPEG -> {
                if (reader.remaining < 4) return null
                val dataSize = reader.readInt32()
                if (dataSize <= 0 || reader.remaining < dataSize) return null
                val jpegBytes = reader.readBytes(dataSize)
                val pixels = jpegDecoder.decodeJpeg(jpegBytes, width, height) ?: return null
                SpiceDecodedImage(width = width, height = height, pixels = pixels, hasAlpha = false)
            }

            SpiceConstants.IMAGE_TYPE_JPEG_ALPHA -> decodeJpegAlpha(reader, width, height)

            SpiceConstants.IMAGE_TYPE_SURFACE -> {
                if (reader.remaining < 4) return null
                val surfaceId = reader.readInt32()
                val src = surfaces[surfaceId] ?: return null
                SpiceDecodedImage(
                    width = src.width,
                    height = src.height,
                    pixels = src.pixels.copyOf(),
                    hasAlpha = src.format == SpiceConstants.SURFACE_FMT_32_ARGB
                )
            }

            else -> null
        }

        if (decoded != null &&
            type != SpiceConstants.IMAGE_TYPE_FROM_CACHE &&
            type != SpiceConstants.IMAGE_TYPE_FROM_CACHE_LOSSLESS &&
            ((flags and SpiceConstants.IMAGE_FLAGS_CACHE_ME) != 0 ||
                (flags and SpiceConstants.IMAGE_FLAGS_CACHE_REPLACE_ME) != 0)
        ) {
            putCachedImage(id, decoded)
        }

        return decoded
    }

    private fun decodeBitmap(reader: SpiceByteReader, messagePayload: ByteArray): SpiceDecodedImage? {
        if (reader.remaining < 18) return null
        val format = reader.readUInt8()
        val flags = reader.readUInt8()
        val width = reader.readInt32()
        val height = reader.readInt32()
        val stride = reader.readInt32()
        if (width <= 0 || height <= 0 || width > MAX_SURFACE_DIM || height > MAX_SURFACE_DIM || stride <= 0) {
            return null
        }

        val palette: IntArray? = if ((flags and SpiceConstants.BITMAP_FLAGS_PAL_FROM_CACHE) != 0) {
            if (reader.remaining < 8) return null
            val paletteId = reader.readInt64()
            paletteCache[paletteId]
        } else {
            if (reader.remaining < 4) return null
            val paletteOffset = reader.readInt32()
            readPaletteAtOffset(
                messagePayload,
                paletteOffset,
                cachePalette = (flags and SpiceConstants.BITMAP_FLAGS_PAL_CACHE_ME) != 0
            )
        }

        val byteCount = stride.toLong() * height.toLong()
        if (byteCount <= 0L || byteCount > reader.remaining.toLong()) return null
        val data = reader.readBytes(byteCount.toInt())
        val topDown = (flags and SpiceConstants.BITMAP_FLAGS_TOP_DOWN) != 0
        return SpiceBitmapDecoder.decode(
            format = format,
            width = width,
            height = height,
            stride = stride,
            topDown = topDown,
            data = data,
            palette = palette
        )
    }

    private fun decodeLzPlt(reader: SpiceByteReader, messagePayload: ByteArray): SpiceDecodedImage? {
        if (reader.remaining < 9) return null
        val flags = reader.readUInt8()
        val dataSize = reader.readInt32()
        val palette: IntArray? = if ((flags and SpiceConstants.LZ_PLT_FLAG_PALETTE_FROM_CACHE) != 0) {
            if (reader.remaining < 8) return null
            paletteCache[reader.readInt64()]
        } else {
            if (reader.remaining < 4) return null
            val paletteOffset = reader.readInt32()
            readPaletteAtOffset(
                messagePayload,
                paletteOffset,
                cachePalette = (flags and SpiceConstants.LZ_PLT_FLAG_PALETTE_CACHE_ME) != 0
            )
        }
        if (dataSize <= 0 || reader.remaining < dataSize) return null
        val lzBytes = reader.readBytes(dataSize)
        return SpiceLzDecoder.decodeLz(
            lzBytes = lzBytes,
            palette = palette,
            overrideTopDown = if ((flags and SpiceConstants.LZ_PLT_FLAG_TOP_DOWN) != 0) true else null
        )
    }

    private fun decodeJpegAlpha(
        reader: SpiceByteReader,
        width: Int,
        height: Int
    ): SpiceDecodedImage? {
        if (reader.remaining < 9) return null
        val flags = reader.readUInt8()
        val jpegSize = reader.readInt32()
        val totalDataSize = reader.readInt32()
        if (jpegSize <= 0 || totalDataSize < jpegSize || reader.remaining < totalDataSize) return null
        val jpegBytes = reader.readBytes(jpegSize)
        val alphaSize = totalDataSize - jpegSize
        val alphaBytes = if (alphaSize > 0) reader.readBytes(alphaSize) else ByteArray(0)

        val rgbPixels = jpegDecoder.decodeJpeg(jpegBytes, width, height) ?: return null
        val out = rgbPixels.copyOf()
        val topDown = (flags and SpiceConstants.JPEG_ALPHA_FLAGS_TOP_DOWN) != 0
        if (!topDown && height > 1) {
            flipVerticallyInPlace(out, width, height)
        }
        if (alphaBytes.isNotEmpty()) {
            val alphaChannel = SpiceLzDecoder.decodeAlphaChannel(alphaBytes, width, height)
            if (alphaChannel != null) {
                val count = minOf(out.size, alphaChannel.size)
                for (i in 0 until count) {
                    val a = alphaChannel[i].toInt() and 0xFF
                    out[i] = (a shl 24) or (out[i] and 0x00FFFFFF)
                }
            }
        }
        return SpiceDecodedImage(width = width, height = height, pixels = out, hasAlpha = true)
    }

    private fun readPaletteAtOffset(
        messagePayload: ByteArray,
        paletteOffset: Int,
        cachePalette: Boolean
    ): IntArray? {
        if (paletteOffset <= 0 || paletteOffset + 10 > messagePayload.size) return null
        val reader = SpiceByteReader(messagePayload, paletteOffset)
        val uniqueId = reader.readInt64()
        val numEnts = reader.readUInt16()
        if (numEnts <= 0 || reader.remaining < numEnts * 4) return null
        val ents = IntArray(numEnts) {
            val raw = reader.readInt32()
            (0xFF shl 24) or (raw and 0x00FFFFFF)
        }
        if (cachePalette) {
            paletteCache[uniqueId] = ents
        }
        return ents
    }

    private data class DisplayBase(
        val surfaceId: Int,
        val box: SpiceRect,
        val clipRects: List<SpiceRect>?
    )

    private sealed interface ParsedBrush {
        data object None : ParsedBrush
        data class Solid(val argb: Int) : ParsedBrush
        data class Pattern(val image: SpiceDecodedImage?, val pos: SpicePoint) : ParsedBrush
    }

    private fun readDisplayBase(reader: SpiceByteReader): DisplayBase {
        val surfaceId = reader.readInt32()
        val box = reader.readRect()
        val clipRects = readClip(reader)
        return DisplayBase(surfaceId = surfaceId, box = box, clipRects = clipRects)
    }

    private fun readClip(reader: SpiceByteReader): List<SpiceRect>? {
        val clipType = reader.readUInt8()
        return if (clipType == SpiceConstants.CLIP_TYPE_RECTS) {
            val count = reader.readInt32().coerceIn(0, MAX_CLIP_RECTS)
            List(count) { reader.readRect() }
        } else {
            null
        }
    }

    private fun readBrush(reader: SpiceByteReader, messagePayload: ByteArray): ParsedBrush {
        val type = reader.readUInt8()
        return when (type) {
            SpiceConstants.BRUSH_TYPE_SOLID -> {
                val color = reader.readInt32()
                ParsedBrush.Solid((0xFF shl 24) or (color and 0x00FFFFFF))
            }
            SpiceConstants.BRUSH_TYPE_PATTERN -> {
                val imageOffset = reader.readInt32()
                val pos = reader.readPoint()
                ParsedBrush.Pattern(decodeImageAtOffset(messagePayload, imageOffset), pos)
            }
            else -> ParsedBrush.None
        }
    }

    private fun effectiveRegions(
        box: SpiceRect,
        clipRects: List<SpiceRect>?,
        surfaceW: Int,
        surfaceH: Int
    ): List<SpiceRect> {
        val clampedBox = intersectRect(box, SpiceRect(0, 0, surfaceH, surfaceW)) ?: return emptyList()
        if (clipRects == null) return listOf(clampedBox)
        if (clipRects.isEmpty()) return emptyList()
        val out = ArrayList<SpiceRect>(clipRects.size)
        for (clip in clipRects) {
            intersectRect(clampedBox, clip)?.let { out.add(it) }
        }
        return out
    }

    private fun fillSurfaceRects(
        surface: SpiceSurface,
        box: SpiceRect,
        clipRects: List<SpiceRect>?,
        argb: Int
    ) {
        val regions = effectiveRegions(box, clipRects, surface.width, surface.height)
        for (r in regions) {
            for (y in r.top until r.bottom) {
                val rowOff = y * surface.width
                surface.pixels.fill(argb, rowOff + r.left, rowOff + r.right)
            }
            if (surface.isPrimary) {
                markPrimaryDirty(r.left, r.top, r.right, r.bottom, surface.width, surface.height)
            }
        }
    }

    private fun tileSurfaceRects(
        surface: SpiceSurface,
        box: SpiceRect,
        clipRects: List<SpiceRect>?,
        pattern: SpiceDecodedImage,
        origin: SpicePoint
    ) {
        if (pattern.width <= 0 || pattern.height <= 0) return
        val regions = effectiveRegions(box, clipRects, surface.width, surface.height)
        for (r in regions) {
            for (y in r.top until r.bottom) {
                val py = Math.floorMod(y - origin.y, pattern.height)
                val dstRow = y * surface.width
                val patRow = py * pattern.width
                for (x in r.left until r.right) {
                    val px = Math.floorMod(x - origin.x, pattern.width)
                    surface.pixels[dstRow + x] = pattern.pixels[patRow + px] or (0xFF shl 24)
                }
            }
            if (surface.isPrimary) {
                markPrimaryDirty(r.left, r.top, r.right, r.bottom, surface.width, surface.height)
            }
        }
    }

    private fun blitImageToSurface(
        surface: SpiceSurface,
        destBox: SpiceRect,
        srcArea: SpiceRect,
        clipRects: List<SpiceRect>?,
        image: SpiceDecodedImage,
        alphaBlend: Boolean,
        globalAlpha: Int
    ) {
        if (destBox.isEmpty || image.width <= 0 || image.height <= 0) return
        val srcW = if (srcArea.width > 0) srcArea.width else image.width
        val srcH = if (srcArea.height > 0) srcArea.height else image.height
        val dstW = destBox.width
        val dstH = destBox.height
        val scaled = srcW != dstW || srcH != dstH
        val regions = effectiveRegions(destBox, clipRects, surface.width, surface.height)
        val fastOpaqueCopy = !scaled && !alphaBlend && !image.hasAlpha

        for (r in regions) {
            if (fastOpaqueCopy) {
                val baseSrcX = srcArea.left + (r.left - destBox.left)
                val clampedLeftOffset = (-baseSrcX).coerceAtLeast(0)
                val srcStartX = baseSrcX + clampedLeftOffset
                val dstStartX = r.left + clampedLeftOffset
                val maxCopyW = minOf(r.right - dstStartX, image.width - srcStartX)
                if (maxCopyW > 0) {
                    for (y in r.top until r.bottom) {
                        val sy = srcArea.top + (y - destBox.top)
                        if (sy !in 0 until image.height) continue
                        System.arraycopy(
                            image.pixels,
                            sy * image.width + srcStartX,
                            surface.pixels,
                            y * surface.width + dstStartX,
                            maxCopyW
                        )
                    }
                }
            } else {
                for (y in r.top until r.bottom) {
                    val dy = y - destBox.top
                    val sy = if (scaled) {
                        srcArea.top + (dy.toLong() * srcH / dstH).toInt()
                    } else {
                        srcArea.top + dy
                    }
                    if (sy !in 0 until image.height) continue
                    val srcRow = sy * image.width
                    val dstRow = y * surface.width
                    for (x in r.left until r.right) {
                        val dx = x - destBox.left
                        val sx = if (scaled) {
                            srcArea.left + (dx.toLong() * srcW / dstW).toInt()
                        } else {
                            srcArea.left + dx
                        }
                        if (sx !in 0 until image.width) continue
                        val srcPixel = image.pixels[srcRow + sx]
                        if (!alphaBlend) {
                            surface.pixels[dstRow + x] = srcPixel or (0xFF shl 24)
                        } else {
                            val srcAlpha = (((srcPixel ushr 24) and 0xFF) * globalAlpha) / 255
                            if (srcAlpha >= 255) {
                                surface.pixels[dstRow + x] = srcPixel or (0xFF shl 24)
                            } else if (srcAlpha > 0) {
                                val dstPixel = surface.pixels[dstRow + x]
                                val inv = 255 - srcAlpha
                                val rr = (((srcPixel ushr 16) and 0xFF) * srcAlpha + ((dstPixel ushr 16) and 0xFF) * inv) / 255
                                val gg = (((srcPixel ushr 8) and 0xFF) * srcAlpha + ((dstPixel ushr 8) and 0xFF) * inv) / 255
                                val bb = ((srcPixel and 0xFF) * srcAlpha + (dstPixel and 0xFF) * inv) / 255
                                surface.pixels[dstRow + x] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
                            }
                        }
                    }
                }
            }
            if (surface.isPrimary) {
                markPrimaryDirty(r.left, r.top, r.right, r.bottom, surface.width, surface.height)
            }
        }
    }

    companion object {
        const val PRIMARY_SURFACE_ID = 0
        private const val SNAPSHOT_RING_SIZE = 3
        private const val DEFAULT_IMAGE_CACHE_LIMIT = 1024
        private const val DEFAULT_IMAGE_CACHE_MAX_PIXELS = 4_000_000L
        private const val MAX_SURFACE_DIM = 8192
        private const val MAX_CLIP_RECTS = 4096

        fun intersectRect(a: SpiceRect, b: SpiceRect): SpiceRect? {
            val top = maxOf(a.top, b.top)
            val left = maxOf(a.left, b.left)
            val bottom = minOf(a.bottom, b.bottom)
            val right = minOf(a.right, b.right)
            return if (right > left && bottom > top) SpiceRect(top, left, bottom, right) else null
        }

        internal fun flipVerticallyInPlace(pixels: IntArray, width: Int, height: Int) {
            val rowBuf = IntArray(width)
            for (y in 0 until height / 2) {
                val topOff = y * width
                val botOff = (height - 1 - y) * width
                System.arraycopy(pixels, topOff, rowBuf, 0, width)
                System.arraycopy(pixels, botOff, pixels, topOff, width)
                System.arraycopy(rowBuf, 0, pixels, botOff, width)
            }
        }
    }
}

/**
 * Decodes uncompressed `SPICE_IMAGE_TYPE_BITMAP` pixel buffers into ARGB_8888 `IntArray`s.
 */
object SpiceBitmapDecoder {

    fun decode(
        format: Int,
        width: Int,
        height: Int,
        stride: Int,
        topDown: Boolean,
        data: ByteArray,
        palette: IntArray? = null
    ): SpiceDecodedImage? {
        if (width <= 0 || height <= 0 || stride <= 0) return null
        val out = IntArray(width * height)
        val hasAlpha = format == SpiceConstants.BITMAP_FMT_RGBA || format == SpiceConstants.BITMAP_FMT_8BIT_A

        for (row in 0 until height) {
            val srcRow = if (topDown) row else (height - 1 - row)
            val srcBase = srcRow * stride
            val dstBase = row * width
            if (srcBase >= data.size) continue

            when (format) {
                SpiceConstants.BITMAP_FMT_32BIT -> {
                    for (x in 0 until width) {
                        val off = srcBase + x * 4
                        if (off + 2 >= data.size) break
                        val b = data[off].toInt() and 0xFF
                        val g = data[off + 1].toInt() and 0xFF
                        val r = data[off + 2].toInt() and 0xFF
                        out[dstBase + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }

                SpiceConstants.BITMAP_FMT_RGBA -> {
                    for (x in 0 until width) {
                        val off = srcBase + x * 4
                        if (off + 3 >= data.size) break
                        val b = data[off].toInt() and 0xFF
                        val g = data[off + 1].toInt() and 0xFF
                        val r = data[off + 2].toInt() and 0xFF
                        val a = data[off + 3].toInt() and 0xFF
                        out[dstBase + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }

                SpiceConstants.BITMAP_FMT_24BIT -> {
                    for (x in 0 until width) {
                        val off = srcBase + x * 3
                        if (off + 2 >= data.size) break
                        val b = data[off].toInt() and 0xFF
                        val g = data[off + 1].toInt() and 0xFF
                        val r = data[off + 2].toInt() and 0xFF
                        out[dstBase + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }

                SpiceConstants.BITMAP_FMT_16BIT -> {
                    for (x in 0 until width) {
                        val off = srcBase + x * 2
                        if (off + 1 >= data.size) break
                        val lo = data[off].toInt() and 0xFF
                        val hi = data[off + 1].toInt() and 0xFF
                        val pixel = lo or (hi shl 8)
                        out[dstBase + x] = rgb555ToArgb(pixel)
                    }
                }

                SpiceConstants.BITMAP_FMT_8BIT -> {
                    for (x in 0 until width) {
                        val off = srcBase + x
                        if (off >= data.size) break
                        val idx = data[off].toInt() and 0xFF
                        out[dstBase + x] = lookupPalette(palette, idx)
                    }
                }

                SpiceConstants.BITMAP_FMT_4BIT_BE -> {
                    for (x in 0 until width) {
                        val off = srcBase + (x ushr 1)
                        if (off >= data.size) break
                        val byteVal = data[off].toInt() and 0xFF
                        val idx = if ((x and 1) == 0) (byteVal ushr 4) and 0x0F else (byteVal and 0x0F)
                        out[dstBase + x] = lookupPalette(palette, idx)
                    }
                }

                SpiceConstants.BITMAP_FMT_4BIT_LE -> {
                    for (x in 0 until width) {
                        val off = srcBase + (x ushr 1)
                        if (off >= data.size) break
                        val byteVal = data[off].toInt() and 0xFF
                        val idx = if ((x and 1) == 0) (byteVal and 0x0F) else (byteVal ushr 4) and 0x0F
                        out[dstBase + x] = lookupPalette(palette, idx)
                    }
                }

                SpiceConstants.BITMAP_FMT_1BIT_BE -> {
                    for (x in 0 until width) {
                        val off = srcBase + (x ushr 3)
                        if (off >= data.size) break
                        val byteVal = data[off].toInt() and 0xFF
                        val idx = (byteVal ushr (7 - (x and 7))) and 1
                        out[dstBase + x] = lookupPalette(palette, idx)
                    }
                }

                SpiceConstants.BITMAP_FMT_1BIT_LE -> {
                    for (x in 0 until width) {
                        val off = srcBase + (x ushr 3)
                        if (off >= data.size) break
                        val byteVal = data[off].toInt() and 0xFF
                        val idx = (byteVal ushr (x and 7)) and 1
                        out[dstBase + x] = lookupPalette(palette, idx)
                    }
                }

                SpiceConstants.BITMAP_FMT_8BIT_A -> {
                    for (x in 0 until width) {
                        val off = srcBase + x
                        if (off >= data.size) break
                        val a = data[off].toInt() and 0xFF
                        out[dstBase + x] = (a shl 24) or 0x00FFFFFF
                    }
                }

                else -> return null
            }
        }

        return SpiceDecodedImage(width = width, height = height, pixels = out, hasAlpha = hasAlpha)
    }

    fun rgb555ToArgb(pixel: Int): Int {
        val r5 = (pixel ushr 10) and 0x1F
        val g5 = (pixel ushr 5) and 0x1F
        val b5 = pixel and 0x1F
        val r = (r5 shl 3) or (r5 ushr 2)
        val g = (g5 shl 3) or (g5 ushr 2)
        val b = (b5 shl 3) or (b5 ushr 2)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun lookupPalette(palette: IntArray?, idx: Int): Int {
        if (palette != null && idx in palette.indices) {
            return palette[idx]
        }
        val gray = idx and 0xFF
        return (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray
    }
}

/**
 * Pure-Kotlin SPICE LZ decoder (`LZ_RGB`, `LZ_PLT`, and `XXXA`/`A8` alpha streams) matching
 * `spice-common/common/lz.c` and `spice-html5/lz.js`.
 */
object SpiceLzDecoder {
    const val LZ_MAGIC_BE = 0x20205A4C // "  ZL"

    const val LZ_IMAGE_TYPE_PLT1_LE = 1
    const val LZ_IMAGE_TYPE_PLT1_BE = 2
    const val LZ_IMAGE_TYPE_PLT4_LE = 3
    const val LZ_IMAGE_TYPE_PLT4_BE = 4
    const val LZ_IMAGE_TYPE_PLT8 = 5
    const val LZ_IMAGE_TYPE_RGB16 = 6
    const val LZ_IMAGE_TYPE_RGB24 = 7
    const val LZ_IMAGE_TYPE_RGB32 = 8
    const val LZ_IMAGE_TYPE_RGBA = 9
    const val LZ_IMAGE_TYPE_XXXA = 10
    const val LZ_IMAGE_TYPE_A8 = 11

    private const val LZ_HEADER_BYTES = 28

    fun decodeLz(
        lzBytes: ByteArray,
        palette: IntArray? = null,
        overrideTopDown: Boolean? = null
    ): SpiceDecodedImage? {
        if (lzBytes.size < LZ_HEADER_BYTES) return null
        val magic = readBeInt32(lzBytes, 0)
        if (magic != LZ_MAGIC_BE) return null
        // version at offset 4
        val rawType = readBeInt32(lzBytes, 8)
        val type = rawType and 0x0F
        val width = readBeInt32(lzBytes, 12)
        val height = readBeInt32(lzBytes, 16)
        val stride = readBeInt32(lzBytes, 20)
        val topDown = overrideTopDown ?: (readBeInt32(lzBytes, 24) != 0)
        if (width <= 0 || height <= 0 || width > 8192 || height > 8192) return null

        val cursor = IntArray(1) { LZ_HEADER_BYTES }
        return when (type) {
            LZ_IMAGE_TYPE_RGB32, LZ_IMAGE_TYPE_RGB24 -> {
                val pixels = decompressRgbPixels(lzBytes, cursor, width * height, is16Bit = false)
                if (!topDown && height > 1) SpiceCanvas.flipVerticallyInPlace(pixels, width, height)
                SpiceDecodedImage(width = width, height = height, pixels = pixels, hasAlpha = false)
            }

            LZ_IMAGE_TYPE_RGBA -> {
                val pixelCount = width * height
                val pixels = decompressRgbPixels(lzBytes, cursor, pixelCount, is16Bit = false)
                val alpha = decompressByteStream(lzBytes, cursor, pixelCount)
                for (i in 0 until pixelCount) {
                    val a = alpha[i].toInt() and 0xFF
                    pixels[i] = (a shl 24) or (pixels[i] and 0x00FFFFFF)
                }
                if (!topDown && height > 1) SpiceCanvas.flipVerticallyInPlace(pixels, width, height)
                SpiceDecodedImage(width = width, height = height, pixels = pixels, hasAlpha = true)
            }

            LZ_IMAGE_TYPE_RGB16 -> {
                val pixels = decompressRgbPixels(lzBytes, cursor, width * height, is16Bit = true)
                if (!topDown && height > 1) SpiceCanvas.flipVerticallyInPlace(pixels, width, height)
                SpiceDecodedImage(width = width, height = height, pixels = pixels, hasAlpha = false)
            }

            LZ_IMAGE_TYPE_PLT1_LE,
            LZ_IMAGE_TYPE_PLT1_BE,
            LZ_IMAGE_TYPE_PLT4_LE,
            LZ_IMAGE_TYPE_PLT4_BE,
            LZ_IMAGE_TYPE_PLT8 -> {
                val effStride = if (stride > 0) stride else width
                val rawBytes = decompressByteStream(lzBytes, cursor, effStride * height)
                val bmpFmt = when (type) {
                    LZ_IMAGE_TYPE_PLT1_LE -> SpiceConstants.BITMAP_FMT_1BIT_LE
                    LZ_IMAGE_TYPE_PLT1_BE -> SpiceConstants.BITMAP_FMT_1BIT_BE
                    LZ_IMAGE_TYPE_PLT4_LE -> SpiceConstants.BITMAP_FMT_4BIT_LE
                    LZ_IMAGE_TYPE_PLT4_BE -> SpiceConstants.BITMAP_FMT_4BIT_BE
                    else -> SpiceConstants.BITMAP_FMT_8BIT
                }
                SpiceBitmapDecoder.decode(
                    format = bmpFmt,
                    width = width,
                    height = height,
                    stride = effStride,
                    topDown = topDown,
                    data = rawBytes,
                    palette = palette
                )
            }

            LZ_IMAGE_TYPE_XXXA, LZ_IMAGE_TYPE_A8 -> {
                val alpha = decompressByteStream(lzBytes, cursor, width * height)
                val pixels = IntArray(width * height) { i ->
                    ((alpha[i].toInt() and 0xFF) shl 24) or 0x00FFFFFF
                }
                if (!topDown && height > 1) SpiceCanvas.flipVerticallyInPlace(pixels, width, height)
                SpiceDecodedImage(width = width, height = height, pixels = pixels, hasAlpha = true)
            }

            else -> null
        }
    }

    /**
     * Decodes a trailing LZ alpha stream from `SPICE_IMAGE_TYPE_JPEG_ALPHA` (either with a 28-byte
     * LZ header or a raw LZ byte stream).
     */
    fun decodeAlphaChannel(alphaBytes: ByteArray, width: Int, height: Int): ByteArray? {
        if (alphaBytes.isEmpty()) return null
        val pixelCount = width * height
        if (alphaBytes.size >= LZ_HEADER_BYTES && readBeInt32(alphaBytes, 0) == LZ_MAGIC_BE) {
            val cursor = IntArray(1) { LZ_HEADER_BYTES }
            val topDown = readBeInt32(alphaBytes, 24) != 0
            val out = decompressByteStream(alphaBytes, cursor, pixelCount)
            if (!topDown && height > 1) flipAlphaVertically(out, width, height)
            return out
        }
        val cursor = IntArray(1) { 0 }
        return decompressByteStream(alphaBytes, cursor, pixelCount)
    }

    private fun decompressRgbPixels(
        src: ByteArray,
        cursor: IntArray,
        pixelCount: Int,
        is16Bit: Boolean
    ): IntArray {
        val out = IntArray(pixelCount)
        var outPos = 0
        var inPos = cursor[0]
        // Matches spice-common/common/lz_decompress_tmpl.c:
        // len = (ctrl >> 5) - 1; extended if len == 6; then len += 2 for RGB16, len += 1 for RGB24/32.
        val lenBias = if (is16Bit) 2 else 1

        while (outPos < pixelCount && inPos < src.size) {
            val ctrl = src[inPos++].toInt() and 0xFF
            if (ctrl < 32) {
                val count = ctrl + 1
                for (i in 0 until count) {
                    if (outPos >= pixelCount) break
                    if (is16Bit) {
                        if (inPos + 1 >= src.size) break
                        val hi = src[inPos++].toInt() and 0xFF
                        val lo = src[inPos++].toInt() and 0xFF
                        out[outPos++] = SpiceBitmapDecoder.rgb555ToArgb((hi shl 8) or lo)
                    } else {
                        if (inPos + 2 >= src.size) break
                        val b = src[inPos++].toInt() and 0xFF
                        val g = src[inPos++].toInt() and 0xFF
                        val r = src[inPos++].toInt() and 0xFF
                        out[outPos++] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
            } else {
                var len = (ctrl ushr 5) - 1
                var ofs = (ctrl and 0x1F) shl 8
                if (len == 6) {
                    while (inPos < src.size) {
                        val code = src[inPos++].toInt() and 0xFF
                        len += code
                        if (code != 255) break
                    }
                }
                if (inPos >= src.size) break
                val code = src[inPos++].toInt() and 0xFF
                ofs += code
                if (code == 255 && (ofs - code) == (31 shl 8) && inPos + 1 < src.size) {
                    val hi = src[inPos++].toInt() and 0xFF
                    val lo = src[inPos++].toInt() and 0xFF
                    ofs = ((hi shl 8) or lo) + 8191
                }
                len += lenBias
                ofs += 1
                var ref = outPos - ofs
                if (ofs == 1 && ref >= 0) {
                    val fillColor = out[ref]
                    val end = minOf(outPos + len, pixelCount)
                    java.util.Arrays.fill(out, outPos, end, fillColor)
                    outPos = end
                } else {
                    for (i in 0 until len) {
                        if (outPos >= pixelCount) break
                        out[outPos++] = if (ref in 0 until outPos) out[ref] else 0xFF000000.toInt()
                        ref++
                    }
                }
            }
        }
        cursor[0] = inPos
        return out
    }

    private fun decompressByteStream(
        src: ByteArray,
        cursor: IntArray,
        byteCount: Int
    ): ByteArray {
        val out = ByteArray(byteCount)
        var outPos = 0
        var inPos = cursor[0]

        while (outPos < byteCount && inPos < src.size) {
            val ctrl = src[inPos++].toInt() and 0xFF
            if (ctrl < 32) {
                val count = ctrl + 1
                for (i in 0 until count) {
                    if (outPos >= byteCount || inPos >= src.size) break
                    out[outPos++] = src[inPos++]
                }
            } else {
                // Matches spice-common/common/lz_decompress_tmpl.c for LZ_PLT / LZ_RGB_ALPHA / LZ_A8:
                // len = (ctrl >> 5) - 1; extended if len == 6; then len += 3.
                var len = (ctrl ushr 5) - 1
                var ofs = (ctrl and 0x1F) shl 8
                if (len == 6) {
                    while (inPos < src.size) {
                        val code = src[inPos++].toInt() and 0xFF
                        len += code
                        if (code != 255) break
                    }
                }
                if (inPos >= src.size) break
                val code = src[inPos++].toInt() and 0xFF
                ofs += code
                if (code == 255 && (ofs - code) == (31 shl 8) && inPos + 1 < src.size) {
                    val hi = src[inPos++].toInt() and 0xFF
                    val lo = src[inPos++].toInt() and 0xFF
                    ofs = ((hi shl 8) or lo) + 8191
                }
                len += 3
                ofs += 1
                var ref = outPos - ofs
                for (i in 0 until len) {
                    if (outPos >= byteCount) break
                    out[outPos++] = if (ref in 0 until outPos) out[ref] else 0
                    ref++
                }
            }
        }
        cursor[0] = inPos
        return out
    }

    private fun flipAlphaVertically(alpha: ByteArray, width: Int, height: Int) {
        val row = ByteArray(width)
        for (y in 0 until height / 2) {
            val top = y * width
            val bot = (height - 1 - y) * width
            System.arraycopy(alpha, top, row, 0, width)
            System.arraycopy(alpha, bot, alpha, top, width)
            System.arraycopy(row, 0, alpha, bot, width)
        }
    }

    private fun readBeInt32(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 24) or
            ((data[offset + 1].toInt() and 0xFF) shl 16) or
            ((data[offset + 2].toInt() and 0xFF) shl 8) or
            (data[offset + 3].toInt() and 0xFF)
}

/**
 * Pure-Kotlin SPICE QUIC decoder (Golomb-Rice + MEL run-length + LOCO-I correlator) compatible
 * with QEMU / `spice-common/common/quic.c` and `spice-html5/quic.js`.
 */
object SpiceQuicDecoder {
    const val QUIC_MAGIC_LE = 0x43495551 // "QUIC"
    const val QUIC_IMAGE_TYPE_GRAY = 1
    const val QUIC_IMAGE_TYPE_RGB16 = 2
    const val QUIC_IMAGE_TYPE_RGB24 = 3
    const val QUIC_IMAGE_TYPE_RGB32 = 4
    const val QUIC_IMAGE_TYPE_RGBA = 5

    private const val DEF_EVOL = 3
    private const val DEF_WMI_MAX = 6
    private const val DEF_WMI_NEXT = 2048
    private const val DEF_MAX_CLEN = 26

    private val BPP_MASK = IntArray(33) { i ->
        if (i == 0) 0 else if (i == 32) -1 else (1 shl i) - 1
    }

    private val J = intArrayOf(
        0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3,
        4, 4, 5, 5, 6, 6, 7, 7, 8, 9, 10, 11, 12, 13, 14, 15
    )

    private val LZEROES = IntArray(256) { v ->
        if (v == 0) 8 else Integer.numberOfLeadingZeros(v) - 24
    }

    // Exact 256-entry tabrand_chaos table from spice-common/common/quic.c and spice-html5/src/quic.js
    private val TABRAND_CHAOS = intArrayOf(
        0x02c57542, 0x35427717, 0x2f5a2153, 0x9244f155.toInt(), 0x7bd26d07, 0x354c6052,
        0x57329b28, 0x2993868e, 0x6cd8808c, 0x147b46e0, 0x99db66af.toInt(), 0xe32b4cac.toInt(),
        0x1b671264, 0x9d433486.toInt(), 0x62a4c192, 0x06089a4b, 0x9e3dce44.toInt(), 0xdaabee13.toInt(),
        0x222425ea, 0xa46f331d.toInt(), 0xcd589250.toInt(), 0x8bb81d7f.toInt(), 0xc8b736b9.toInt(), 0x35948d33,
        0xd7ac7fd0.toInt(), 0x5fbe2803, 0x2cfbc105, 0x013dbc4e, 0x7a37820f, 0x39f88e9e,
        0xedd58794.toInt(), 0xc5076689.toInt(), 0xfcada5a4.toInt(), 0x64c2f46d, 0xb3ba3243.toInt(), 0x8974b4f9.toInt(),
        0x5a05aebd, 0x20afcd00, 0x39e2b008, 0x88a18a45.toInt(), 0x600bde29, 0xf3971ace.toInt(),
        0xf37b0a6b.toInt(), 0x7041495b, 0x70b707ab, 0x06beffbb, 0x4206051f, 0xe13c4ee3.toInt(),
        0xc1a78327.toInt(), 0x91aa067c.toInt(), 0x8295f72a.toInt(), 0x732917a6, 0x1d871b4d, 0x4048f136,
        0xf1840e7e.toInt(), 0x6a6048c1, 0x696cb71a, 0x7ff501c3, 0x0fc6310b, 0x57e0f83d,
        0x8cc26e74.toInt(), 0x11a525a2, 0x946934c7.toInt(), 0x7cd888f0, 0x8f9d8604.toInt(), 0x4f86e73b,
        0x04520316, 0xdeeea20c.toInt(), 0xf1def496.toInt(), 0x67687288, 0xf540c5b2.toInt(), 0x22401484,
        0x3478658a, 0xc2385746.toInt(), 0x01979c2c, 0x5dad73c8, 0x0321f58b, 0xf0fedbee.toInt(),
        0x92826ddf.toInt(), 0x284bec73, 0x5b1a1975, 0x03df1e11, 0x20963e01, 0xa17cf12b.toInt(),
        0x740d776e, 0xa7a6bf3c.toInt(), 0x01b5cce4, 0x1118aa76, 0xfc6fac0a.toInt(), 0xce927e9b.toInt(),
        0x00bf2567, 0x806f216c.toInt(), 0xbca69056.toInt(), 0x795bd3e9, 0xc9dc4557.toInt(), 0x8929b6c2.toInt(),
        0x789d52ec, 0x3f3fbf40, 0xb9197368.toInt(), 0xa38c15b5.toInt(), 0xc3b44fa8.toInt(), 0xca8333b0.toInt(),
        0xb7e8d590.toInt(), 0xbe807feb.toInt(), 0xbf5f8360.toInt(), 0xd99e2f5c.toInt(), 0x372928e1, 0x7c757c4c,
        0x0db5b154, 0xc01ede02.toInt(), 0x1fc86e78, 0x1f3985be, 0xb4805c77.toInt(), 0x00c880fa,
        0x974c1b12.toInt(), 0x35ab0214, 0xb2dc840d.toInt(), 0x5b00ae37, 0xd313b026.toInt(), 0xb260969d.toInt(),
        0x7f4c8879, 0x1734c4d3, 0x49068631, 0xb9f6a021.toInt(), 0x6b863e6f, 0xcee5debf.toInt(),
        0x29f8c9fb, 0x53dd6880, 0x72b61223, 0x1f67a9fd, 0x0a0f6993, 0x13e59119,
        0x11cca12e, 0xfe6b6766.toInt(), 0x16b6effc, 0x97918fc4.toInt(), 0xc2b8a563.toInt(), 0x94f2f741.toInt(),
        0x0bfa8c9a, 0xd1537ae8.toInt(), 0xc1da349c.toInt(), 0x873c60ca.toInt(), 0x95005b85.toInt(), 0x9b5c080e.toInt(),
        0xbc8abbd9.toInt(), 0xe1eab1d2.toInt(), 0x6dac9070, 0x4ea9ebf1, 0xe0cf30d4.toInt(), 0x1ef5bd7b,
        0xd161043e.toInt(), 0x5d2fa2e2, 0xff5d3cae.toInt(), 0x86ed9f87.toInt(), 0x2aa1daa1, 0xbd731a34.toInt(),
        0x9e8f4b22.toInt(), 0xb1c2c67a.toInt(), 0xc21758c9.toInt(), 0xa182215d.toInt(), 0xccb01948.toInt(), 0x8d168df7.toInt(),
        0x04238cfe, 0x368c3dbc, 0x0aeadca5, 0xbad21c24.toInt(), 0x0a71fee5, 0x9fc5d872.toInt(),
        0x54c152c6, 0xfc329483.toInt(), 0x6783384a, 0xeddb3e1c.toInt(), 0x65f90e30, 0x884ad098.toInt(),
        0xce81675a.toInt(), 0x4b372f7d, 0x68bf9a39, 0x43445f1e, 0x40f8d8cb, 0x90d5acb6.toInt(),
        0x4cd07282, 0x349eeb06, 0x0c9d5332, 0x520b24ef, 0x80020447.toInt(), 0x67976491,
        0x2f931ca3, 0xfe9b0535.toInt(), 0xfcd30220.toInt(), 0x61a9e6cc, 0xa487d8d7.toInt(), 0x3f7c5dd1,
        0x7d0127c5, 0x48f51d15, 0x60dea871, 0xc9a91cb7.toInt(), 0x58b53bb3, 0x9d5e0b2d.toInt(),
        0x624a78b4, 0x30dbee1b, 0x9bdf22e7.toInt(), 0x1df5c299, 0x2d5643a7, 0xf4dd35ff.toInt(),
        0x03ca8fd6, 0x53b47ed8, 0x6f2c19aa, 0xfeb0c1f4.toInt(), 0x49e54438, 0x2f2577e6,
        0xbf876969.toInt(), 0x72440ea9, 0xfa0bafb8.toInt(), 0x74f5b3a0, 0x7dd357cd, 0x89ce1358.toInt(),
        0x6ef2cdda, 0x1e7767f3, 0xa6be9fdb.toInt(), 0x4f5f88f8, 0xba994a3a.toInt(), 0x08ca6b65,
        0xe0893818.toInt(), 0x9e00a16a.toInt(), 0xf42bfc8f.toInt(), 0x9972eedc.toInt(), 0x749c8b51, 0x32c05f5e,
        0xd706805f.toInt(), 0x6bfbb7cf, 0xd9210a10.toInt(), 0x31a1db97, 0x923a9559.toInt(), 0x37a7a1f6,
        0x059f8861, 0xca493e62.toInt(), 0x65157e81, 0x8f6467dd.toInt(), 0xab85ff9f.toInt(), 0x9331aff2.toInt(),
        0x8616b9f5.toInt(), 0xedbd5695.toInt(), 0xee7e29b1.toInt(), 0x313ac44f, 0xb903112f.toInt(), 0x432ef649,
        0xdc0a36c0.toInt(), 0x61cf2bba, 0x81474925.toInt(), 0xa8b6c7ad.toInt(), 0xee5931de.toInt(), 0xb2f8158d.toInt(),
        0x59fb7409, 0x2e3dfaed, 0x9af25a3f.toInt(), 0xe1fed4d5.toInt()
    )

    private val BEST_TRIG_TAB = arrayOf(
        intArrayOf(550, 900, 800, 700, 500, 350, 300, 200, 180, 180, 160),
        intArrayOf(110, 550, 900, 800, 550, 400, 350, 250, 140, 160, 140),
        intArrayOf(100, 120, 550, 900, 700, 500, 400, 300, 220, 250, 160)
    )

    private class QuicFamily(val bpc: Int, limit: Int) {
        val bpcMask: Int = (1 shl bpc) - 1
        val nGRcodewords = IntArray(bpc)
        val notGRcwlen = IntArray(bpc)
        val notGRprefixmask = LongArray(bpc)
        val notGRsuffixlen = IntArray(bpc)
        val xlatU2L = IntArray(1 shl bpc)
        val xlatL2U = IntArray(1 shl bpc)

        init {
            for (l in 0 until bpc) {
                var altPrefixLen = limit - bpc
                val maxPrefix = BPP_MASK[bpc - l]
                if (altPrefixLen > maxPrefix) altPrefixLen = maxPrefix
                val altCodewords = (BPP_MASK[bpc] + 1) - (altPrefixLen shl l)
                nGRcodewords[l] = altPrefixLen shl l
                val suffixLen = ceilLog2(altCodewords.coerceAtLeast(1))
                notGRsuffixlen[l] = suffixLen
                notGRcwlen[l] = altPrefixLen + suffixLen
                notGRprefixmask[l] = BPP_MASK[32 - altPrefixLen].toLong() and 0xFFFFFFFFL
            }
            val mask = BPP_MASK[bpc]
            val half = mask ushr 1
            for (s in 0..mask) {
                xlatU2L[s] = if (s <= half) s shl 1 else ((mask - s) shl 1) + 1
                xlatL2U[s] = if ((s and 1) != 0) mask - (s ushr 1) else s ushr 1
            }
        }

        fun golombCodeLen(n: Int, l: Int): Int {
            return if (n < nGRcodewords[l]) {
                (n ushr l) + 1 + l
            } else {
                notGRcwlen[l]
            }
        }

        private fun ceilLog2(v: Int): Int {
            if (v <= 1) return 0
            return 32 - Integer.numberOfLeadingZeros(v - 1)
        }
    }

    private class QuicModel(bpc: Int) {
        val levels: Int = 1 shl bpc
        val repFirst: Int
        val firstSize: Int
        val repNext: Int
        val mulSize: Int
        val bucketCount: Int

        init {
            when (DEF_EVOL) {
                1 -> { repFirst = 3; firstSize = 1; repNext = 2; mulSize = 2 }
                3 -> { repFirst = 1; firstSize = 1; repNext = 1; mulSize = 2 }
                5 -> { repFirst = 1; firstSize = 1; repNext = 1; mulSize = 4 }
                else -> { repFirst = 1; firstSize = 1; repNext = 1; mulSize = 2 }
            }
            var nBuckets = 0
            var bend = 0
            var repCntr = repFirst + 1
            var bsize = firstSize
            do {
                val bstart = if (nBuckets != 0) bend + 1 else 0
                if (--repCntr == 0) {
                    repCntr = repNext
                    bsize *= mulSize
                }
                bend = bstart + bsize - 1
                if (bend + bsize >= levels) bend = levels - 1
                nBuckets++
            } while (bend < levels - 1)
            bucketCount = nBuckets
        }
    }

    private val FAMILY_8BPC = QuicFamily(8, DEF_MAX_CLEN)
    private val FAMILY_5BPC = QuicFamily(5, DEF_MAX_CLEN)
    private val MODEL_8BPC = QuicModel(8)
    private val MODEL_5BPC = QuicModel(5)

    private class QuicBucket(numCounters: Int) {
        val counters = IntArray(numCounters)
        var bestcode: Int = numCounters - 1

        fun updateModel(state: QuicCommonState, curval: Int, family: QuicFamily) {
            var bestCode = family.bpc - 1
            var bestCodeLen = counters[bestCode] + family.golombCodeLen(curval, bestCode)
            counters[bestCode] = bestCodeLen
            for (i in family.bpc - 2 downTo 0) {
                val ithCodeLen = counters[i] + family.golombCodeLen(curval, i)
                counters[i] = ithCodeLen
                if (ithCodeLen < bestCodeLen) {
                    bestCode = i
                    bestCodeLen = ithCodeLen
                }
            }
            bestcode = bestCode
            if (bestCodeLen > state.wmTrigger) {
                for (i in 0 until family.bpc) {
                    counters[i] = counters[i] ushr 1
                }
            }
        }
    }

    private class QuicCommonState {
        var waitcnt: Int = 0
        var tabrandSeed: Int = 0xFF
        var wmTrigger: Int = 0
        var wmidx: Int = 0
        var wmileft: Int = DEF_WMI_NEXT
        var melcstate: Int = 0
        var melclen: Int = J[0]
        var melcorder: Int = 1 shl J[0]

        init {
            setWmTrigger()
        }

        fun setWmTrigger() {
            val wm = minOf(wmidx, 10)
            wmTrigger = BEST_TRIG_TAB[DEF_EVOL / 2][wm]
        }

        fun tabrand(): Int {
            tabrandSeed = (tabrandSeed + 1) and 0xFF
            return TABRAND_CHAOS[tabrandSeed]
        }
    }

    private class QuicChannel(
        val family: QuicFamily,
        model: QuicModel,
        width: Int
    ) {
        val state = QuicCommonState()
        val bucketPointers: Array<QuicBucket>
        val correlateRow = IntArray(width)
        var correlateZero: Int = 0

        init {
            val buckets = Array(model.bucketCount) { QuicBucket(family.bpc) }
            val ptrs = arrayOfNulls<QuicBucket>(model.levels)
            var bend = 0
            var bnumber = 0
            var repCntr = model.repFirst + 1
            var bsize = model.firstSize
            do {
                val bstart = if (bnumber != 0) bend + 1 else 0
                if (--repCntr == 0) {
                    repCntr = model.repNext
                    bsize *= model.mulSize
                }
                bend = bstart + bsize - 1
                if (bend + bsize >= model.levels) bend = model.levels - 1
                val bucket = buckets[bnumber]
                for (i in bstart..bend) {
                    ptrs[i] = bucket
                }
                bnumber++
            } while (bend < model.levels - 1)
            @Suppress("UNCHECKED_CAST")
            bucketPointers = ptrs as Array<QuicBucket>
        }

        fun findBucket(valPrev: Int): QuicBucket =
            bucketPointers[valPrev and family.bpcMask]
    }

    private class QuicBitReader(private val data: ByteArray, startByteOffset: Int) {
        private var bytePos = startByteOffset
        var ioWord: Int = 0
        var ioNextWord: Int = 0
        var ioAvailableBits: Int = 0

        init {
            ioNextWord = readNextWord()
            ioWord = ioNextWord
            ioAvailableBits = 0
            // Advance into the first word just like quic_decode_begin after eating 5 32-bit header words
            if (startByteOffset > 0) {
                ioWord = readWordAt(startByteOffset)
                bytePos = startByteOffset + 4
                ioNextWord = readNextWord()
                ioAvailableBits = 32
            }
        }

        private fun readWordAt(offset: Int): Int {
            val b0 = if (offset < data.size) data[offset].toInt() and 0xFF else 0
            val b1 = if (offset + 1 < data.size) data[offset + 1].toInt() and 0xFF else 0
            val b2 = if (offset + 2 < data.size) data[offset + 2].toInt() and 0xFF else 0
            val b3 = if (offset + 3 < data.size) data[offset + 3].toInt() and 0xFF else 0
            return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
        }

        private fun readNextWord(): Int {
            val w = readWordAt(bytePos)
            bytePos += 4
            return w
        }

        fun eatBits(len: Int) {
            if (len <= 0) return
            ioWord = ioWord shl len
            val delta = ioAvailableBits - len
            if (delta >= 0) {
                ioAvailableBits = delta
                if (ioAvailableBits < 32) {
                    ioWord = ioWord or (ioNextWord ushr ioAvailableBits)
                }
            } else {
                val shift = -delta
                ioWord = ioWord or (ioNextWord shl shift)
                ioNextWord = readNextWord()
                ioAvailableBits = 32 - shift
                if (ioAvailableBits < 32) {
                    ioWord = ioWord or (ioNextWord ushr ioAvailableBits)
                }
            }
        }

        fun cntLZeroes(): Int {
            val w = ioWord
            return when {
                (w and 0xFF800000.toInt()) != 0 -> LZEROES[w ushr 24]
                (w and 0xFFFF8000.toInt()) != 0 -> 8 + LZEROES[(w ushr 16) and 0xFF]
                (w and 0xFFFFFF80.toInt()) != 0 -> 16 + LZEROES[(w ushr 8) and 0xFF]
                else -> 24 + LZEROES[w and 0xFF]
            }
        }

        fun golombDecode(l: Int, family: QuicFamily): Int {
            val word = ioWord
            val unsignedWord = word.toLong() and 0xFFFFFFFFL
            return if (unsignedWord > family.notGRprefixmask[l]) {
                val zeroprefix = cntLZeroes()
                val cwlen = zeroprefix + 1 + l
                val rc = (zeroprefix shl l) or (if (l > 0) (word ushr (32 - cwlen)) and BPP_MASK[l] else 0)
                eatBits(cwlen)
                rc
            } else {
                val cwlen = family.notGRcwlen[l]
                val rc = family.nGRcodewords[l] + ((word ushr (32 - cwlen)) and BPP_MASK[family.notGRsuffixlen[l]])
                eatBits(cwlen)
                rc
            }
        }

        fun decodeRun(state: QuicCommonState): Int {
            var runLen = 0
            while (true) {
                val x = ((ioWord.inv()) ushr 24) and 0xFF
                val temp = LZEROES[x]
                for (hits in 0 until temp) {
                    runLen += state.melcorder
                    if (state.melcstate < 31) {
                        state.melcstate++
                        state.melclen = J[state.melcstate]
                        state.melcorder = 1 shl state.melclen
                    }
                }
                if (temp != 8) {
                    eatBits(temp + 1)
                    break
                }
                eatBits(8)
            }
            if (state.melclen > 0) {
                runLen += (ioWord ushr (32 - state.melclen)) and BPP_MASK[state.melclen]
                eatBits(state.melclen)
            }
            if (state.melcstate > 0) {
                state.melcstate--
                state.melclen = J[state.melcstate]
                state.melcorder = 1 shl state.melclen
            }
            return runLen
        }
    }

    fun decodeQuic(quicBytes: ByteArray): SpiceDecodedImage? {
        if (quicBytes.size < 20) return null
        val reader = SpiceByteReader(quicBytes)
        val magic = reader.readInt32()
        if (magic != QUIC_MAGIC_LE) return null
        val version = reader.readInt32()
        if (version != 0) return null
        val type = reader.readInt32()
        val width = reader.readInt32()
        val height = reader.readInt32()
        if (width <= 0 || height <= 0 || width > 8192 || height > 8192) return null

        val bitReader = QuicBitReader(quicBytes, 20)
        val pixels = IntArray(width * height)

        return when (type) {
            QUIC_IMAGE_TYPE_RGB32, QUIC_IMAGE_TYPE_RGB24 -> {
                decodeRgbImage(bitReader, FAMILY_8BPC, MODEL_8BPC, width, height, pixels, hasAlpha = false)
                SpiceDecodedImage(width, height, pixels, hasAlpha = false)
            }
            QUIC_IMAGE_TYPE_RGBA -> {
                decodeRgbImage(bitReader, FAMILY_8BPC, MODEL_8BPC, width, height, pixels, hasAlpha = true)
                SpiceDecodedImage(width, height, pixels, hasAlpha = true)
            }
            QUIC_IMAGE_TYPE_RGB16 -> {
                decodeRgbImage(bitReader, FAMILY_5BPC, MODEL_5BPC, width, height, pixels, hasAlpha = false)
                SpiceDecodedImage(width, height, pixels, hasAlpha = false)
            }
            QUIC_IMAGE_TYPE_GRAY -> {
                decodeGrayImage(bitReader, width, height, pixels)
                SpiceDecodedImage(width, height, pixels, hasAlpha = false)
            }
            else -> null
        }
    }

    private fun decodeRgbImage(
        bits: QuicBitReader,
        family: QuicFamily,
        model: QuicModel,
        width: Int,
        height: Int,
        pixels: IntArray,
        hasAlpha: Boolean
    ) {
        val rgbState = QuicCommonState()
        val channels = Array(if (hasAlpha) 4 else 3) { QuicChannel(family, model, width) }
        val shiftTo8 = 8 - family.bpc

        var prevRgb = Array(3) { IntArray(width) }
        var curRgb = Array(3) { IntArray(width) }
        var prevAlpha = if (hasAlpha) IntArray(width) else null
        var curAlpha = if (hasAlpha) IntArray(width) else null

        // Row 0
        for (c in 0..2) channels[c].correlateZero = 0
        uncompressRgbRow0(bits, rgbState, channels, family, curRgb, width)
        if (hasAlpha) {
            channels[3].correlateZero = 0
            uncompressSingleRow0(bits, channels[3], family, curAlpha!!, width)
        }
        packRgbRow(curRgb, curAlpha, pixels, 0, width, shiftTo8, family.bpc)

        // Rows 1..height-1
        for (y in 1 until height) {
            val tmpRgb = prevRgb; prevRgb = curRgb; curRgb = tmpRgb
            for (c in 0..2) channels[c].correlateZero = channels[c].correlateRow[0]
            uncompressRgbRow(bits, rgbState, channels, family, prevRgb, curRgb, width)

            if (hasAlpha) {
                val tmpA = prevAlpha; prevAlpha = curAlpha; curAlpha = tmpA
                channels[3].correlateZero = channels[3].correlateRow[0]
                uncompressSingleRow(bits, channels[3], family, prevAlpha!!, curAlpha!!, width)
            }
            packRgbRow(curRgb, curAlpha, pixels, y * width, width, shiftTo8, family.bpc)
        }
    }

    private fun decodeGrayImage(
        bits: QuicBitReader,
        width: Int,
        height: Int,
        pixels: IntArray
    ) {
        val ch = QuicChannel(FAMILY_8BPC, MODEL_8BPC, width)
        var prevRow = IntArray(width)
        var curRow = IntArray(width)

        ch.correlateZero = 0
        uncompressSingleRow0(bits, ch, FAMILY_8BPC, curRow, width)
        for (col in 0 until width) {
            val v = curRow[col] and 0xFF
            pixels[col] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }

        for (y in 1 until height) {
            val tmp = prevRow; prevRow = curRow; curRow = tmp
            ch.correlateZero = ch.correlateRow[0]
            uncompressSingleRow(bits, ch, FAMILY_8BPC, prevRow, curRow, width)
            val rowOffset = y * width
            for (col in 0 until width) {
                val v = curRow[col] and 0xFF
                pixels[rowOffset + col] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
        }
    }

    private fun uncompressRgbRow0(
        bits: QuicBitReader,
        state: QuicCommonState,
        channels: Array<QuicChannel>,
        family: QuicFamily,
        curRow: Array<IntArray>,
        totalWidth: Int
    ) {
        var pos = 0
        var remaining = totalWidth
        while (DEF_WMI_MAX > state.wmidx && state.wmileft <= remaining) {
            if (state.wmileft > 0) {
                uncompressRgbRow0Seg(bits, state, channels, family, curRow, pos, pos + state.wmileft, BPP_MASK[state.wmidx])
                pos += state.wmileft
                remaining -= state.wmileft
            }
            state.wmidx++
            state.setWmTrigger()
            state.wmileft = DEF_WMI_NEXT
        }
        if (remaining > 0) {
            uncompressRgbRow0Seg(bits, state, channels, family, curRow, pos, pos + remaining, BPP_MASK[state.wmidx])
            if (DEF_WMI_MAX > state.wmidx) state.wmileft -= remaining
        }
    }

    private fun uncompressRgbRow0Seg(
        bits: QuicBitReader,
        state: QuicCommonState,
        channels: Array<QuicChannel>,
        family: QuicFamily,
        curRow: Array<IntArray>,
        start: Int,
        end: Int,
        waitMask: Int
    ) {
        val bpcMask = family.bpcMask
        var i = start
        var stopIdx: Int
        if (i == 0) {
            for (c in 0..2) {
                val ch = channels[c]
                val rc = bits.golombDecode(ch.findBucket(ch.correlateZero).bestcode, family)
                ch.correlateRow[0] = rc
                curRow[c][0] = family.xlatL2U[rc and bpcMask] and bpcMask
            }
            if (state.waitcnt != 0) {
                state.waitcnt--
            } else {
                state.waitcnt = state.tabrand() and waitMask
                for (c in 0..2) {
                    val ch = channels[c]
                    ch.findBucket(ch.correlateZero).updateModel(state, ch.correlateRow[0], family)
                }
            }
            i++
            stopIdx = i + state.waitcnt
        } else {
            stopIdx = i + state.waitcnt
        }

        while (stopIdx < end) {
            while (i <= stopIdx) {
                for (c in 0..2) {
                    val ch = channels[c]
                    val rc = bits.golombDecode(ch.findBucket(ch.correlateRow[i - 1]).bestcode, family)
                    ch.correlateRow[i] = rc
                    curRow[c][i] = (family.xlatL2U[rc and bpcMask] + curRow[c][i - 1]) and bpcMask
                }
                i++
            }
            for (c in 0..2) {
                val ch = channels[c]
                ch.findBucket(ch.correlateRow[stopIdx - 1]).updateModel(state, ch.correlateRow[stopIdx], family)
            }
            stopIdx = i + (state.tabrand() and waitMask)
        }

        while (i < end) {
            for (c in 0..2) {
                val ch = channels[c]
                val rc = bits.golombDecode(ch.findBucket(ch.correlateRow[i - 1]).bestcode, family)
                ch.correlateRow[i] = rc
                curRow[c][i] = (family.xlatL2U[rc and bpcMask] + curRow[c][i - 1]) and bpcMask
            }
            i++
        }
        state.waitcnt = stopIdx - end
    }

    private fun uncompressRgbRow(
        bits: QuicBitReader,
        state: QuicCommonState,
        channels: Array<QuicChannel>,
        family: QuicFamily,
        prevRow: Array<IntArray>,
        curRow: Array<IntArray>,
        totalWidth: Int
    ) {
        var pos = 0
        var remaining = totalWidth
        while (DEF_WMI_MAX > state.wmidx && state.wmileft <= remaining) {
            if (state.wmileft > 0) {
                uncompressRgbRowSeg(bits, state, channels, family, prevRow, curRow, pos, pos + state.wmileft)
                pos += state.wmileft
                remaining -= state.wmileft
            }
            state.wmidx++
            state.setWmTrigger()
            state.wmileft = DEF_WMI_NEXT
        }
        if (remaining > 0) {
            uncompressRgbRowSeg(bits, state, channels, family, prevRow, curRow, pos, pos + remaining)
            if (DEF_WMI_MAX > state.wmidx) state.wmileft -= remaining
        }
    }

    private fun uncompressRgbRowSeg(
        bits: QuicBitReader,
        state: QuicCommonState,
        channels: Array<QuicChannel>,
        family: QuicFamily,
        prevRow: Array<IntArray>,
        curRow: Array<IntArray>,
        start: Int,
        end: Int
    ) {
        val waitMask = BPP_MASK[state.wmidx]
        val bpcMask = family.bpcMask
        var i = start
        var runIndex = 0
        var stopIdx: Int

        if (i == 0) {
            for (c in 0..2) {
                val ch = channels[c]
                val rc = bits.golombDecode(ch.findBucket(ch.correlateZero).bestcode, family)
                ch.correlateRow[0] = rc
                curRow[c][0] = (family.xlatL2U[rc and bpcMask] + prevRow[c][0]) and bpcMask
            }
            if (state.waitcnt != 0) {
                state.waitcnt--
            } else {
                state.waitcnt = state.tabrand() and waitMask
                for (c in 0..2) {
                    val ch = channels[c]
                    ch.findBucket(ch.correlateZero).updateModel(state, ch.correlateRow[0], family)
                }
            }
            i++
            stopIdx = i + state.waitcnt
        } else {
            stopIdx = i + state.waitcnt
        }

        while (true) {
            var didRun = false
            while (stopIdx < end && !didRun) {
                while (i <= stopIdx && !didRun) {
                    if (prevRow[0][i - 1] == prevRow[0][i] &&
                        prevRow[1][i - 1] == prevRow[1][i] &&
                        prevRow[2][i - 1] == prevRow[2][i] &&
                        runIndex != i && i > 2 &&
                        curRow[0][i - 1] == curRow[0][i - 2] &&
                        curRow[1][i - 1] == curRow[1][i - 2] &&
                        curRow[2][i - 1] == curRow[2][i - 2]
                    ) {
                        state.waitcnt = stopIdx - i
                        runIndex = i
                        val runEnd = minOf(i + bits.decodeRun(state), end)
                        val r0 = curRow[0][i - 1]
                        val g0 = curRow[1][i - 1]
                        val b0 = curRow[2][i - 1]
                        while (i < runEnd) {
                            curRow[0][i] = r0
                            curRow[1][i] = g0
                            curRow[2][i] = b0
                            i++
                        }
                        if (i == end) return
                        stopIdx = i + state.waitcnt
                        didRun = true
                        break
                    }
                    for (c in 0..2) {
                        val ch = channels[c]
                        val rc = bits.golombDecode(ch.findBucket(ch.correlateRow[i - 1]).bestcode, family)
                        ch.correlateRow[i] = rc
                        val pred = (curRow[c][i - 1] + prevRow[c][i]) ushr 1
                        curRow[c][i] = (family.xlatL2U[rc and bpcMask] + pred) and bpcMask
                    }
                    i++
                }
                if (didRun) break
                for (c in 0..2) {
                    val ch = channels[c]
                    ch.findBucket(ch.correlateRow[stopIdx - 1]).updateModel(state, ch.correlateRow[stopIdx], family)
                }
                stopIdx = i + (state.tabrand() and waitMask)
            }

            while (i < end && !didRun) {
                if (prevRow[0][i - 1] == prevRow[0][i] &&
                    prevRow[1][i - 1] == prevRow[1][i] &&
                    prevRow[2][i - 1] == prevRow[2][i] &&
                    runIndex != i && i > 2 &&
                    curRow[0][i - 1] == curRow[0][i - 2] &&
                    curRow[1][i - 1] == curRow[1][i - 2] &&
                    curRow[2][i - 1] == curRow[2][i - 2]
                ) {
                    state.waitcnt = stopIdx - i
                    runIndex = i
                    val runEnd = minOf(i + bits.decodeRun(state), end)
                    val r0 = curRow[0][i - 1]
                    val g0 = curRow[1][i - 1]
                    val b0 = curRow[2][i - 1]
                    while (i < runEnd) {
                        curRow[0][i] = r0
                        curRow[1][i] = g0
                        curRow[2][i] = b0
                        i++
                    }
                    if (i == end) return
                    stopIdx = i + state.waitcnt
                    didRun = true
                    break
                }
                for (c in 0..2) {
                    val ch = channels[c]
                    val rc = bits.golombDecode(ch.findBucket(ch.correlateRow[i - 1]).bestcode, family)
                    ch.correlateRow[i] = rc
                    val pred = (curRow[c][i - 1] + prevRow[c][i]) ushr 1
                    curRow[c][i] = (family.xlatL2U[rc and bpcMask] + pred) and bpcMask
                }
                i++
            }

            if (!didRun) {
                state.waitcnt = stopIdx - end
                return
            }
        }
    }

    private fun uncompressSingleRow0(
        bits: QuicBitReader,
        channel: QuicChannel,
        family: QuicFamily,
        curRow: IntArray,
        totalWidth: Int
    ) {
        val state = channel.state
        var pos = 0
        var remaining = totalWidth
        while (DEF_WMI_MAX > state.wmidx && state.wmileft <= remaining) {
            if (state.wmileft > 0) {
                uncompressSingleRow0Seg(bits, channel, family, curRow, pos, pos + state.wmileft, BPP_MASK[state.wmidx])
                pos += state.wmileft
                remaining -= state.wmileft
            }
            state.wmidx++
            state.setWmTrigger()
            state.wmileft = DEF_WMI_NEXT
        }
        if (remaining > 0) {
            uncompressSingleRow0Seg(bits, channel, family, curRow, pos, pos + remaining, BPP_MASK[state.wmidx])
            if (DEF_WMI_MAX > state.wmidx) state.wmileft -= remaining
        }
    }

    private fun uncompressSingleRow0Seg(
        bits: QuicBitReader,
        channel: QuicChannel,
        family: QuicFamily,
        curRow: IntArray,
        start: Int,
        end: Int,
        waitMask: Int
    ) {
        val state = channel.state
        val bpcMask = family.bpcMask
        var i = start
        var stopIdx: Int
        if (i == 0) {
            val rc = bits.golombDecode(channel.findBucket(channel.correlateZero).bestcode, family)
            channel.correlateRow[0] = rc
            curRow[0] = family.xlatL2U[rc and bpcMask] and bpcMask
            if (state.waitcnt != 0) {
                state.waitcnt--
            } else {
                state.waitcnt = state.tabrand() and waitMask
                channel.findBucket(channel.correlateZero).updateModel(state, channel.correlateRow[0], family)
            }
            i++
            stopIdx = i + state.waitcnt
        } else {
            stopIdx = i + state.waitcnt
        }

        while (stopIdx < end) {
            var pbucket: QuicBucket? = null
            while (i <= stopIdx) {
                pbucket = channel.findBucket(channel.correlateRow[i - 1])
                val rc = bits.golombDecode(pbucket.bestcode, family)
                channel.correlateRow[i] = rc
                curRow[i] = (family.xlatL2U[rc and bpcMask] + curRow[i - 1]) and bpcMask
                i++
            }
            pbucket?.updateModel(state, channel.correlateRow[stopIdx], family)
            stopIdx = i + (state.tabrand() and waitMask)
        }

        while (i < end) {
            val rc = bits.golombDecode(channel.findBucket(channel.correlateRow[i - 1]).bestcode, family)
            channel.correlateRow[i] = rc
            curRow[i] = (family.xlatL2U[rc and bpcMask] + curRow[i - 1]) and bpcMask
            i++
        }
        state.waitcnt = stopIdx - end
    }

    private fun uncompressSingleRow(
        bits: QuicBitReader,
        channel: QuicChannel,
        family: QuicFamily,
        prevRow: IntArray,
        curRow: IntArray,
        totalWidth: Int
    ) {
        val state = channel.state
        var pos = 0
        var remaining = totalWidth
        while (DEF_WMI_MAX > state.wmidx && state.wmileft <= remaining) {
            if (state.wmileft > 0) {
                uncompressSingleRowSeg(bits, channel, family, prevRow, curRow, pos, pos + state.wmileft)
                pos += state.wmileft
                remaining -= state.wmileft
            }
            state.wmidx++
            state.setWmTrigger()
            state.wmileft = DEF_WMI_NEXT
        }
        if (remaining > 0) {
            uncompressSingleRowSeg(bits, channel, family, prevRow, curRow, pos, pos + remaining)
            if (DEF_WMI_MAX > state.wmidx) state.wmileft -= remaining
        }
    }

    private fun uncompressSingleRowSeg(
        bits: QuicBitReader,
        channel: QuicChannel,
        family: QuicFamily,
        prevRow: IntArray,
        curRow: IntArray,
        start: Int,
        end: Int
    ) {
        val state = channel.state
        val waitMask = BPP_MASK[state.wmidx]
        val bpcMask = family.bpcMask
        var i = start
        var runIndex = 0
        var stopIdx: Int

        if (i == 0) {
            val rc = bits.golombDecode(channel.findBucket(channel.correlateZero).bestcode, family)
            channel.correlateRow[0] = rc
            curRow[0] = (family.xlatL2U[rc and bpcMask] + prevRow[0]) and bpcMask
            if (state.waitcnt != 0) {
                state.waitcnt--
            } else {
                state.waitcnt = state.tabrand() and waitMask
                channel.findBucket(channel.correlateZero).updateModel(state, channel.correlateRow[0], family)
            }
            i++
            stopIdx = i + state.waitcnt
        } else {
            stopIdx = i + state.waitcnt
        }

        while (true) {
            var didRun = false
            while (stopIdx < end && !didRun) {
                var pbucket: QuicBucket? = null
                while (i <= stopIdx && !didRun) {
                    if (prevRow[i - 1] == prevRow[i] &&
                        runIndex != i && i > 2 &&
                        curRow[i - 1] == curRow[i - 2]
                    ) {
                        state.waitcnt = stopIdx - i
                        runIndex = i
                        val runEnd = minOf(i + bits.decodeRun(state), end)
                        val v0 = curRow[i - 1]
                        while (i < runEnd) {
                            curRow[i] = v0
                            i++
                        }
                        if (i == end) return
                        stopIdx = i + state.waitcnt
                        didRun = true
                        break
                    }
                    pbucket = channel.findBucket(channel.correlateRow[i - 1])
                    val rc = bits.golombDecode(pbucket.bestcode, family)
                    channel.correlateRow[i] = rc
                    val pred = (curRow[i - 1] + prevRow[i]) ushr 1
                    curRow[i] = (family.xlatL2U[rc and bpcMask] + pred) and bpcMask
                    i++
                }
                if (didRun) break
                pbucket?.updateModel(state, channel.correlateRow[stopIdx], family)
                stopIdx = i + (state.tabrand() and waitMask)
            }

            while (i < end && !didRun) {
                if (prevRow[i - 1] == prevRow[i] &&
                    runIndex != i && i > 2 &&
                    curRow[i - 1] == curRow[i - 2]
                ) {
                    state.waitcnt = stopIdx - i
                    runIndex = i
                    val runEnd = minOf(i + bits.decodeRun(state), end)
                    val v0 = curRow[i - 1]
                    while (i < runEnd) {
                        curRow[i] = v0
                        i++
                    }
                    if (i == end) return
                    stopIdx = i + state.waitcnt
                    didRun = true
                    break
                }
                val rc = bits.golombDecode(channel.findBucket(channel.correlateRow[i - 1]).bestcode, family)
                channel.correlateRow[i] = rc
                val pred = (curRow[i - 1] + prevRow[i]) ushr 1
                curRow[i] = (family.xlatL2U[rc and bpcMask] + pred) and bpcMask
                i++
            }

            if (!didRun) {
                state.waitcnt = stopIdx - end
                return
            }
        }
    }

    private fun packRgbRow(
        curRgb: Array<IntArray>,
        curAlpha: IntArray?,
        pixels: IntArray,
        rowOffset: Int,
        width: Int,
        shiftTo8: Int,
        bpc: Int
    ) {
        if (bpc == 8) {
            val rRow = curRgb[0]
            val gRow = curRgb[1]
            val bRow = curRgb[2]
            if (curAlpha == null) {
                for (col in 0 until width) {
                    pixels[rowOffset + col] = (0xFF shl 24) or
                        ((rRow[col] and 0xFF) shl 16) or
                        ((gRow[col] and 0xFF) shl 8) or
                        (bRow[col] and 0xFF)
                }
            } else {
                for (col in 0 until width) {
                    pixels[rowOffset + col] = ((curAlpha[col] and 0xFF) shl 24) or
                        ((rRow[col] and 0xFF) shl 16) or
                        ((gRow[col] and 0xFF) shl 8) or
                        (bRow[col] and 0xFF)
                }
            }
        } else {
            val rRow = curRgb[0]
            val gRow = curRgb[1]
            val bRow = curRgb[2]
            for (col in 0 until width) {
                val r = expandChannel(rRow[col], shiftTo8, bpc)
                val g = expandChannel(gRow[col], shiftTo8, bpc)
                val b = expandChannel(bRow[col], shiftTo8, bpc)
                pixels[rowOffset + col] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }

    private fun expandChannel(value: Int, shift: Int, bpc: Int): Int {
        if (shift == 0) return value and 0xFF
        return ((value shl shift) or (value ushr (bpc - shift))) and 0xFF
    }
}
