package com.example.familydns.ui

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.example.familydns.databinding.ItemDnsServerBinding
import com.example.familydns.model.DnsServer

class DnsServerAdapter(
    private var items: List<DnsServer>,
    private var selectedId: String,
    private val onSelect: (DnsServer) -> Unit
) : RecyclerView.Adapter<DnsServerAdapter.ViewHolder>() {

    inner class ViewHolder(val binding: ItemDnsServerBinding) :
        RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemDnsServerBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ViewHolder(binding)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        with(holder.binding) {
            tvName.text = item.name
            tvUrl.text = item.dohUrl
            tvDesc.text = item.description
            tvCategory.text = item.category.labelAr

            if (!item.isReachable) {
                tvPing.text = "غير متاح"
                tvPing.setTextColor(Color.parseColor("#D32F2F"))
            } else if (item.pingMs >= 0) {
                tvPing.text = "${item.pingMs} ms"
                tvPing.setTextColor(
                    when {
                        item.pingMs < 80 -> Color.parseColor("#2E7D32")
                        item.pingMs < 180 -> Color.parseColor("#F57C00")
                        else -> Color.parseColor("#D32F2F")
                    }
                )
            } else {
                tvPing.text = "لم يُقَس"
                tvPing.setTextColor(Color.GRAY)
            }

            tvVerified.text = when (item.blockingVerified) {
                true -> "حظر مؤكد ✓"
                false -> "بدون حظر إعلانات"
                null -> ""
            }

            root.strokeWidth = if (item.id == selectedId) 4 else 1
            root.setOnClickListener { onSelect(item) }
        }
    }

    fun updateData(newItems: List<DnsServer>, newSelectedId: String) {
        items = newItems
        selectedId = newSelectedId
        notifyDataSetChanged()
    }
}
