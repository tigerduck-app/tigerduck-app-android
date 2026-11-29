package org.ntust.app.tigerduck.weblogin.map

import java.io.IOException
import java.io.InputStream

/** One outline: [points] holds longitude, latitude pairs in degrees, and closes on its first. */
class MapRing(val kind: Kind, val points: FloatArray) {
    enum class Kind {
        /** A country, on the world's and East Asia's maps. */
        LAND,

        /** One of Taiwan's counties and cities, whose edges are its borders. */
        COUNTY,

        /** A neighbor's coast, around Taiwan. */
        NEIGHBOR,

        /**
         * An island of Taiwan's with no county border, drawn as Taiwan's land: on Taiwan's map one no
         * county ring holds, Matsu's among them, and on the others each of Taiwan's, the main one too.
         */
        ISLAND,
        ;

        /** Taiwan's own land, in Taiwan's color on every map, and drawn last, over any neighbor's coast. */
        val isTaiwan: Boolean get() = this == COUNTY || this == ISLAND
    }

    val size: Int get() = points.size / 2
}

/**
 * The outlines the sign-in page's map draws, read from the app's own assets alone: Natural Earth's
 * public-domain data, turned into the `.tdmap` files in `assets/maps` by `tools/maps/build_web_login_maps.py`,
 * which describes the format. Nothing here, or in what draws it, goes to the network.
 */
object WebLoginMapData {
    const val WORLD_ASSET = "maps/world.tdmap"
    const val TAIWAN_ASSET = "maps/taiwan.tdmap"
    const val EAST_ASIA_ASSET = "maps/east_asia.tdmap"

    /** [area]'s asset. */
    fun assetOf(area: MapArea): String = when (area) {
        MapArea.TAIWAN -> TAIWAN_ASSET
        MapArea.EAST_ASIA -> EAST_ASIA_ASSET
        MapArea.WORLD -> WORLD_ASSET
    }

    /** The rings in [input]; throws an [IOException] for a file that is not one of ours. */
    fun read(input: InputStream): List<MapRing> = Reader(input.readBytes()).rings()

    private class Reader(private val bytes: ByteArray) {
        private var at = 0

        fun rings(): List<MapRing> {
            if (bytes.size < MAGIC.size || !MAGIC.indices.all { bytes[it] == MAGIC[it] }) throw IOException("not a map")
            at = MAGIC.size
            val scale = varint().takeIf { it > 0 }?.toFloat() ?: throw IOException("no scale")
            val count = varint().takeIf { it <= bytes.size } ?: throw IOException("bad ring count")
            return List(count) {
                val kind = MapRing.Kind.entries.getOrNull(byte()) ?: throw IOException("unknown ring kind")
                val size = varint()
                if (size < 3 || size > bytes.size) throw IOException("bad ring")
                val points = FloatArray(size * 2)
                var x = 0
                var y = 0
                for (i in 0 until size) {
                    x += zigzag(varint())
                    y += zigzag(varint())
                    points[2 * i] = x / scale
                    points[2 * i + 1] = y / scale
                }
                MapRing(kind, points)
            }.also { if (at != bytes.size) throw IOException("trailing bytes") }
        }

        private fun byte(): Int {
            if (at >= bytes.size) throw IOException("map cut short")
            return bytes[at++].toInt() and 0xFF
        }

        private fun varint(): Int {
            var value = 0L
            var shift = 0
            while (true) {
                val byte = byte()
                value = value or ((byte and 0x7F).toLong() shl shift)
                if (byte and 0x80 == 0) break
                shift += 7
                if (shift > 28) throw IOException("varint too long")
            }
            if (value > Int.MAX_VALUE) throw IOException("varint too large")
            return value.toInt()
        }

        private fun zigzag(value: Int): Int = (value ushr 1) xor -(value and 1)
    }

    private val MAGIC = "TDM1".toByteArray(Charsets.US_ASCII)
}
