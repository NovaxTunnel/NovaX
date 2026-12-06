package android.util

/** Tiny desktop shim so the Android parser (LinkParser) is reused unchanged on Windows. */
object Base64 {
    const val DEFAULT = 0
    const val NO_PADDING = 1
    const val NO_WRAP = 2
    const val URL_SAFE = 8

    fun decode(s: String, flags: Int): ByteArray {
        var t = s.filterNot { it.isWhitespace() }.replace('-', '+').replace('_', '/').trimEnd('=')
        while (t.length % 4 != 0) t += "="
        return java.util.Base64.getDecoder().decode(t)
    }

    fun encodeToString(b: ByteArray, flags: Int): String {
        var enc = if (flags and URL_SAFE != 0) java.util.Base64.getUrlEncoder() else java.util.Base64.getEncoder()
        if (flags and NO_PADDING != 0) enc = enc.withoutPadding()
        return enc.encodeToString(b)
    }
}
