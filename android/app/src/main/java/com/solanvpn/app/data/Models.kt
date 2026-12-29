package com.solanvpn.app.data

data class Account(
    val username: String = "",
    val status: String = "",
    val isActive: Boolean = false,
    val expiresAt: String = "",
    val remainingDays: Int = 0,
    val remainingSeconds: Long = 0,
    val trafficLimitGb: Double? = null,
    val trafficUsedGb: Double = 0.0,
    val unlimited: Boolean = true,
    val remainingLabel: String = "",
    val maskedIp: String = "",
    val maxDevices: Int = 1,
    val isGuest: Boolean = false,
    val subscriptionKey: String = "",
    val referralCode: String = "",
    val referred: Boolean = false,
    val usedBytes: Long = 0L,
    val trafficLimitBytes: Long? = null,
    val trafficResetEpoch: Long = 0L,
    val createdAt: String = "",
)

data class HeartbeatResult(
    val account: Account,
    val disconnect: Boolean = false,
    val trafficResetEpoch: Long = 0L,
    /** True when the server answered 401/403 (blocked device or invalid session). */
    val authRejected: Boolean = false,
    val message: String = "",
)

data class ServerNode(
    val id: Long,
    val name: String,
    val countryCode: String,
    val countryName: String,
    val operatorTag: String,
    val dedicated: Boolean,
    val ai: Boolean,
    val recommended: Boolean,
    val configUri: String,
    val host: String,
    val port: Int,
    val maskedIp: String,
    val protocol: String,
)

data class DeviceRow(
    val id: Long,
    val deviceId: String,
    val model: String,
    val usedMb: Double,
    val active: Boolean,
    val lastSeen: String,
    val osVersion: String = "",
    val appVersion: String = "",
    val usedBytes: Long = 0L,
    val primary: Boolean = false,
)

data class NewsItem(
    val id: Long,
    val title: String,
    val body: String,
    val special: Boolean,
    val jalali: String,
)

data class FaqItem(val id: Long, val question: String, val answer: String)

data class DnsPreset(
    val id: Long,
    val name: String,
    val group: String,
    val primary: String,
    val secondary: String,
)

data class RoutedSite(val id: Long, val title: String, val domain: String)

data class TicketMessage(val id: Long, val sender: String, val body: String, val createdAt: String)

data class Ticket(
    val id: Long,
    val topic: String,
    val status: String,
    val messages: List<TicketMessage>,
)

data class Bootstrap(
    val brand: String = "SolanVPN",
    val guestEnabled: Boolean = false,
    val purchaseUrl: String = "",
    val supportUrl: String = "",
    val whatsappUrl: String = "",
    val telegramUrl: String = "",
    val instagramUrl: String = "",
    val resellerUrl: String = "",
    val dns: List<DnsPreset> = emptyList(),
)

data class AuthResult(val token: String, val account: Account)

data class CachedSession(
    val token: String,
    val apiBase: String,
    val account: Account,
    val servers: List<ServerNode>,
)

class ApiException(val status: Int, message: String) : Exception(message)

data class AppUpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val downloadUrl: String,
    val changelogFa: String = "",
    val force: Boolean = false,
)
