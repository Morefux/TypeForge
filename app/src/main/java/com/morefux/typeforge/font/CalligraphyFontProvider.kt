package com.morefux.typeforge.font

import android.content.Context

data class CalligraphyFonts(
    val running: SfntFont,
    val grass: SfntFont,
)

object CalligraphyFontProvider {
    @Volatile
    private var cached: CalligraphyFonts? = null

    fun get(context: Context): CalligraphyFonts = cached ?: synchronized(this) {
        cached ?: CalligraphyFonts(
            running = context.assets.open("fonts/xing.ttf").use { SfntFont(it.readBytes()) },
            grass = context.assets.open("fonts/cao.ttf").use { SfntFont(it.readBytes()) },
        ).also { cached = it }
    }
}
