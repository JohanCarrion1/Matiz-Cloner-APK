package com.apkcloner.app

import android.text.format.DateFormat
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.apkcloner.app.databinding.ItemApkBinding
import java.util.Date

class LibraryAdapter(private val onInstall: (SavedApk) -> Unit,
                     private val onMore: (SavedApk) -> Unit) : RecyclerView.Adapter<LibraryAdapter.Holder>() {
    private var items = emptyList<SavedApk>()
    private var busy = false
    fun submit(list: List<SavedApk>, isBusy: Boolean) {
        // Rebind installed state after returning from Android's installer, even when the index is unchanged.
        items = list
        busy = isBusy
        notifyDataSetChanged()
    }
    override fun getItemCount() = items.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
        ItemApkBinding.inflate(LayoutInflater.from(parent.context), parent, false))
    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(items[position])
    inner class Holder(private val binding: ItemApkBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: SavedApk) = with(binding) {
            val context = root.context
            val installed = CloneManager.isInstalled(context, item.packageName)
            apkName.text = item.label
            apkPackage.text = item.packageName
            apkDetails.text = "${Formatter.formatFileSize(context, item.size)} · ${DateFormat.getMediumDateFormat(context).format(Date(item.createdAt))}"
            apkStatus.text = if (installed) "INSTALADA" else if (item.imported) "IMPORTADO" else "LISTO PARA INSTALAR"
            apkLocation.text = if (item.exportUri.isNotBlank()) "Biblioteca + copia en Descargas" else "Guardado en tu biblioteca"
            installButton.text = if (installed) "Reinstalar" else "Instalar"
            installButton.isEnabled = !busy
            moreButton.isEnabled = !busy
            installButton.setOnClickListener { onInstall(item) }
            moreButton.contentDescription = "Opciones de ${item.label}"
            moreButton.setOnClickListener { onMore(item) }
        }
    }
}
