package com.dolov07kbr.dfiptv07

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dolov07kbr.dfiptv07.data.M3uParser
import com.dolov07kbr.dfiptv07.data.Df
import com.dolov07kbr.dfiptv07.data.PlaylistRepository
import com.dolov07kbr.dfiptv07.data.Store
import com.dolov07kbr.dfiptv07.player.VlcSession
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

/** Проверяет реальный LibVLC и локальные HLS и DASH, не зависящий от чужих каналов/интернета. */
@RunWith(AndroidJUnit4::class)
class VlcPlaybackTest {
    @Test
    fun playsHlsAndSendsPlaylistHeaders() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val segment = assets.open("stream/sample.ts").use { it.readBytes() }
        val manifest = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:0\n#EXTINF:4.0,\nsample.ts\n#EXT-X-ENDLIST\n".toByteArray()
        assertPlayback(mapOf("stream.m3u8" to manifest, "sample.ts" to segment), "stream.m3u8", ".ts")
    }

    @Test
    fun playsDashVideo() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val files = assets.list("dash")!!.associateWith { name -> assets.open("dash/$name").use { it.readBytes() } }
        assertPlayback(files, "sample.mpd", ".m4s")
    }

    private fun assertPlayback(files: Map<String, ByteArray>, filename: String, segmentExtension: String) {
        val server = FixtureServer(files)
        val playlist = """
            #EXTM3U
            #EXTINF:-1 group-title="Тест",Видео
            #EXTVLCOPT:http-user-agent=DF-IPTV-Test
            #EXTVLCOPT:http-referrer=https://example.test/watch
            ${server.baseUrl}/$filename
        """.trimIndent()
        val channel = M3uParser.parse("test", playlist).single()
        val playing = CountDownLatch(1)
        val video = CountDownLatch(1)
        val errors = Collections.synchronizedList(mutableListOf<String>())
        var session: VlcSession? = null
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val layout = VLCVideoLayout(activity)
                    activity.addContentView(layout, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    session = VlcSession(activity) { event ->
                        when (event.type) {
                            MediaPlayer.Event.Playing -> playing.countDown()
                            MediaPlayer.Event.Vout -> if (event.voutCount > 0) video.countDown()
                            MediaPlayer.Event.EncounteredError -> errors.add("LibVLC encountered a playback error")
                        }
                    }.also { it.attach(layout); it.play(channel, softwareDecoder = true) }
                }
                try {
                    assertTrue("$filename failed to play. Errors: $errors; HTTP: ${server.requests}", playing.await(40, TimeUnit.SECONDS))
                    assertTrue("No video output for $filename. Errors: $errors; HTTP: ${server.requests}", video.await(30, TimeUnit.SECONDS))
                    assertTrue("Manifest was not requested with required headers: ${server.requests}", synchronized(server.accepted) { server.accepted.any { it.endsWith(filename) } })
                    assertTrue("Media segment was not requested with required headers: ${server.requests}", synchronized(server.accepted) { server.accepted.any { it.endsWith(segmentExtension) } })
                } finally {
                    scenario.onActivity { session?.close() }
                }
            }
        } finally { server.close() }
    }

    @Test
    fun opensChannelThroughRealPlayerActivity() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val segment = instrumentation.context.assets.open("stream/sample.ts").use { it.readBytes() }
        val manifest = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n#EXTINF:4.0,\nsample.ts\n#EXT-X-ENDLIST\n".toByteArray()
        val files = mutableMapOf("stream.m3u8" to manifest, "sample.ts" to segment)
        val server = FixtureServer(files)
        files["channels.m3u"] = """
            #EXTM3U
            #EXTINF:-1 group-title="Fixture",Локальный канал
            #EXTVLCOPT:http-user-agent=DF-IPTV-Test
            #EXTVLCOPT:http-referrer=https://example.test/watch
            ${server.baseUrl}/stream.m3u8
        """.trimIndent().toByteArray()
        var sourceId: String? = null
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                Df.init(context)
                PlaylistRepository.bind(context)
                sourceId = Df.store.addCustomSource("Fixture", "${server.baseUrl}/channels.m3u").id
                PlaylistRepository.refresh()
                assertTrue("Fixture playlist did not load", waitUntil(45_000) {
                    PlaylistRepository.state.value.playlists.any { p -> p.id == sourceId && p.channels.isNotEmpty() }
                })
                val channel = PlaylistRepository.state.value.playlists.first { p -> p.id == sourceId }.channels.first()
                val intent = Intent(context, PlayerActivity::class.java).putExtra(PlayerActivity.EXTRA_CHANNEL_ID, channel.id)
                ActivityScenario.launch<PlayerActivity>(intent).use { player ->
                    assertTrue("PlayerActivity did not request the HLS segment: ${server.requests}", waitUntil(40_000) {
                        synchronized(server.accepted) { server.accepted.any { path -> path.endsWith("sample.ts") } }
                    })
                    player.onActivity { activity ->
                        assertTrue("VLC video view was not attached", containsVlcView(activity.window.decorView))
                    }
                }
            }
        } finally {
            sourceId?.let { Df.store.removeCustomSource(it) }
            server.close()
        }
    }

    private fun containsVlcView(view: View): Boolean = view is VLCVideoLayout ||
        (view is ViewGroup && (0 until view.childCount).any { containsVlcView(view.getChildAt(it)) })

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val end = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < end) {
            if (condition()) return true
            SystemClock.sleep(100)
        }
        return condition()
    }

    @Test
    fun recentChannelsKeepTheirHeaders() {
        val channel = M3uParser.parse("test", """
            #EXTINF:-1,Test
            #EXTVLCOPT:http-user-agent=DF-IPTV-Test
            #EXTVLCOPT:http-referrer=https://example.test/watch
            https://example.test/live.m3u8
        """.trimIndent()).single()
        val store = Store(InstrumentationRegistry.getInstrumentation().targetContext)
        store.addRecent(channel)
        val saved = store.recents().first()
        assertEquals(channel.userAgent, saved.userAgent)
        assertEquals(channel.referrer, saved.referrer)
    }

    private class FixtureServer(private val files: Map<String, ByteArray>) : AutoCloseable {
        private val socket = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        @Volatile private var running = true
        val accepted = Collections.synchronizedList(mutableListOf<String>())
        val requests = Collections.synchronizedList(mutableListOf<String>())
        val baseUrl = "http://127.0.0.1:${socket.localPort}"
        private val acceptThread = thread(name = "hls-fixture", isDaemon = true) {
            while (running) {
                val client = try { socket.accept() } catch (_: Exception) { break }
                thread(isDaemon = true) { serve(client) }
            }
        }

        private fun serve(client: Socket) {
            client.use { connection ->
                connection.soTimeout = 8_000
                val reader = connection.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                val first = reader.readLine() ?: return
                val path = first.split(' ').getOrNull(1).orEmpty().substringBefore('?')
                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) headers[line.substring(0, colon).lowercase()] = line.substring(colon + 1).trim()
                }
                val allowed = path == "/channels.m3u" || (headers["user-agent"] == "DF-IPTV-Test" && headers["referer"] == "https://example.test/watch")
                requests.add("$path headers=${if (allowed) "ok" else "missing"}")
                val body = if (allowed) files[path.removePrefix("/")] ?: ByteArray(0) else ByteArray(0)
                if (allowed && body.isNotEmpty()) accepted.add(path)
                val status = if (!allowed) "403 Forbidden" else if (body.isEmpty()) "404 Not Found" else "200 OK"
                val type = when {
                    path.endsWith(".m3u8") -> "application/vnd.apple.mpegurl"
                    path.endsWith(".mpd") -> "application/dash+xml"
                    path.endsWith(".m4s") -> "video/mp4"
                    else -> "video/mp2t"
                }
                val output = connection.getOutputStream()
                output.write("HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                if (!first.startsWith("HEAD ")) output.write(body)
                output.flush()
            }
        }

        override fun close() { running = false; socket.close(); acceptThread.join(2_000) }
    }
}
