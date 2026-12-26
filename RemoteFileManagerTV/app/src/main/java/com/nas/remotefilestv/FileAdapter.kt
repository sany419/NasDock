package com.nas.remotefilestv

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.nas.remotefiles.model.RemoteEntry

/**
 * 文件列表 / 网格，三种排列可切换：
 * 大图标网格（4 列）、小图标网格（6 列）、列表（一行一个，带大小时间）。
 * 焦点高亮走 item_bg selector，网格聚焦时轻微放大，电视上更醒目。
 */
class FileAdapter(private val onClick: (RemoteEntry) -> Unit) :
    RecyclerView.Adapter<FileAdapter.VH>() {

    private val items = ArrayList<RemoteEntry>()

    /** 当前焦点在哪一项，切换排列 / 返回上一级时用来恢复位置 */
    private var focusedPosition = 0

    var layoutMode: String = Prefs.LAYOUT_GRID_LARGE
        private set

    fun setLayoutMode(mode: String) {
        if (layoutMode == mode) return
        layoutMode = mode
        notifyDataSetChanged()
    }

    fun submit(list: List<RemoteEntry>) {
        items.clear()
        items.addAll(list)
        focusedPosition = 0
        notifyDataSetChanged()
    }

    fun entryAt(position: Int): RemoteEntry? = items.getOrNull(position)

    fun positionOf(path: String): Int = items.indexOfFirst { it.path == path }

    fun currentFocusPosition(): Int = focusedPosition

    override fun getItemCount(): Int = items.size

    override fun getItemViewType(position: Int): Int = when (layoutMode) {
        Prefs.LAYOUT_GRID_SMALL -> 1
        Prefs.LAYOUT_LIST -> 2
        else -> 0
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val layout = when (viewType) {
            1 -> R.layout.item_grid_small
            2 -> R.layout.item_entry
            else -> R.layout.item_grid_large
        }
        val view = LayoutInflater.from(parent.context).inflate(layout, parent, false)
        val holder = VH(view)
        view.setOnClickListener {
            val pos = holder.adapterPosition
            if (pos != RecyclerView.NO_POSITION) onClick(items[pos])
        }
        view.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus && holder.adapterPosition != RecyclerView.NO_POSITION) {
                focusedPosition = holder.adapterPosition
            }
            val scale = if (hasFocus && viewType != 2) 1.05f else 1f
            v.animate().scaleX(scale).scaleY(scale).setDuration(120).start()
            v.elevation = if (hasFocus) 8f else 0f
        }
        return holder
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val e = items[position]
        holder.name.text = e.name
        val kind = if (e.isDir) null else Fmt.kindOf(e.name)
        holder.icon.setImageResource(
            when {
                e.isDir -> R.drawable.ic_folder
                kind == Kind.VIDEO -> R.drawable.ic_video
                kind == Kind.AUDIO -> R.drawable.ic_audio
                kind == Kind.IMAGE -> R.drawable.ic_image
                else -> R.drawable.ic_file
            }
        )
        val when_ = Fmt.date(e.modified)
        val sizeText = if (e.isDir) "" else Fmt.size(e.size)
        holder.meta?.text = when {
            e.isDir && when_.isNotEmpty() -> "文件夹 · $when_"
            e.isDir -> "文件夹"
            when_.isNotEmpty() && sizeText.isNotEmpty() && holder.size == null ->
                "$sizeText · $when_"
            when_.isNotEmpty() -> "$when_ 修改"
            else -> sizeText
        }
        holder.size?.text = sizeText
    }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.icon)
        val name: TextView = view.findViewById(R.id.name)
        val meta: TextView? = view.findViewById(R.id.meta)
        val size: TextView? = view.findViewById(R.id.size)
    }
}
