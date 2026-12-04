package com.nexusapps.videocallmoick.home

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.nexusapps.videocallmoick.R
import com.nexusapps.videocallmoick.databinding.ItemSupervisorBinding
import com.nexusapps.videocallmoick.net.models.SupervisorItem
import com.nexusapps.videocallmoick.socket.OnlineUser

class SupervisorAdapter(
    private val onClick: (SupervisorItem) -> Unit
) : RecyclerView.Adapter<SupervisorAdapter.VH>() {

    private var items: List<SupervisorItem> = emptyList()
    private var online: List<OnlineUser> = emptyList()

    fun submit(items: List<SupervisorItem>, online: List<OnlineUser>) {
        this.items = items
        this.online = online
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemSupervisorBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(items[position])
    }

    inner class VH(private val binding: ItemSupervisorBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: SupervisorItem) {
            val name = item.name.orEmpty()
            binding.tvName.text = name
            binding.tvRole.text = item.role.orEmpty()
            binding.tvAvatar.text = name.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
            val isOnline = online.any {
                it.userId.equals(name, true) || it.displayName.equals(name, true)
            }
            binding.onlineDot.setBackgroundResource(
                if (isOnline) R.drawable.bg_online_dot_on else R.drawable.bg_online_dot
            )
            binding.root.setOnClickListener { onClick(item) }
        }
    }
}
