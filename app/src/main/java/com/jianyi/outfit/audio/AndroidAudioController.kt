package com.jianyi.outfit.audio

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import com.jianyi.outfit.data.AudioAssets
import com.jianyi.outfit.data.AudioController
import com.jianyi.outfit.data.SoundEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Android 音频实现：MediaPlayer 放背景音乐，SoundPool 放操作音效。
 *
 * - **所有 MediaPlayer 调用都在主线程**：它不是线程安全的，跨线程 prepare/release
 *   会触发原生崩溃。读字节与写临时文件走 IO 线程，之后的每一步都回到主线程串行执行。
 * - **音频焦点**：失焦即暂停，拿回焦点后仅在开关仍为开时恢复。
 * - **没有音频文件时整体静默**：[available] 保持 false，其余方法全部空操作。
 *
 * @param scope 主线程协程域（app 侧传 MainScope()）；所有播放器状态只在该域内修改
 */
class AndroidAudioController(
    context: Context,
    private val scope: CoroutineScope
) : AudioController {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var musicPlayer: MediaPlayer? = null
    private var soundPool: SoundPool? = null

    /**
     * 音效加载闸门：点击到达时音效还没解码完就先记一笔，加载完成后补播。
     * 没有它的话，每种音效的第一次点击必然是哑的（SoundPool 的 load 是异步的）。
     */
    private val gate = EffectLoadGate(
        requestLoad = ::loadEffect,
        play = ::playLoadedEffect
    )

    private val _musicPlaying = MutableStateFlow(false)
    override val musicPlaying: StateFlow<Boolean> = _musicPlaying.asStateFlow()

    private val _available = MutableStateFlow(false)
    override val available: StateFlow<Boolean> = _available.asStateFlow()

    /** 已读到的音频；加载完成前是 [AudioAssets.EMPTY] */
    private var bundle: AudioAssets.Bundle = AudioAssets.EMPTY
    private var loadJob: Job? = null

    private var resumed = false
    private var focused = true

    init {
        // 启动即读：available 要尽快变 true，首页按钮与设置页才能及时出现/解灰
        ensureLoaded()
    }

    override var musicOn: Boolean = false
        set(value) {
            field = value
            mainHandler.post { applyMusicState() }
        }

    override var sfxOn: Boolean = false
        set(value) {
            field = value
            if (value) mainHandler.post { preloadEffects() }
        }

    private var focusRequest: AudioFocusRequest? = null

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        focused = change == AudioManager.AUDIOFOCUS_GAIN
        applyMusicState()
    }

    override fun onResume() {
        resumed = true
        applyMusicState()
    }

    override fun onPause() {
        resumed = false
        applyMusicState()
    }

    override fun playEffect(kind: SoundEffect) {
        if (!sfxOn || !resumed) return
        if (bundle.effects[kind] == null) return
        // 音效池可能还没建好（开关刚打开、post 的建池任务还在排队）：先建再播
        ensureSoundPool()
        gate.tap(kind)
    }

    override fun release() {
        loadJob?.cancel()
        abandonFocus()
        musicPlayer?.let { player ->
            runCatching { player.stop() }
            runCatching { player.release() }
        }
        musicPlayer = null
        gate.reset()
        soundPool?.release()
        soundPool = null
        _musicPlaying.value = false
    }

    /* ============ 内部：以下方法一律在主线程调用 ============ */

    /**
     * 读音频资源，只读一次。读字节与写临时文件走 IO 线程；
     * 完成后回到主线程落状态，并按当前开关决定要不要立刻开始播。
     */
    private fun ensureLoaded() {
        if (loadJob != null) return
        loadJob = scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val b = AudioAssets.load()
                // 音乐先落盘：MediaPlayer 按路径读文件，这步要在主线程之外做完
                b.music?.let { tempFileFor(NAME_MUSIC, it) }
                b
            }
            bundle = loaded
            _available.value = loaded.anyAvailable
            applyMusicState()
            preloadEffects()
        }
    }

    private fun applyMusicState() {
        val shouldPlay = musicOn && resumed && focused && bundle.music != null
        val player = musicPlayer
        if (!shouldPlay) {
            if (player?.isPlaying == true) player.pause()
            _musicPlaying.value = false
            return
        }
        val current = player ?: createPlayer() ?: run {
            _musicPlaying.value = false
            return
        }
        // 新建的播放器必须记下来：否则每次都重建，旧的那个永远不被 release
        if (musicPlayer == null) musicPlayer = current
        if (!current.isPlaying) {
            requestFocus()
            current.start()
        }
        _musicPlaying.value = true
    }

    /** 用已落盘的音乐文件建一个循环播放的 MediaPlayer；失败返回 null（不抛） */
    private fun createPlayer(): MediaPlayer? {
        val file = musicFile() ?: return null
        val player = MediaPlayer()
        val ok = runCatching {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            // 直接给路径：不用管 FileDescriptor 的生命周期（fd 在 prepare() 前必须一直开着）
            player.setDataSource(file.absolutePath)
            player.isLooping = true
            // 音量交给素材决定：music_scenery.mp3 已按背景级响度（约 -20 LUFS）母带处理，
            // 这里再乘一个系数就成了二次压低，用户把媒体音量开到头也还是很轻。
            player.setVolume(1f, 1f)
            player.prepare()
        }.isSuccess
        if (!ok) {
            // 建到一半失败必须释放，否则泄漏一个原生播放器
            runCatching { player.release() }
            return null
        }
        player.setOnErrorListener { failed, _, _ ->
            // 播放中出错：释放并清状态，下次条件满足时会重新建一个
            runCatching { failed.release() }
            if (musicPlayer === failed) musicPlayer = null
            _musicPlaying.value = false
            true
        }
        return player
    }

    private fun ensureSoundPool() {
        if (soundPool != null) return
        soundPool = SoundPool.Builder()
            .setMaxStreams(2)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .build()
            .also { pool ->
                // 解码完成的回调在这里收：闸门据此判断能不能播、要不要补播
                pool.setOnLoadCompleteListener { _, sampleId, status ->
                    gate.onLoaded(sampleId, status)
                }
            }
    }

    /** 闸门要求：让某个音效开始解码。返回 sampleId；拿不到返回 null */
    private fun loadEffect(kind: SoundEffect): Int? {
        val pool = soundPool ?: return null
        val bytes = bundle.effects[kind] ?: return null
        val file = tempFileFor("sfx_${kind.name.lowercase()}", bytes) ?: return null
        // SoundPool 只收 AssetFileDescriptor，长度必须给对，否则解码器读不到结尾。
        // fd 要等 load() 返回后再关：提前关会让 SoundPool 读到已失效的描述符
        val sampleId = runCatching {
            val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            pfd.use {
                pool.load(AssetFileDescriptor(it, 0L, file.length()), 1)
            }
        }.getOrNull()
        return sampleId?.takeIf { it > 0 }
    }

    /**
     * 预热全部音效：开关打开或资源读完时调用，让第一下点击就是即时的。
     * 只预热包里真有的音效，否则闸门会把它们记成「用不了」。
     */
    private fun preloadEffects() {
        if (!sfxOn || bundle.effects.isEmpty()) return
        ensureSoundPool()
        gate.warmUp(bundle.effects.filterValues { it != null }.keys)
    }

    /** 闸门放行：音效已解码完成，直接播 */
    private fun playLoadedEffect(sampleId: Int) {
        // 音量 1.0：素材本身已按提示音响度母带（峰值约 -1 dB），这里不再二次压低
        soundPool?.play(sampleId, 1f, 1f, 1, 0, 1f)
    }

    private fun requestFocus() {
        if (focusRequest == null) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(focusListener, mainHandler)
                .build()
        }
        audioManager.requestAudioFocus(focusRequest!!)
    }

    private fun abandonFocus() {
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        focused = true
    }

    private fun musicFile(): File? =
        File(appContext.cacheDir, "wo_audio_$NAME_MUSIC.tmp").takeIf { it.length() > 0L }

    /**
     * 把内存字节落到缓存目录下的文件，供 MediaPlayer / SoundPool 读取。
     *
     * 两者都不接受「内存里的字节数组」直接当数据源，必须经过文件。
     *
     * @param name 用途名（music / sfx_xxx）。**不能按字节长度命名**：
     *             音乐与某个音效恰好等长时会互相覆盖，正在播放的文件被改写。
     *             按用途命名则同名文件被覆盖而不是越积越多，不会随播放次数泄漏磁盘。
     */
    private fun tempFileFor(name: String, bytes: ByteArray): File? = runCatching {
        File(appContext.cacheDir, "wo_audio_$name.tmp").apply {
            writeBytes(bytes)
        }
    }.getOrNull()

    private companion object {
        const val NAME_MUSIC = "music"
    }
}
