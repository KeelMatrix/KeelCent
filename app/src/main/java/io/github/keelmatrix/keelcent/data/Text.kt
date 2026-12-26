package io.github.keelmatrix.keelcent.data

// Storage limits use UTF-16 units. Never leave half an emoji at a field boundary.
internal fun String.textPrefix(limit: Int): String {
    val end = minOf(length, limit)
    return substring(0, if (end > 0 && this[end - 1].isHighSurrogate()) end - 1 else end)
}
