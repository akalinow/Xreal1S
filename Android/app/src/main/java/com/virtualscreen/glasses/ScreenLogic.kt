package com.virtualscreen.glasses

import java.net.URLEncoder

/** How much of the view a window fills, for a size of 0..100. */
fun windowScale(size: Int) = 0.25f + 0.75f * size / 100f

/** Turns what the user typed into a web address, or a search if it does not look like one. */
fun toUrl(input: String): String {
    val t = input.trim()
    return when {
        t.startsWith("http://", true) || t.startsWith("https://", true) -> t
        t.isNotEmpty() && t.none { it.isWhitespace() } && ('.' in t || t.startsWith("localhost")) -> "https://$t"
        else -> "https://www.google.com/search?q=" + URLEncoder.encode(t, "UTF-8")
    }
}
