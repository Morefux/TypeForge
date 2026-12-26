package com.morefux.typeforge.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.morefux.typeforge.R
import com.morefux.typeforge.data.FontProject
import java.text.DateFormat
import java.util.Date

class ProjectAdapter(
    private val open: (FontProject) -> Unit,
    private val delete: (FontProject) -> Unit,
) : RecyclerView.Adapter<ProjectAdapter.Holder>() {
    private val items = ArrayList<FontProject>()
    fun submit(projects: List<FontProject>) { items.clear(); items.addAll(projects); notifyDataSetChanged() }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
        LayoutInflater.from(parent.context).inflate(R.layout.item_project, parent, false)
    )
    override fun getItemCount() = items.size
    override fun onBindViewHolder(holder: Holder, position: Int) {
        val project = items[position]
        holder.name.text = project.name
        holder.time.text = "更新于 ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(project.updatedAt))}"
        holder.itemView.setOnClickListener { open(project) }
        holder.delete.setOnClickListener { delete(project) }
    }
    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val name: TextView = view.findViewById(R.id.projectName)
        val time: TextView = view.findViewById(R.id.projectTime)
        val delete: TextView = view.findViewById(R.id.deleteProject)
    }
}
