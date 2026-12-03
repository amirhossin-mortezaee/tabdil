package ir.tabdil.app

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import ir.tabdil.app.data.Transcript
import ir.tabdil.app.data.TranscriptStore
import ir.tabdil.app.databinding.ItemTranscriptBinding

class HistoryAdapter(
    private val onOpen: (String) -> Unit,
    private val onDelete: (Transcript) -> Unit,
) : RecyclerView.Adapter<HistoryAdapter.Holder>() {

    private val items = ArrayList<Transcript>()

    fun submit(list: List<Transcript>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemTranscriptBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        return Holder(binding)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(items[position])
    }

    inner class Holder(
        private val binding: ItemTranscriptBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: Transcript) {
            binding.textTitle.text = item.title.ifBlank {
                binding.root.context.getString(R.string.transcript_title)
            }
            val duration = if (item.durationMs > 0) {
                " • " + TranscriptStore.formatDuration(item.durationMs)
            } else {
                ""
            }
            binding.textMeta.text = FileKind.sourceLabel(binding.root.context, item.source) +
                duration + " • " + TranscriptStore.formatDate(item.createdAt)
            binding.textPreview.text = item.text.replace('\n', ' ').take(160)
            binding.root.setOnClickListener { onOpen(item.id) }
            binding.btnDelete.setOnClickListener { onDelete(item) }
        }
    }
}
