package com.dolov07kbr.dfiptv07.player

import android.content.Context
import android.net.Uri
import com.dolov07kbr.dfiptv07.data.Channel
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

/** Один экземпляр LibVLC на экран: смена канала не пересоздаёт видеовывод. */
class VlcSession(context: Context, onEvent: (MediaPlayer.Event) -> Unit) {
    private val libVlc = LibVLC(context.applicationContext, arrayListOf("--network-caching=1500", "--http-reconnect"))
    val player = MediaPlayer(libVlc)
    private var attached = false
    var isClosed = false
        private set

    init { player.setEventListener { event -> onEvent(event) } }

    fun attach(layout: VLCVideoLayout) {
        if (attached || isClosed) return
        player.attachViews(layout, null, true, false)
        attached = true
    }

    fun play(channel: Channel, softwareDecoder: Boolean) {
        check(!isClosed)
        player.stop()
        val media = Media(libVlc, Uri.parse(channel.url))
        try {
            media.setHWDecoderEnabled(!softwareDecoder, false)
            media.addOption(":network-caching=1500")
            channel.userAgent?.let { media.addOption(":http-user-agent=$it") }
            channel.referrer?.let { media.addOption(":http-referrer=$it") }
            player.media = media
        } finally {
            media.release()
        }
        player.play()
    }

    fun close() {
        if (isClosed) return
        isClosed = true
        player.setEventListener(null)
        player.stop()
        if (attached) player.detachViews()
        player.release()
        libVlc.release()
    }
}
