package com.tickip.switchyard

import android.app.Activity
import android.app.AlertDialog

/** A native, scrollable choice list for positioning without a drag gesture. */
object ButtonPositionDialog {
    fun show(activity: Activity, prefs: Prefs, onChanged: () -> Unit = {}): AlertDialog {
        val labels = arrayOf(
            R.string.button_top_left, R.string.button_top_center, R.string.button_top_right,
            R.string.button_middle_left, R.string.button_center, R.string.button_middle_right,
            R.string.button_bottom_left, R.string.button_bottom_center, R.string.button_bottom_right,
        ).map { activity.getString(it) }.toTypedArray()
        return AlertDialog.Builder(activity)
            .setTitle(R.string.move_switch_button)
            .setSingleChoiceItems(labels, ButtonPlace.presetIndex(prefs.buttonX, prefs.buttonY)) { box, index ->
                val (x, y) = ButtonPlace.presets[index]
                prefs.buttonX = x
                prefs.buttonY = y
                box.dismiss()
                onChanged()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
