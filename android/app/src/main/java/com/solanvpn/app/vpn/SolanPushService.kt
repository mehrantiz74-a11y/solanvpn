package com.solanvpn.app.vpn

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.solanvpn.app.data.NewsItem

class SolanPushService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        PushRegistration.upload(this, token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val id = data["id"]?.toLongOrNull() ?: return
        val item = NewsItem(
            id = id,
            title = data["title"] ?: message.notification?.title.orEmpty(),
            body = data["body"] ?: message.notification?.body.orEmpty(),
            special = data["is_special"] == "1" || data["is_special"] == "true",
            jalali = data["jalali_date"].orEmpty(),
        )
        AnnouncementInbox.deliver(this, item)
    }
}
