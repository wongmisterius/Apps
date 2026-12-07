package com.danilo.botonera

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.danilo.botonera.databinding.ItemSoundBinding

class SoundAdapter(
    private val onClick: (SoundButton) -> Unit,
    private val onLongClick: (SoundButton) -> Unit,
) : RecyclerView.Adapter<SoundAdapter.VH>() {

    var items: List<SoundButton> = emptyList()
        set(value) { field = value; notifyDataSetChanged() }

    class VH(val b: ItemSoundBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(ItemSoundBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.b.label.text = item.name
        holder.b.card.setCardBackgroundColor(item.color)
        holder.b.card.setOnClickListener { onClick(item) }
        holder.b.card.setOnLongClickListener { onLongClick(item); true }
    }
}
