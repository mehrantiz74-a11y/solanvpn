package com.solanvpn.app.util

import java.util.Calendar

fun gregorianToJalali(gy: Int, gm: Int, gd: Int): Triple<Int, Int, Int> {
    val gDays = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
    var year = gy
    var jy = if (year > 1600) {
        year -= 1600
        979
    } else {
        year -= 621
        0
    }
    val gy2 = if (gm > 2) year + 1 else year
    var days = (365 * year) + (gy2 + 3) / 4 - (gy2 + 99) / 100 + (gy2 + 399) / 400 - 80 + gd + gDays[gm - 1]
    jy += 33 * (days / 12053)
    days %= 12053
    jy += 4 * (days / 1461)
    days %= 1461
    if (days > 365) {
        jy += (days - 1) / 365
        days = (days - 1) % 365
    }
    val jm: Int
    val jd: Int
    if (days < 186) {
        jm = 1 + days / 31
        jd = 1 + (days % 31)
    } else {
        jm = 7 + (days - 186) / 30
        jd = 1 + ((days - 186) % 30)
    }
    return Triple(jy, jm, jd)
}

fun formatJalali(year: Int, month: Int, day: Int): String {
    val (jy, jm, jd) = gregorianToJalali(year, month, day)
    return "%04d/%02d/%02d".format(jy, jm, jd).toFaDigits()
}

private val JALALI_MONTHS = listOf(
    "", "فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور",
    "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند",
)

fun formatJalaliLong(year: Int, month: Int, day: Int): String {
    val (jy, jm, jd) = gregorianToJalali(year, month, day)
    return "تا ${jd.toString().toFaDigits()} ${JALALI_MONTHS[jm]} ${jy.toString().toFaDigits()}"
}

fun formatTodayJalali(now: Calendar = Calendar.getInstance()): String {
    return formatJalali(now.get(Calendar.YEAR), now.get(Calendar.MONTH) + 1, now.get(Calendar.DAY_OF_MONTH))
}
