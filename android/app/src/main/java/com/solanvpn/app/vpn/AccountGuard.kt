package com.solanvpn.app.vpn

object AccountGuard {
    private val inactive = setOf("limited", "expired", "disabled")

    fun shouldDisconnect(status: String, disconnect: Boolean): Boolean {
        return disconnect || status.trim().lowercase() in inactive
    }

    fun message(status: String): String {
        return when (status.trim().lowercase()) {
            "limited" -> "حجم اشتراک تمام شد"
            "expired" -> "اشتراک منقضی شده است"
            "disabled" -> "حساب غیرفعال شده است"
            else -> "اتصال به‌خاطر وضعیت حساب قطع شد"
        }
    }
}
