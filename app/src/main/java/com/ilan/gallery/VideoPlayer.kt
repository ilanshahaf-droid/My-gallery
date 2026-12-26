package com.ilan.gallery

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/**
 * Stage 4: video playback on Media3 ExoPlayer (already in the app for the
 * editor's Transformer) instead of the system VideoView — same behaviour:
 * autoplay with the standard controls, [onEnded] at the end, [onError] when
 * the stream cannot play. [headers] are sent with HTTP requests (cloud
 * streaming needs its auth header).
 */
@OptIn(UnstableApi::class)
@Composable
fun ExoVideo(
    uri: Uri,
    modifier: Modifier = Modifier,
    headers: Map<String, String> = emptyMap(),
    onEnded: () -> Unit = {},
    onError: () -> Unit = {},
    onPlayer: (ExoPlayer?) -> Unit = {},
    controller: Boolean = true,
) {
    val ctx = LocalContext.current
    val player = remember(uri, headers) {
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .apply { if (headers.isNotEmpty()) setDefaultRequestProperties(headers) }
        ExoPlayer.Builder(ctx)
            .setMediaSourceFactory(DefaultMediaSourceFactory(ctx).setDataSourceFactory(DefaultDataSource.Factory(ctx, http)))
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(uri))
                playWhenReady = true
                prepare()
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_ENDED) onEnded()
                    }
                    override fun onPlayerError(error: PlaybackException) = onError()
                })
            }
    }
    DisposableEffect(player) {
        onPlayer(player)
        onDispose { onPlayer(null); player.release() }
    }
    AndroidView(
        factory = { c ->
            PlayerView(c).apply {
                this.player = player
                useController = controller
                controllerShowTimeoutMs = 2500
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
        },
        modifier = modifier,
    )
}
