package com.mineserve.mobile.ui.components

import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.media.MediaPlayer
import android.os.Build
import android.view.Surface
import android.view.TextureView
import android.widget.ImageView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mineserve.mobile.data.skin.DynamicMediaGeometry
import com.mineserve.mobile.data.skin.ImageEffectsConfig
import com.mineserve.mobile.data.skin.SkinPack
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 将 SukiSU-Nova v4 `ImageEffectsConfig`（饱和度/对比度/亮度）构造成 Compose [ColorFilter]。
 * 无任何非默认滤镜时返回 null（零额外绘制开销）。
 */
fun buildImageEffectsColorFilter(effects: ImageEffectsConfig?): ColorFilter? {
    if (effects == null || !effects.affectsColor) return null
    val sat = effects.effectiveSaturation / 100f
    val contrast = effects.effectiveContrast / 100f
    val brightness = effects.effectiveBrightness * 2.55f

    val satMatrix = ColorMatrix().apply { setToSaturation(sat) }
    val translate = (1f - contrast) * 127.5f + brightness
    val cbMatrix = ColorMatrix(
        floatArrayOf(
            contrast, 0f, 0f, 0f, translate,
            0f, contrast, 0f, 0f, translate,
            0f, 0f, contrast, 0f, translate,
            0f, 0f, 0f, 1f, 0f
        )
    )
    satMatrix.timesAssign(cbMatrix)
    return ColorFilter.colorMatrix(satMatrix)
}

/**
 * 零第三方依赖的轻量动态主题媒体渲染器：
 * - **视频（MP4 / WebM）**：系统原生 `MediaPlayer` + `TextureView`，静音循环，按 [DynamicMediaGeometry]
 *   应用 fit/zoom/offset 矩阵，退后台自动暂停、销毁自动释放；
 * - **动图（GIF / 动态 WebP）**：API 28+ 用 `ImageDecoder` + `AnimatedImageDrawable` 原生播放，
 *   API 26–27 优雅降级为静态首帧。
 */
@Composable
fun DynamicThemeMedia(
    file: File,
    geometry: DynamicMediaGeometry = DynamicMediaGeometry(),
    modifier: Modifier = Modifier
) {
    val sanitized = remember(geometry) { geometry.sanitized() }
    val isVideo = remember(file.path) { SkinPack.isVideoFileName(file.name) }
    if (isVideo) {
        DynamicVideoLayer(
            file = file,
            geometry = sanitized,
            modifier = modifier
        )
    } else {
        DynamicAnimatedImageLayer(
            file = file,
            geometry = sanitized,
            modifier = modifier
        )
    }
}

@Composable
private fun DynamicVideoLayer(
    file: File,
    geometry: DynamicMediaGeometry,
    modifier: Modifier = Modifier
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val playerHolder = remember(file.path) { VideoPlayerHolder(file) }

    DisposableEffect(lifecycleOwner, playerHolder) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> playerHolder.resume()
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> playerHolder.pause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            playerHolder.release()
        }
    }

    AndroidView(
        factory = { context ->
            TextureView(context).apply {
                isOpaque = false
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                        playerHolder.attach(this@apply, Surface(st), w, h, geometry)
                    }

                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                        playerHolder.updateViewport(this@apply, w, h, geometry)
                    }

                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                        playerHolder.detachSurface()
                        return true
                    }

                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                }
            }
        },
        update = { view ->
            playerHolder.updateViewport(view, view.width, view.height, geometry)
        },
        modifier = modifier.fillMaxSize().clipToBounds()
    )
}

private class VideoPlayerHolder(private val file: File) {
    private var mediaPlayer: MediaPlayer? = null
    private var surface: Surface? = null
    private var prepared = false
    private var pausedByLifecycle = false
    private var videoW = 0
    private var videoH = 0

    fun attach(
        view: TextureView,
        newSurface: Surface,
        viewW: Int,
        viewH: Int,
        geometry: DynamicMediaGeometry
    ) {
        detachSurface()
        surface = newSurface
        val mp = MediaPlayer()
        mediaPlayer = mp
        runCatching {
            mp.setDataSource(file.absolutePath)
            mp.setSurface(newSurface)
            mp.isLooping = true
            mp.setVolume(0f, 0f)
            mp.setOnVideoSizeChangedListener { _, w, h ->
                videoW = w
                videoH = h
                applyTransform(view, view.width.takeIf { it > 0 } ?: viewW, view.height.takeIf { it > 0 } ?: viewH, geometry)
            }
            mp.setOnPreparedListener { player ->
                prepared = true
                videoW = player.videoWidth
                videoH = player.videoHeight
                applyTransform(view, view.width.takeIf { it > 0 } ?: viewW, view.height.takeIf { it > 0 } ?: viewH, geometry)
                if (!pausedByLifecycle) {
                    runCatching { player.start() }
                }
            }
            mp.setOnErrorListener { _, _, _ ->
                prepared = false
                true
            }
            mp.prepareAsync()
        }.onFailure {
            release()
        }
    }

    fun updateViewport(view: TextureView, viewW: Int, viewH: Int, geometry: DynamicMediaGeometry) {
        applyTransform(view, viewW, viewH, geometry)
    }

