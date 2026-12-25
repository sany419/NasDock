package com.nas.remotefilestv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import com.nas.remotefiles.model.RemoteEntry
import com.nas.remotefiles.net.RemoteFs
import com.nas.remotefiles.net.RemoteFsFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** 看图：左右键可以看同目录的上一张 / 下一张 */
class ImageActivity : Activity() {

    companion object {
        private const val EXTRA_PATH = "path"
        private const val EXTRA_LIST = "list"

        fun intent(context: Context, entry: RemoteEntry, images: List<String>): Intent =
            Intent(context, ImageActivity::class.java)
                .putExtra(EXTRA_PATH, entry.path)
                .putStringArrayListExtra(
                    EXTRA_LIST,
                    ArrayList(if (images.isEmpty()) listOf(entry.path) else images)
                )
    }

    private lateinit var imageView: ImageView
    private lateinit var loading: ProgressBar
    private lateinit var caption: TextView

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var job: Job? = null
    private var fs: RemoteFs? = null
    private var paths = ArrayList<String>()
    private var index = 0
    private var shown: Bitmap? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_image)

        imageView = findViewById(R.id.image)
        loading = findViewById(R.id.loading)
        caption = findViewById(R.id.caption)

        paths = intent.getStringArrayListExtra(EXTRA_LIST) ?: ArrayList()
        val start = intent.getStringExtra(EXTRA_PATH) ?: ""
        if (paths.isEmpty() && start.isNotEmpty()) paths.add(start)
        index = paths.indexOf(start).takeIf { it >= 0 } ?: 0

        show(index)
    }

    private fun show(target: Int) {
        if (paths.isEmpty()) return
        index = target.coerceIn(0, paths.size - 1)
        val path = paths[index]
        val name = path.substringAfterLast('/')
        caption.text = "$name    ${index + 1} / ${paths.size}"
        loading.visibility = View.VISIBLE
        imageView.setImageDrawable(null)
        recycleShown()

        job?.cancel()
        job = scope.launch {
            try {
                val remote = ensureFs()
                val file = withContext(Dispatchers.IO) { download(remote, path) }
                val bmp = withContext(Dispatchers.IO) { decode(file) }
                    ?: throw IOException("这张图片解不开（格式不支持或文件损坏）")
                imageView.setImageBitmap(bmp)
                shown = bmp
                loading.visibility = View.GONE
                caption.text = "$name    ${index + 1} / ${paths.size}    ◀ ▶ 切换图片 · 返回键 退出"
            } catch (e: Throwable) {
                loading.visibility = View.GONE
                caption.text = "加载失败：${Fmt.friendlyError(e)}"
            }
        }
    }

    private fun ensureFs(): RemoteFs = fs ?: RemoteFsFactory.create(Prefs.connection(this)).also { fs = it }

    private suspend fun download(remote: RemoteFs, path: String): File {
        val dir = File(cacheDir, "img").apply { mkdirs() }
        val file = File(dir, Integer.toHexString(path.hashCode()) + "." + Fmt.ext(path).ifEmpty { "img" })
        if (file.exists() && file.length() > 0) return file
        file.outputStream().use { out -> remote.download(path, out) }
        return file
    }

    private fun decode(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 1920 && bounds.outHeight / (sample * 2) >= 1080) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    private fun recycleShown() {
        val old = shown ?: return
        shown = null
        if (!old.isRecycled) old.recycle()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                if (index > 0) show(index - 1)
                return true
            }

            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (index < paths.size - 1) show(index + 1)
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        super.onDestroy()
        job?.cancel()
        scope.cancel()
        recycleShown()
        runCatching { fs?.close() }
        fs = null
    }
}
