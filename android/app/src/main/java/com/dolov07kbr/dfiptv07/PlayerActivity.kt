package com.dolov07kbr.dfiptv07

import android.app.PictureInPictureParams
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalLifecycleOwner
import com.dolov07kbr.dfiptv07.data.Channel
import com.dolov07kbr.dfiptv07.data.Df
import com.dolov07kbr.dfiptv07.data.EpgRepository
import com.dolov07kbr.dfiptv07.data.PlaylistRepository
import com.dolov07kbr.dfiptv07.player.VlcSession
import com.dolov07kbr.dfiptv07.player.diagnoseSource
import com.dolov07kbr.dfiptv07.ui.DfBrand
import com.dolov07kbr.dfiptv07.ui.DfTheme
import com.dolov07kbr.dfiptv07.ui.dfFocus
import kotlinx.coroutines.delay
import java.util.Locale
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

class PlayerActivity : ComponentActivity() {
    companion object { const val EXTRA_CHANNEL_ID = "channel_id" }

    private lateinit var startChannel: Channel
    private lateinit var zapping: List<Channel>
    private var inPip by mutableStateOf(false)
    private var onChannelKey: ((Boolean) -> Unit)? = null
    private var showControls: (() -> Boolean)? = null
    private var revealKey: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Df.init(this)
        val ch = intent.getStringExtra(EXTRA_CHANNEL_ID)?.let { PlaylistRepository.channelById(it) }
        if (ch == null) { finish(); return }
        startChannel = ch
        zapping = PlaylistRepository.zappingList(ch)
        setContent { DfTheme { PlayerScreen() } }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val forward = when (event.keyCode) {
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_MEDIA_NEXT -> true
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> false
            else -> null
        }
        if (forward != null) {
            val handler = onChannelKey ?: return super.dispatchKeyEvent(event)
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) handler(forward)
            return true
        }
        if (event.keyCode in listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && showControls?.invoke() == true) {
                revealKey = event.keyCode
                return true
            }
            if (event.action == KeyEvent.ACTION_UP && revealKey == event.keyCode) {
                revealKey = null
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
    }

    override fun onUserLeaveHint() { super.onUserLeaveHint(); enterPip() }

    private fun enterPip() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) runCatching {
            enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
        }
    }

    @Composable
    private fun PlayerScreen() {
        var idx by remember { mutableIntStateOf(maxOf(0, zapping.indexOf(startChannel))) }
        val ch = zapping.getOrNull(idx) ?: startChannel
        val currentChannel by rememberUpdatedState(ch)
        var sw by remember { mutableStateOf(Df.store.softwareDecoder) }
        var resizeMode by remember { mutableIntStateOf(0) }
        var speed by remember { mutableStateOf(1f) }
        var playing by remember { mutableStateOf(false) }
        var loading by remember { mutableStateOf(true) }
        var controls by remember { mutableStateOf(true) }
        var interaction by remember { mutableIntStateOf(0) }
        var retry by remember { mutableIntStateOf(0) }
        var failure by remember { mutableStateOf<Channel?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        var tracksOpen by remember { mutableStateOf(false) }
        var speedOpen by remember { mutableStateOf(false) }
        var resumePosition by remember { mutableStateOf(0L) }
        var pausedForBackground by remember { mutableStateOf(false) }
        var duration by remember { mutableLongStateOf(0L) }
        var position by remember { mutableLongStateOf(0L) }
        var seekable by remember { mutableStateOf(false) }
        var seeking by remember { mutableStateOf(false) }
        var seekFraction by remember { mutableStateOf(0f) }

        fun reveal() { controls = true; interaction++ }
        DisposableEffect(Unit) {
            onChannelKey = { forward ->
                idx = if (forward) (idx + 1) % zapping.size else (idx - 1 + zapping.size) % zapping.size
                reveal()
            }
            showControls = { if (!controls) { reveal(); true } else false }
            onDispose { onChannelKey = null; showControls = null }
        }

        val session = remember {
            VlcSession(this@PlayerActivity) { event ->
                runOnUiThread {
                    when (event.type) {
                        MediaPlayer.Event.Opening -> { loading = true; error = null }
                        MediaPlayer.Event.Buffering -> loading = event.buffering < 100f
                        MediaPlayer.Event.Playing -> {
                            playing = true; loading = false; error = null; failure = null
                        }
                        MediaPlayer.Event.Paused, MediaPlayer.Event.Stopped -> playing = false
                        MediaPlayer.Event.EndReached -> { playing = false; loading = false; controls = true }
                        MediaPlayer.Event.EncounteredError -> {
                            playing = false; loading = false; controls = true
                            error = "Проверяем подключение к источнику…"
                            failure = currentChannel
                        }
                    }
                }
            }
        }
        val player = session.player
        DisposableEffect(session) {
            onDispose {
                if (!session.isClosed && player.length > 0 && player.isSeekable) {
                    Df.store.savePosition(currentChannel.id, player.time, player.length)
                }
                session.close()
            }
        }
        LaunchedEffect(session, ch.id, sw, retry) {
            failure = null; error = null; loading = true; playing = false; controls = true
            duration = 0L; position = 0L; seekable = false; seeking = false
            pausedForBackground = false
            Df.store.addRecent(ch)
            resumePosition = Df.store.savedPosition(ch.id)
            runCatching { session.play(ch, sw) }.onFailure {
                loading = false
                error = "Не удалось запустить плеер. Попробуйте ещё раз."
            }
        }
        LaunchedEffect(playing, ch.id) {
            if (playing && resumePosition > 0) {
                val position = resumePosition
                resumePosition = 0
                if (player.isSeekable) player.setTime(position)
            }
            if (playing) player.setRate(speed)
        }
        LaunchedEffect(speed) { player.setRate(speed) }
        LaunchedEffect(player, ch.id) {
            while (true) {
                if (!session.isClosed) {
                    duration = player.length.coerceAtLeast(0L)
                    seekable = player.isSeekable
                    if (!seeking) position = player.time.coerceAtLeast(0L)
                }
                delay(1_000)
            }
        }
        LaunchedEffect(failure) {
            val failed = failure ?: return@LaunchedEffect
            error = diagnoseSource(failed)
        }
        LaunchedEffect(loading, ch.id, retry) {
            if (loading) {
                delay(30_000)
                loading = false
                error = "Источник долго не отвечает. Проверяем соединение…"
                failure = ch
            }
        }
        LaunchedEffect(controls, playing, tracksOpen, speedOpen, interaction, error) {
            if (controls && playing && !tracksOpen && !speedOpen && error == null) {
                delay(6_000)
                controls = false
            }
        }

        val lifecycle = LocalLifecycleOwner.current.lifecycle
        DisposableEffect(lifecycle, player, ch.id) {
            fun save() {
                if (!session.isClosed && player.length > 0 && player.isSeekable) Df.store.savePosition(ch.id, player.time, player.length)
            }
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_PAUSE -> save()
                    Lifecycle.Event.ON_STOP -> {
                        if (!(Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode) && player.isPlaying) {
                            pausedForBackground = true
                            player.pause()
                        }
                    }
                    Lifecycle.Event.ON_START -> {
                        if (pausedForBackground) { pausedForBackground = false; player.play() }
                    }
                    else -> Unit
                }
            }
            lifecycle.addObserver(observer)
            onDispose { save(); lifecycle.removeObserver(observer) }
        }
        val scales = listOf(
            "Вписать" to MediaPlayer.ScaleType.SURFACE_BEST_FIT,
            "Заполнить" to MediaPlayer.ScaleType.SURFACE_FILL,
            "Обрезать" to MediaPlayer.ScaleType.SURFACE_FIT_SCREEN,
        )
        val epg by EpgRepository.state.collectAsStateWithLifecycle()
        val nowNext = remember(ch.id, epg) { EpgRepository.nowNext(ch) }

        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                factory = { context -> VLCVideoLayout(context).also { session.attach(it) } },
                update = { player.videoScale = scales[resizeMode].second },
                modifier = Modifier.fillMaxSize(),
            )
            if (!inPip) {
                Box(Modifier.fillMaxSize().clickable { if (controls) controls = false else reveal() })
                if (loading && error == null) CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center), color = DfBrand.Cyan,
                )
                if (controls && error == null) Column(
                    Modifier.align(Alignment.TopStart).fillMaxWidth().safeDrawingPadding()
                        .background(Brush.verticalGradient(listOf(Color(0xDD0B1020), Color(0x220B1020))))
                        .padding(6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { finish() }, modifier = Modifier.dfFocus()) {
                            Icon(Icons.Default.ArrowBack, "Назад", tint = Color.White)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(ch.name, color = DfBrand.Text, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(nowNext?.first?.let { "Сейчас: ${it.title}" } ?: ch.group, color = DfBrand.Muted,
                                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { idx = (idx - 1 + zapping.size) % zapping.size; reveal() }, modifier = Modifier.dfFocus()) {
                            Icon(Icons.Default.SkipPrevious, "Предыдущий канал", tint = Color.White)
                        }
                        IconButton(onClick = { if (player.isPlaying) player.pause() else player.play(); reveal() }, modifier = Modifier.dfFocus()) {
                            Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (playing) "Пауза" else "Воспроизвести", tint = Color.White)
                        }
                        IconButton(onClick = { idx = (idx + 1) % zapping.size; reveal() }, modifier = Modifier.dfFocus()) {
                            Icon(Icons.Default.SkipNext, "Следующий канал", tint = Color.White)
                        }
                        IconButton(onClick = { resizeMode = (resizeMode + 1) % scales.size; reveal() }, modifier = Modifier.dfFocus()) {
                            Icon(Icons.Default.AspectRatio, "Экран: ${scales[resizeMode].first}", tint = Color.White)
                        }
                        IconButton(onClick = { speedOpen = true; reveal() }, modifier = Modifier.dfFocus()) {
                            Icon(Icons.Default.Speed, "Скорость", tint = Color.White)
                        }
                        IconButton(onClick = { tracksOpen = true; reveal() }, modifier = Modifier.dfFocus()) {
                            Icon(Icons.Default.Audiotrack, "Дорожки и субтитры", tint = Color.White)
                        }
                        IconButton(onClick = { sw = !sw; Df.store.softwareDecoder = sw; reveal() }, modifier = Modifier.dfFocus()) {
                            Icon(Icons.Default.Memory, if (sw) "Декодер: программный" else "Декодер: аппаратный", tint = if (sw) DfBrand.Cyan else Color.White)
                        }
                        IconButton(onClick = { enterPip() }, modifier = Modifier.dfFocus()) {
                            Icon(Icons.Default.PictureInPictureAlt, "Картинка в картинке", tint = Color.White)
                        }
                    }
                }
                if (controls && error == null && seekable && duration > 0L) {
                    Column(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().safeDrawingPadding()
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xDD0B1020))))
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                    ) {
                        Slider(
                            value = if (seeking) seekFraction else (position.toFloat() / duration).coerceIn(0f, 1f),
                            onValueChange = { seeking = true; seekFraction = it; reveal() },
                            onValueChangeFinished = {
                                val target = (seekFraction * duration).toLong().coerceIn(0L, duration)
                                player.setTime(target); position = target; seeking = false; reveal()
                            },
                            modifier = Modifier.fillMaxWidth().dfFocus(),
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(formatTime(if (seeking) (seekFraction * duration).toLong() else position), color = DfBrand.Text, style = MaterialTheme.typography.bodySmall)
                            Text(formatTime(duration), color = DfBrand.Text, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                error?.let { message ->
                    Box(Modifier.fillMaxSize().background(Color(0xE60B1020)).safeDrawingPadding().padding(20.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("Не удалось открыть канал", color = DfBrand.Text, fontWeight = FontWeight.Bold)
                            Text(message, color = DfBrand.Muted)
                            Button(onClick = { failure = null; error = null; retry++ }, modifier = Modifier.dfFocus()) { Text("Повторить") }
                            Button(onClick = { failure = null; error = null; idx = (idx + 1) % zapping.size }, enabled = zapping.size > 1, modifier = Modifier.dfFocus()) { Text("Следующий канал") }
                            TextButton(onClick = { finish() }, modifier = Modifier.dfFocus()) { Text("Назад") }
                        }
                    }
                }
            }
        }
        if (tracksOpen) TracksDialog(player) { tracksOpen = false; reveal() }
        if (speedOpen) SpeedDialog(speed) { s -> speed = s; speedOpen = false; reveal() }
    }

    private fun formatTime(milliseconds: Long): String {
        val total = (milliseconds.coerceAtLeast(0L) / 1_000)
        val hours = total / 3_600
        val minutes = (total / 60) % 60
        val seconds = total % 60
        return if (hours > 0) String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
        else String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
    }

    @Composable
    private fun TracksDialog(player: MediaPlayer, onDismiss: () -> Unit) {
        val audio = remember(player) { player.audioTracks?.toList().orEmpty() }
        val subtitles = remember(player) { player.spuTracks?.toList().orEmpty() }
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Дорожки и субтитры") },
            text = {
                if (audio.isEmpty() && subtitles.isEmpty()) Text("У этого потока нет выбираемых дорожек.", color = DfBrand.Muted)
                else LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(audio) { track ->
                        Text("Аудио: ${track.name}", color = DfBrand.Text,
                            modifier = Modifier.fillMaxWidth().dfFocus().clickable { player.setAudioTrack(track.id); onDismiss() }.padding(10.dp))
                    }
                    items(subtitles) { track ->
                        Text("Субтитры: ${track.name}", color = DfBrand.Text,
                            modifier = Modifier.fillMaxWidth().dfFocus().clickable { player.setSpuTrack(track.id); onDismiss() }.padding(10.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
        )
    }

    @Composable
    private fun SpeedDialog(current: Float, onPick: (Float) -> Unit) {
        AlertDialog(
            onDismissRequest = { onPick(current) }, title = { Text("Скорость") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { p ->
                        Text("×$p", color = if (p == current) DfBrand.Cyan else DfBrand.Text,
                            modifier = Modifier.fillMaxWidth().dfFocus().clickable { onPick(p) }.padding(10.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { onPick(current) }) { Text("Закрыть") } },
        )
    }
}
