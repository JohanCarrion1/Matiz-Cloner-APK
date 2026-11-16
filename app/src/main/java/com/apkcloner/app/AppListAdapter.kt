package com.apkcloner.app

import kotlinx.coroutines.*
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.apkcloner.app.databinding.ItemAppBinding

class AppListAdapter(
    private val onClick: (AppEntry) -> Unit
) : RecyclerView.Adapter<AppListAdapter.Holder>() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        scope.coroutineContext.cancelChildren()
        super.onDetachedFromRecyclerView(recyclerView)
    }
    override fun onViewRecycled(holder: Holder) { holder.iconJob?.cancel(); super.onViewRecycled(holder) }

    private val items = mutableListOf<AppEntry>()

    fun submitList(newList: List<AppEntry>) {
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize() = items.size
            override fun getNewListSize() = newList.size
            override fun areItemsTheSame(a: Int, b: Int) =
                items[a].packageName == newList[b].packageName
            override fun areContentsTheSame(a: Int, b: Int) =
                items[a].appName == newList[b].appName &&
                items[a].versionName == newList[b].versionName &&
                items[a].sourceDir == newList[b].sourceDir &&
                items[a].isUserApp == newList[b].isUserApp
        })
        items.clear()
        items.addAll(newList)
        diff.dispatchUpdatesTo(this)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemAppBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount() = items.size

    inner class Holder(private val binding: ItemAppBinding) :
        RecyclerView.ViewHolder(binding.root) {

        var iconJob: Job? = null
        fun bind(entry: AppEntry) = with(binding) {
            iconJob?.cancel()
            icon.setImageResource(R.drawable.ic_apps)
            iconJob = scope.launch {
                AppIcons.load(root.context, entry.packageName)?.let { icon.setImageDrawable(it) }
            }
            appName.text = entry.appName
            packageInfo.text = if (entry.isUserApp) {
                "${entry.packageName} · v${entry.versionName}"
            } else {
                "${entry.packageName} · v${entry.versionName} · sistema"
            }
            root.setOnClickListener { onClick(entry) }
        }
    }
}
