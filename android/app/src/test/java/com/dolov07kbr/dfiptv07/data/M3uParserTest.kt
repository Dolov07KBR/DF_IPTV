package com.dolov07kbr.dfiptv07.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class M3uParserTest {
    @Test
    fun parsesDashStreamAndMetadata() {
        val channels = M3uParser.parse("07", """
            #EXTM3U
            #EXTINF:-1 group-title="Общественные" tvg-logo="https://example.test/logo.png" tvg-id="first",Первый HD
            https://example.test/live.mpd
        """.trimIndent())

        assertEquals(1, channels.size)
        val channel = channels.single()
        assertEquals("07|https://example.test/live.mpd", channel.id)
        assertEquals("07", channel.playlistId)
        assertEquals("Первый HD", channel.name)
        assertEquals("Общественные", channel.group)
        assertEquals("https://example.test/logo.png", channel.logo)
        assertEquals("first", channel.tvgId)
    }

    @Test
    fun skipsDuplicateUrlsAndClearsPreviousMetadata() {
        val channels = M3uParser.parse("07", """
            #EXTINF:-1 group-title="Новости" tvg-logo="https://example.test/one.png",Один
            https://example.test/one.m3u8
            #EXTINF:-1,Дубликат
            https://example.test/one.m3u8
            #EXTINF:-1,Два
            https://example.test/two.m3u8
        """.trimIndent())

        assertEquals(2, channels.size)
        assertEquals("Новости", channels[0].group)
        assertEquals("Без категории", channels[1].group)
        assertNull(channels[1].logo)
    }

    @Test
    fun supportsGroupTagsAndUrlWithoutExtinf() {
        val channels = M3uParser.parse("custom", """
            #EXTGRP:Музыка
            #EXTINF:-1,Радио
            https://example.test/radio
            https://example.test/another
        """.trimIndent())

        assertEquals(listOf("Радио", "another"), channels.map { it.name })
        assertEquals(listOf("Музыка", "Музыка"), channels.map { it.group })
    }
    @Test
    fun preservesOnlySupportedHeadersForTheirOwnChannel() {
        val channels = M3uParser.parse("07", """
            #EXTINF:-1 group-title="Новости, мир",Новости, вечер
            #EXTVLCOPT:http-user-agent=SmartTV
            #EXTVLCOPT:http-referrer=https://example.test/
            #EXTVLCOPT:sout=#duplicate{dst=display}
            https://example.test/one.m3u8
            #EXTINF:-1,Другой канал
            https://example.test/two.m3u8
        """.trimIndent())
        assertEquals("Новости, вечер", channels[0].name)
        assertEquals("Новости, мир", channels[0].group)
        assertEquals("SmartTV", channels[0].userAgent)
        assertEquals("https://example.test/", channels[0].referrer)
        assertNull(channels[1].userAgent)
        assertNull(channels[1].referrer)
    }

    @Test
    fun malformedOrOversizedHeadersAreIgnored() {
        val channels = M3uParser.parse("07", "#EXTINF:-1,Test\n#EXTVLCOPT:http-user-agent=${"x".repeat(1025)}\nhttps://example.test/live.m3u8")
        assertNull(channels.single().userAgent)
    }
}
