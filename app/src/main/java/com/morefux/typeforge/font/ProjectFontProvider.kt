package com.morefux.typeforge.font

import android.content.Context
import com.morefux.typeforge.data.FontProject
import com.morefux.typeforge.data.ProjectStore

object ProjectFontProvider {
    fun get(context: Context, project: FontProject): SfntFont {
        val file = ProjectStore(context).baseFontFile(project.id)
        return if (file.isFile) SfntFont(file.readBytes()) else BaseFontProvider.get(context)
    }
}
