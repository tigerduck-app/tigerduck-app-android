package org.ntust.app.tigerduck.weblogin.map

/**
 * What the map draws under its dot and what over it. Every outline goes under the dot. For a
 * sign-in from somewhere other than Taiwan, Taiwan's outlines are drawn again over it, so a dot
 * beside Kinmen or Matsu never hides any of Taiwan's land; a sign-in from Taiwan keeps its dot on top.
 */
object WebLoginMapLayers {
    fun <T> split(outlines: List<T>, isTaiwan: (T) -> Boolean, fromTaiwan: Boolean): Pair<List<T>, List<T>> =
        outlines to if (fromTaiwan) emptyList() else outlines.filter(isTaiwan)
}
