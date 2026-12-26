package com.morefux.typeforge.font

import android.content.Context

object BaseFontProvider {
    @Volatile private var cached: SfntFont? = null

    fun get(context: Context): SfntFont = cached ?: synchronized(this) {
        cached ?: context.assets.open("fonts/base.ttf").use { SfntFont(it.readBytes()) }.also { cached = it }
    }
}
