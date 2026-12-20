package com.dolov07kbr.dfiptv07.data

/**
 * Устойчивый парсер M3U/M3U8: понимает #EXTINF с атрибутами
 * (group-title, tvg-logo, tvg-id), #EXTGRP, пропускает мусор и дубликаты.
 */
object M3uParser {

    private val groupPattern = Regex("group-title=\"([^\"]*)\"", RegexOption.IGNORE_CASE)
    private val logoPattern = Regex("tvg-logo=\"([^\"]*)\"", RegexOption.IGNORE_CASE)
    private val idPattern = Regex("tvg-id=\"([^\"]*)\"", RegexOption.IGNORE_CASE)

    fun parse(playlistId: String, text: String): List<Channel> {
        val out = ArrayList<Channel>(1024)
        val seen = HashSet<String>()
        var name = ""
        var group: String? = null
        var logo: String? = null
        var tvgId: String? = null
        var extgrp: String? = null
        var pending = false
        var userAgent: String? = null
        var referrer: String? = null

        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXTINF", true) -> {
                    userAgent = null
                    referrer = null
                    val comma = metadataEnd(line)
                    name = if (comma >= 0) line.substring(comma + 1).trim() else ""
                    if (name.isEmpty()) name = "Канал"
                    group = attr(line, groupPattern)
                    logo = attr(line, logoPattern)?.ifBlank { null }
                    tvgId = attr(line, idPattern)?.ifBlank { null }
                    pending = true
                }
                line.startsWith("#EXTVLCOPT:", true) && pending -> {
                    // Никогда не передаём произвольные VLC-опции из плейлиста.
                    val option = line.substringAfter(':')
                    val value = safeHeader(option.substringAfter('=', ""))
                    when (option.substringBefore('=').trim().lowercase()) {
                        "http-user-agent" -> userAgent = value
                        "http-referrer" -> referrer = value
                    }
                }
                line.startsWith("#EXTGRP:", true) -> {
                    extgrp = line.substringAfter(':', "").trim().ifBlank { null }
                }
                line.startsWith("#") -> {
                    // заголовки/комментарии — игнорируем
                }
                else -> {
                    if (!pending) {
                        // строка-URL без EXTINF: всё равно показываем
                        name = line.substringAfterLast('/').ifBlank { "Канал" }
                    }
                    val url = line
                    if (seen.add(url)) {
                        out += Channel(
                            id = "$playlistId|$url",
                            name = name,
                            url = url,
                            group = group ?: extgrp ?: "Без категории",
                            logo = logo,
                            tvgId = tvgId,
                            playlistId = playlistId,
                            userAgent = userAgent,
                            referrer = referrer,
                        )
                    }
                    pending = false
                    name = ""
                    group = null
                    logo = null
                    tvgId = null
                    userAgent = null
                    referrer = null
                }
            }
        }
        return out
    }

    private fun safeHeader(value: String): String? = value.trim()
        .takeIf { it.isNotEmpty() && it.length <= 1024 && it.none { c -> c == '\r' || c == '\n' || c == '\u0000' } }

    private fun metadataEnd(line: String): Int {
        var quoted = false
        line.forEachIndexed { index, char ->
            if (char == '"') quoted = !quoted
            else if (char == ',' && !quoted) return index
        }
        return -1
    }

    private fun attr(line: String, pattern: Regex): String? =
        pattern.find(line)?.groupValues?.get(1)
}
