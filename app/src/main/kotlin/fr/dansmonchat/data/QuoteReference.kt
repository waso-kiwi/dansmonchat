package fr.dansmonchat.data

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

internal sealed interface QuoteReference {
    data class Number(val value: Long) : QuoteReference
    data class Slug(val value: String) : QuoteReference
}

internal fun parseQuoteReference(input: String): QuoteReference? {
    val text = input.trim()
    if (text.matches(Regex("#?[0-9]+"))) {
        val number = text.removePrefix("#").toLongOrNull() ?: return null
        return number.takeIf { it > 0 }?.let(QuoteReference::Number)
    }
    val uri = httpsUri(text) ?: return null
    if (!uri.host.equals("danstonchat.com", true) && !uri.host.equals("www.danstonchat.com", true)) return null
    val path = uri.rawPath ?: return null
    if (!path.startsWith("/quote/") || !path.endsWith(".html")) return null
    val slug = path.substring(7, path.length - 5)
    if (slug.isEmpty() || slug.length > 768) return null
    val bytes = ByteArrayOutputStream()
    var index = 0
    while (index < slug.length) {
        val char = slug[index]
        if (char == '%') {
            if (index + 2 >= slug.length) return null
            val byte = slug.substring(index + 1, index + 3).toIntOrNull(16) ?: return null
            bytes.write(byte)
            index += 3
        } else {
            val codePoint = slug.codePointAt(index)
            bytes.write(String(Character.toChars(codePoint)).toByteArray(Charsets.UTF_8))
            index += Character.charCount(codePoint)
        }
    }
    val decoded = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
    } catch (_: java.nio.charset.CharacterCodingException) { return null }
    if (bytes.size() > 255 || decoded.any { it == '/' || it == '\\' || it == '%' || it.isISOControl() || it.isWhitespace() }) return null
    val canonical = buildString {
        for (byte in bytes.toByteArray()) {
            val value = byte.toInt() and 0xff
            if (value in 0x30..0x39 || value in 0x41..0x5a || value in 0x61..0x7a || value == 45 || value == 95) {
                append(value.toChar())
            } else {
                append('%')
                append("0123456789abcdef"[value shr 4])
                append("0123456789abcdef"[value and 15])
            }
        }
    }
    return QuoteReference.Slug(canonical)
}

internal fun canonicalQuoteUrl(value: String): String? =
    (parseQuoteReference(value) as? QuoteReference.Slug)?.let { "https://danstonchat.com/quote/${it.value}.html" }
