package com.solanvpn.app.vpn

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.solanvpn.app.data.SolanApi
import org.json.JSONObject
import kotlin.concurrent.thread

object PushRegistration {
    fun start(context: Context) {
        val app = context.applicationContext
        thread(name = "solan-fcm", isDaemon = true) {
            try {
                if (!ensureFirebase(app)) return@thread
                FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
                    upload(app, token)
                }
            } catch (_: Throwable) {
                // google-services.json is optional. Missing Firebase config must not crash the app.
            }
        }
    }

    fun upload(context: Context, token: String) {
        if (token.isBlank()) return
        val session = AnnounceSession.load(context) ?: return
        thread(name = "solan-fcm-upload", isDaemon = true) {
            runCatching { SolanApi().pushToken(session.first, session.second, token) }
        }
    }

    private fun ensureFirebase(context: Context): Boolean {
        if (FirebaseApp.getApps(context).isNotEmpty()) return true
        val options = optionsFromAssets(context) ?: return false
        FirebaseApp.initializeApp(context, options)
        return true
    }

    private fun optionsFromAssets(context: Context): FirebaseOptions? {
        return try {
            val text = context.assets.open("google-services.json").bufferedReader().use { it.readText() }
            val root = JSONObject(text)
            val project = root.getJSONObject("project_info")
            val client = root.getJSONArray("client").getJSONObject(0)
            val appId = client.getJSONObject("client_info").getString("mobilesdk_app_id")
            val apiKey = client.getJSONArray("api_key").getJSONObject(0).getString("current_key")
            FirebaseOptions.Builder()
                .setApplicationId(appId)
                .setApiKey(apiKey)
                .setProjectId(project.getString("project_id"))
                .setGcmSenderId(project.getString("project_number"))
                .build()
        } catch (_: Throwable) {
            null
        }
    }
}
