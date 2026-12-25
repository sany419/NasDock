package com.nas.remotefilestv

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.nas.remotefiles.model.RemoteEntry

/** 一屏一行的文件列表，遥控器上下键天然就能走焦点 */
class FileAdapter(private val onClick: (RemoteEntry) -> Unit) :
    RecyclerView.Adapter<FileAdapter.VH>() {

    private val items = ArrayList<RemoteEntry>()

    /** 当前焦点在哪一行，返回上一级时用来恢复位置 */
    private var focusedPosition = 0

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

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_entry, parent, false)
        val holder = VH(view)
        view.setOnClickListener {
            val pos = holder.adapterPosition
            if (pos != RecyclerView.NO_POSITION) onClick(items[pos])
        }
        view.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus && holder.adapterPosition != RecyclerView.NO_POSITION) {
                focusedPosition = holder.adapterPosition
            }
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
        holder.meta.text = when {
            e.isDir && when_.isNotEmpty() -> "文件夹 · $when_"
            e.isDir -> "文件夹"
            when_.isNotEmpty() -> "$when_ 修改"
            else -> ""
        }
        holder.size.text = if (e.isDir) "" else Fmt.size(e.size)
    }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.icon)
        val name: TextView = view.findViewById(R.id.name)
        val meta: TextView = view.findViewById(R.id.meta)
        val size: TextView = view.findViewById(R.id.size)
    }
}