    fun pause() {
        pausedByLifecycle = true
        val mp = mediaPlayer ?: return
        if (prepared) runCatching { if (mp.isPlaying) mp.pause() }
    }

    fun resume() {
        pausedByLifecycle = false
        val mp = mediaPlayer ?: return
        if (prepared) runCatching { if (!mp.isPlaying) mp.start() }
    }

    fun detachSurface() {
        val mp = mediaPlayer
        if (mp != null) {
            runCatching { mp.setSurface(null) }
        }
        surface?.let { runCatching { it.release() } }
        surface = null
    }

    fun release() {
        prepared = false
        mediaPlayer?.let { mp ->
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.reset() }
            runCatching { mp.release() }
        }
        mediaPlayer = null
        surface?.let { runCatching { it.release() } }
        surface = null
    }

    private fun applyTransform(
        view: TextureView,
        viewW: Int,
        viewH: Int,
        geometry: DynamicMediaGeometry
    ) {
        if (viewW <= 0 || viewH <= 0 || videoW <= 0 || videoH <= 0) return
        val vw = viewW.toFloat()
        val vh = viewH.toFloat()
        val videoAspect = videoW.toFloat() / videoH.toFloat()
        val viewAspect = vw / vh

        var scaleX = 1f
        var scaleY = 1f
        when (geometry.fit) {
            0 -> { // Fit / Contain
                if (videoAspect > viewAspect) {
                    scaleY = viewAspect / videoAspect
                } else {
                    scaleX = videoAspect / viewAspect
                }
            }
            2 -> { // FillBounds
                scaleX = 1f
                scaleY = 1f
            }
            else -> { // 1 = Crop / Fill
                if (videoAspect > viewAspect) {
                    scaleX = videoAspect / viewAspect
                } else {
                    scaleY = viewAspect / videoAspect
                }
            }
        }
        scaleX *= geometry.zoom
        scaleY *= geometry.zoom

        val matrix = Matrix()
        matrix.setScale(scaleX, scaleY, vw / 2f, vh / 2f)
        val dx = geometry.offsetX * vw * 0.5f * (scaleX - 1f).coerceAtLeast(0f)
        val dy = geometry.offsetY * vh * 0.5f * (scaleY - 1f).coerceAtLeast(0f)
        matrix.postTranslate(dx, dy)
        view.setTransform(matrix)
    }
}

@Composable
private fun DynamicAnimatedImageLayer(
    file: File,
    geometry: DynamicMediaGeometry,
    modifier: Modifier = Modifier
) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val lifecycleOwner = LocalLifecycleOwner.current
        var drawable by remember(file.path) { mutableStateOf<Drawable?>(null) }

        LaunchedEffect(file.path) {
            drawable = withContext(Dispatchers.IO) {
                runCatching {
                    val source = ImageDecoder.createSource(file)
                    ImageDecoder.decodeDrawable(source)
                }.getOrNull()
            }
        }

        DisposableEffect(lifecycleOwner, drawable) {
            val anim = drawable as? AnimatedImageDrawable
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> anim?.start()
                    Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> anim?.stop()
                    else -> Unit
                }
            }
            anim?.start()
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                anim?.stop()
            }
        }

        val current = drawable
        if (current != null) {
            AndroidView(
                factory = { ctx ->
                    ImageView(ctx).apply {
                        scaleType = when (geometry.fit) {
                            0 -> ImageView.ScaleType.FIT_CENTER
                            2 -> ImageView.ScaleType.FIT_XY
                            else -> ImageView.ScaleType.CENTER_CROP
                        }
                        setImageDrawable(current)
                    }
                },
                update = { iv ->
                    iv.scaleType = when (geometry.fit) {
                        0 -> ImageView.ScaleType.FIT_CENTER
                        2 -> ImageView.ScaleType.FIT_XY
                        else -> ImageView.ScaleType.CENTER_CROP
                    }
                    if (iv.drawable !== current) iv.setImageDrawable(current)
                },
                modifier = modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .graphicsLayer {
                        scaleX = geometry.zoom
                        scaleY = geometry.zoom
                        translationX = geometry.offsetX * size.width * 0.25f
                        translationY = geometry.offsetY * size.height * 0.25f
                    }
            )
            return
        }
    }

    // API 26–27 优雅降级为静态首帧
    var fallbackBitmap by remember(file.path) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(file.path) {
        fallbackBitmap = withContext(Dispatchers.IO) {
            runCatching { BitmapFactory.decodeFile(file.path)?.asImageBitmap() }.getOrNull()
        }
    }
    Box(modifier = modifier.fillMaxSize().clipToBounds()) {
        fallbackBitmap?.let { bmp ->
            Image(
                bitmap = bmp,
                contentDescription = null,
                contentScale = when (geometry.fit) {
                    0 -> ContentScale.Fit
                    2 -> ContentScale.FillBounds
                    else -> ContentScale.Crop
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = geometry.zoom
                        scaleY = geometry.zoom
                        translationX = geometry.offsetX * size.width * 0.25f
                        translationY = geometry.offsetY * size.height * 0.25f
                    }
            )
        }
    }
}
