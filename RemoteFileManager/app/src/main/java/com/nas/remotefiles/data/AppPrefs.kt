package com.nas.remotefiles.data

import android.content.Context

enum class ViewMode { LIST, GRID }

/** v1.45 外观：跟随系统 / 浅色 / 深色 */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** v1.45 浏览排序 */
enum class SortMode { NAME, TIME, SIZE }

/** 轻量偏好存储：显示方式、上次登录的连接、播放续播位置 */
class AppPrefs(context: Context) {

    private val sp = context.applicationContext
        .getSharedPreferences("app_prefs", Context.MODE_PRIVATE)

    fun viewMode(): ViewMode =
        if (sp.getString(KEY_VIEW_MODE, "list") == "grid") ViewMode.GRID else ViewMode.LIST

    fun setViewMode(mode: ViewMode) {
        sp.edit().putString(KEY_VIEW_MODE, if (mode == ViewMode.GRID) "grid" else "list").apply()
    }

    fun themeMode(): ThemeMode = when (sp.getString(KEY_THEME_MODE, "system")) {
        "light" -> ThemeMode.LIGHT
        "dark" -> ThemeMode.DARK
        else -> ThemeMode.SYSTEM
    }

    fun setThemeMode(mode: ThemeMode) {
        sp.edit().putString(
            KEY_THEME_MODE,
            when (mode) {
                ThemeMode.LIGHT -> "light"
                ThemeMode.DARK -> "dark"
                ThemeMode.SYSTEM -> "system"
            }
        ).apply()
    }

    fun sortMode(): SortMode = when (sp.getString(KEY_SORT_MODE, "name")) {
        "time" -> SortMode.TIME
        "size" -> SortMode.SIZE
        else -> SortMode.NAME
    }

    fun setSortMode(mode: SortMode) {
        sp.edit().putString(
            KEY_SORT_MODE,
            when (mode) {
                SortMode.TIME -> "time"
                SortMode.SIZE -> "size"
                SortMode.NAME -> "name"
            }
        ).apply()
    }

    fun sortAsc(): Boolean = sp.getBoolean(KEY_SORT_ASC, true)

    // ---- 检查更新目录：NAS 上放新版 APK 的目录（相对连接根），默认通用目录，可改 ----
    fun updateDir(): String =
        (sp.getString(KEY_UPDATE_DIR, "/NasDock") ?: "/NasDock").trim().ifEmpty { "/NasDock" }

    fun setUpdateDir(dir: String) {
        sp.edit().putString(KEY_UPDATE_DIR, dir.trim()).apply()
    }

    // ---- v1.48 跳过片头 / 片尾（秒，0 = 关闭）----
    fun skipIntroSec(): Int = sp.getInt(KEY_SKIP_INTRO, 0)
    fun setSkipIntroSec(sec: Int) { sp.edit().putInt(KEY_SKIP_INTRO, sec).apply() }
    fun skipOutroSec(): Int = sp.getInt(KEY_SKIP_OUTRO, 0)
    fun setSkipOutroSec(sec: Int) { sp.edit().putInt(KEY_SKIP_OUTRO, sec).apply() }

    // ---- v1.48 跳过片头 / 片尾（秒，0 = 关闭）----

    fun setSortAsc(asc: Boolean) {
        sp.edit().putBoolean(KEY_SORT_ASC, asc).apply()
    }

    fun lastConnId(): String? = sp.getString(KEY_LAST_CONN, null)

    fun setLastConnId(id: String?) {
        sp.edit().putString(KEY_LAST_CONN, id).apply()
    }

    // ---- v1.43 记住浏览目录 ----
    // 每个连接单独记一个路径：从内置播放器返回、或者杀掉进程重进，都回到原来那个文件夹。
    // 用「连接 id」做键，换连接不会串味。
    fun lastBrowsePath(connId: String): String = sp.getString(keyBrowsePath(connId), "") ?: ""

    fun setLastBrowsePath(connId: String, path: String) {
        val k = keyBrowsePath(connId)
        if (path.isEmpty()) sp.edit().remove(k).apply() else sp.edit().putString(k, path).apply()
    }

    private fun keyBrowsePath(connId: String) = "browse_path_$connId"

    // ---- v1.35 记忆续播 ----
    // key 用「连接 + 文件完整路径」，同一文件下次打开接着放。
    // 存到独立的 sp 文件里，避免和显示偏好混在一起被一起清掉。
    private val resumeSp = context.applicationContext
        .getSharedPreferences("player_resume", Context.MODE_PRIVATE)

    private fun resumeKey(connId: String, path: String) = "$connId|$path"

    fun resumeMs(connId: String, path: String): Long =
        resumeSp.getLong(resumeKey(connId, path), 0L)

    /** 位置 <= 0 时直接删掉记录（播完 / 用户从头开始） */
    fun setResumeMs(connId: String, path: String, ms: Long) {
        val key = resumeKey(connId, path)
        if (ms <= 0L) resumeSp.edit().remove(key).apply() else resumeSp.edit().putLong(key, ms).apply()
    }

    private companion object {
        const val KEY_VIEW_MODE = "view_mode"
        const val KEY_LAST_CONN = "last_conn_id"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_SORT_MODE = "sort_mode"
        const val KEY_SORT_ASC = "sort_asc"
        const val KEY_SKIP_INTRO = "skip_intro_sec"
        const val KEY_SKIP_OUTRO = "skip_outro_sec"
        const val KEY_UPDATE_DIR = "update_dir"
    }
}
