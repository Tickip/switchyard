package com.tickip.switchyard

/** One committed Back event consumes the first applicable foreground action. */
internal object BackOrder {
    fun invoke(fullscreen: () -> Boolean, find: () -> Boolean, history: () -> Boolean,
               background: () -> Unit) {
        if (fullscreen()) return
        if (find()) return
        if (history()) return
        background()
    }
}
