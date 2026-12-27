package com.example.khatmpdf

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Base64
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.json.JSONObject
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.UUID
import kotlin.math.ceil

class LicenseStore(private val context: Context) {
    data class Status(
        val active: Boolean,
        val licensed: Boolean,
        val daysRemaining: Int,
        val deviceId: String,
        val message: String,
        val expiresAt: Long
    )

    private val prefs = context.getSharedPreferences("khatmpdf_license_v1", Context.MODE_PRIVATE)
    private val dayMs = 24L * 60L * 60L * 1000L
    private val publicKeyText = "MCowBQYDK2VwAyEAQCm4muQGDbwbZjepKddH+sW4oxBQ3vR0Qo2Ao8UimBs="
    private val cryptoProvider = BouncyCastleProvider()

    fun deviceId(): String {
        var id = prefs.getString("device_id_khatm", null)
        if (id.isNullOrBlank()) {
            val androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            val appSalt = "KhatmPDF:com.example.khatmpdf"
            id = if (!androidId.isNullOrBlank()) {
                val rawSeed = "$appSalt:$androidId"
                MessageDigest.getInstance("SHA-256").digest(rawSeed.toByteArray(Charsets.UTF_8))
                    .take(16).joinToString("") { "%02x".format(it.toInt() and 0xff) }
            } else {
                UUID.randomUUID().toString()
            }
            prefs.edit().putString("device_id_khatm", id).apply()
        }
        return id
    }

    @Synchronized
    fun status(): Status {
        val now = System.currentTimeMillis()
        val lastSeen = prefs.getLong("last_seen", 0L)
        if (lastSeen > 0L && now + 5 * 60 * 1000L < lastSeen) {
            prefs.edit().putBoolean("clock_rollback", true).apply()
        }
        if (now > lastSeen) {
            prefs.edit().putLong("last_seen", now).apply()
        }
        if (!prefs.contains("trial_started")) {
            prefs.edit().putLong("trial_started", now).apply()
        }
        val id = deviceId()
        if (prefs.getBoolean("clock_rollback", false)) {
            return Status(
                false,
                false,
                0,
                id,
                "تم رصد رجوع ساعة الهاتف إلى وقت سابق. يلزم ضبط الساعة الصحيحة.",
                0L
            )
        }
        val token = prefs.getString("license_token", null)
        var savedLicenseExpiry = 0L
        if (!token.isNullOrBlank()) {
            val expiry = verifyToken(token, id)
            if (expiry != null) {
                savedLicenseExpiry = expiry
                if (expiry > now) {
                    scheduleReminders(expiry)
                    return Status(
                        true,
                        true,
                        ceil((expiry - now).toDouble() / dayMs).toInt(),
                        id,
                        "الترخيص مفعل",
                        expiry
                    )
                }
            }
        }
        val start = prefs.getLong("trial_started", now)
        val expiry = start + 7L * dayMs
        if (now < expiry) {
            scheduleReminders(expiry)
            return Status(
                true,
                false,
                ceil((expiry - now).toDouble() / dayMs).toInt(),
                id,
                "الفترة المجانية",
                expiry
            )
        }
        return Status(
            false,
            false,
            0,
            id,
            "انتهت الفترة المجانية. أدخل رمز ترخيص أو تجديد.",
            if (savedLicenseExpiry > 0L) savedLicenseExpiry else expiry
        )
    }

    @Synchronized
    fun activate(token: String): Boolean {
        val id = deviceId()
        val expiry = verifyToken(token.trim(), id) ?: return false
        if (expiry <= System.currentTimeMillis()) return false
        prefs.edit()
            .putString("license_token", token.trim())
            .putBoolean("clock_rollback", false)
            .putLong("last_seen", System.currentTimeMillis())
            .apply()
        scheduleReminders(expiry)
        return true
    }

    private fun scheduleReminders(expiresAt: Long) {
        try {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val now = System.currentTimeMillis()
            for (days in listOf(7, 3, 1)) {
                val intent = Intent(context, LicenseReminderReceiver::class.java).putExtra("days", days)
                val pending = PendingIntent.getBroadcast(
                    context,
                    700 + days,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                alarmManager.cancel(pending)
                val triggerAt = expiresAt - days * dayMs
                if (triggerAt > now) {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun verifyToken(token: String, expectedDeviceId: String): Long? {
        return try {
            val envelopeBytes = Base64.decode(token, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val envelope = JSONObject(String(envelopeBytes, Charsets.UTF_8))
            val payloadBytes = Base64.decode(envelope.getString("payload"), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val signatureBytes = Base64.decode(envelope.getString("signature"), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val payloadText = String(payloadBytes, Charsets.UTF_8)
            val payload = JSONObject(payloadText)
            if (payload.optInt("v") != 1 || payload.optString("deviceId") != expectedDeviceId) return null
            val issuedAt = payload.optLong("issuedAt", 0L)
            val expiresAt = payload.optLong("expiresAt", 0L)
            if (issuedAt <= 0L || expiresAt <= issuedAt || issuedAt > System.currentTimeMillis() + 10 * 60 * 1000L) return null
            val keyBytes = Base64.decode(publicKeyText, Base64.DEFAULT)
            val publicKey = KeyFactory.getInstance("Ed25519", cryptoProvider).generatePublic(X509EncodedKeySpec(keyBytes))
            val verifier = Signature.getInstance("Ed25519", cryptoProvider)
            verifier.initVerify(publicKey)
            verifier.update(payloadBytes)
            if (verifier.verify(signatureBytes)) expiresAt else null
        } catch (_: Exception) {
            null
        }
    }
}
