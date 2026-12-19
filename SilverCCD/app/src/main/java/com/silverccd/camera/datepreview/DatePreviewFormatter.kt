package com.silverccd.camera.datepreview

import com.silverccd.camera.domain.model.DateStampMode
import java.util.Calendar

fun formatPreviewDateStamp(mode: DateStampMode, overrideYear: Int): String {
    if (mode == DateStampMode.OFF) return ""
    val cal = Calendar.getInstance()
    val yy = (overrideYear % 100).let { if (it < 0) 12 else it }
    val yyyy = overrideYear.coerceIn(1998, 2099)
    val mm = cal.get(Calendar.MONTH) + 1
    val dd = cal.get(Calendar.DAY_OF_MONTH)
    val hh = cal.get(Calendar.HOUR_OF_DAY)
    val min = cal.get(Calendar.MINUTE)
    return when (mode) {
        DateStampMode.OFF -> ""
        DateStampMode.DATE -> "'%02d %02d %02d".format(yy, mm, dd)
        DateStampMode.DATE_TIME -> "%04d.%02d.%02d %02d:%02d".format(yyyy, mm, dd, hh, min)
    }
}
