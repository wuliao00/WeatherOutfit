package com.jianyi.outfit.data

import com.jianyi.outfit.shared.res.Res

/**
 * 音频资源：从 CMP 的 `files/` 目录按路径读取字节。
 *
 * CMP 1.8.2 不给 `files/` 生成类型化访问器（`Res.files` 未生成），
 * 所以和 `today_in_history.json` 一样走 `Res.readBytes("files/…")`。
 *
 * 放在 commonMain 而不是各平台实现里：资源路径只在这一处定义，
 * Android / iOS 拿到的字节完全相同，不会出现「一端找了另一个文件名」。
 *
 * **读不到就返回 null**，不抛异常：包里没带音频文件时，上层据此把功能标成不可用。
 *
 * 注意 `Res.readBytes` 是 **suspend**：平台实现必须在协程里调用，
 * 不能放进属性初始化器或 getter。
 */
object AudioAssets {

    /** 背景音乐文件名（循环播放的纯音乐） */
    const val MUSIC_PATH = "files/music_scenery.mp3"

    /** 各操作音效的文件名 */
    val EFFECT_PATHS: Map<SoundEffect, String> = mapOf(
        SoundEffect.SCENERY_CHANGE to "files/sfx_scenery_change.ogg",
        SoundEffect.REFRESH_DONE to "files/sfx_refresh_done.ogg",
        SoundEffect.TAP to "files/sfx_tap.ogg"
    )

    /** 一次读出的全部音频；缺的项为 null */
    class Bundle(
        val music: ByteArray?,
        val effects: Map<SoundEffect, ByteArray?>
    ) {
        /** 至少有一份可用音频才算「能出声」 */
        val anyAvailable: Boolean
            get() = music != null || effects.values.any { it != null }
    }

    /** 什么都没读到时的那一份：包里没带音频文件 */
    val EMPTY = Bundle(music = null, effects = emptyMap())

    /** 读出全部音频文件。任何一项读不到都只是该项为 null，不抛 */
    suspend fun load(): Bundle = Bundle(
        music = readOrNull(MUSIC_PATH),
        effects = SoundEffect.entries.associateWith { kind -> readOrNull(EFFECT_PATHS[kind]) }
    )

    private suspend fun readOrNull(path: String?): ByteArray? {
        if (path == null) return null
        return runCatching { Res.readBytes(path) }.getOrNull()?.takeIf { it.isNotEmpty() }
    }
}
