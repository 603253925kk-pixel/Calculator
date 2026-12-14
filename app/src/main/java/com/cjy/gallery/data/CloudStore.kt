package com.cjy.gallery.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Stores cloud credentials/tokens in EncryptedSharedPreferences. */
object CloudStore {

    private fun prefs(context: Context): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context,
            "cloud_secrets",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    // ---- Baidu ----
    fun baiduClientId(context: Context): String =
        prefs(context).getString("baidu_client_id", "") ?: ""

    fun baiduClientSecret(context: Context): String =
        prefs(context).getString("baidu_client_secret", "") ?: ""

    fun saveBaiduApp(context: Context, clientId: String, clientSecret: String) {
        prefs(context).edit()
            .putString("baidu_client_id", clientId.trim())
            .putString("baidu_client_secret", clientSecret.trim())
            .apply()
    }

    fun baiduAccessToken(context: Context): String =
        prefs(context).getString("baidu_access_token", "") ?: ""

    fun baiduRefreshToken(context: Context): String =
        prefs(context).getString("baidu_refresh_token", "") ?: ""

    fun baiduTokenExpiryMs(context: Context): Long =
        prefs(context).getLong("baidu_token_expiry", 0L)

    fun saveBaiduTokens(
        context: Context,
        accessToken: String,
        refreshToken: String,
        expiresInSec: Long
    ) {
        prefs(context).edit()
            .putString("baidu_access_token", accessToken)
            .putString("baidu_refresh_token", refreshToken)
            .putLong("baidu_token_expiry", System.currentTimeMillis() + expiresInSec * 1000)
            .apply()
    }

    fun clearBaiduTokens(context: Context) {
        prefs(context).edit()
            .remove("baidu_access_token")
            .remove("baidu_refresh_token")
            .remove("baidu_token_expiry")
            .apply()
    }

    fun baiduConnected(context: Context): Boolean = baiduAccessToken(context).isNotEmpty()

    // ---- Google Drive ----
    fun driveAccessToken(context: Context): String =
        prefs(context).getString("drive_access_token", "") ?: ""

    fun driveTokenExpiryMs(context: Context): Long =
        prefs(context).getLong("drive_token_expiry", 0L)

    fun saveDriveToken(context: Context, accessToken: String, expiresInSec: Long = 3600) {
        prefs(context).edit()
            .putString("drive_access_token", accessToken)
            .putLong("drive_token_expiry", System.currentTimeMillis() + expiresInSec * 1000)
            .apply()
    }

    fun clearDriveToken(context: Context) {
        prefs(context).edit()
            .remove("drive_access_token")
            .remove("drive_token_expiry")
            .apply()
    }

    fun driveConnected(context: Context): Boolean = driveAccessToken(context).isNotEmpty()
}
