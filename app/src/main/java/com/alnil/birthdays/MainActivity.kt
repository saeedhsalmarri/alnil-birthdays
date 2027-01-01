package com.alnil.birthdays

import android.Manifest
import android.app.*
import android.content.*
import android.graphics.*
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.color.ColorProvider as DayNightColorProvider
import androidx.glance.layout.Alignment as GlanceAlignment
import androidx.glance.layout.Column as GlanceColumn
import androidx.glance.layout.Spacer as GlanceSpacer
import androidx.glance.layout.fillMaxSize as glanceFillMaxSize
import androidx.glance.layout.height as glanceHeight
import androidx.glance.layout.padding as glancePadding
import androidx.glance.text.FontWeight as GlanceFontWeight
import androidx.glance.text.Text as GlanceText
import androidx.glance.text.TextAlign as GlanceTextAlign
import androidx.glance.text.TextStyle as GlanceTextStyle
import androidx.glance.unit.ColorProvider
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.time.*
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID

/* ==================== النماذج وحساب الموعد القادم ==================== */

enum class ReminderUnit(val label: String, val minutesPerUnit: Long) {
    MINUTE("دقيقة", 1L),
    HOUR("ساعة", 60L),
    DAY("يوم", 1440L),
    WEEK("أسبوع", 10080L),
    YEAR("سنة", 525600L)
}

data class ReminderPreset(val offsetMinutes: Long, val label: String)

val reminderPresets = listOf(
    ReminderPreset(0L, "🎂 وقت المناسبة"),
    ReminderPreset(15L, "قبل 15 دقيقة"),
    ReminderPreset(60L, "قبل ساعة"),
    ReminderPreset(360L, "قبل 6 ساعات"),
    ReminderPreset(1440L, "قبل يوم"),
    ReminderPreset(4320L, "قبل 3 أيام"),
    ReminderPreset(10080L, "قبل أسبوع"),
    ReminderPreset(43200L, "قبل شهر")
)

fun formatReminderLabel(offsetMinutes: Long): String {
    if (offsetMinutes <= 0L) return "🎂 وقت المناسبة"
    return when (offsetMinutes) {
        15L -> "قبل 15 دقيقة"
        60L -> "قبل ساعة"
        360L -> "قبل 6 ساعات"
        1440L -> "قبل يوم"
        4320L -> "قبل 3 أيام"
        10080L -> "قبل أسبوع"
        43200L -> "قبل شهر"
        525600L -> "قبل سنة"
        else -> when {
            offsetMinutes % 525600L == 0L -> {
                val y = offsetMinutes / 525600L
                if (y == 1L) "قبل سنة" else "قبل $y سنة"
            }
            offsetMinutes % 10080L == 0L -> {
                val w = offsetMinutes / 10080L
                if (w == 1L) "قبل أسبوع" else "قبل $w أسبوع"
            }
            offsetMinutes % 1440L == 0L -> {
                val d = offsetMinutes / 1440L
                if (d == 1L) "قبل يوم" else "قبل $d يوم"
            }
            offsetMinutes % 60L == 0L -> {
                val h = offsetMinutes / 60L
                if (h == 1L) "قبل ساعة" else "قبل $h ساعة"
            }
            else -> "قبل $offsetMinutes دقيقة"
        }
    }
}

enum class Gender { MALE, FEMALE }

enum class CardLang(val flag: String, val label: String) {
    AR("🇦🇪", "عربي"),
    EN("🇬🇧", "English"),
    FIL("🇵🇭", "Filipino")
}

const val TRASH_RETENTION_DAYS = 30L
const val TRASH_RETENTION_MILLIS = TRASH_RETENTION_DAYS * 24L * 60L * 60L * 1000L

data class BirthdayEvent(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val year: Int,
    val month: Int,
    val day: Int,
    val gender: Gender = Gender.MALE,
    val cardLang: CardLang = detectLanguage(name),
    val remindDayBefore: Boolean = true,
    val remindOnDay: Boolean = true,
    val eventType: String? = null,
    val repeatYearly: Boolean = true,
    val repeatYearlyConfigured: Boolean? = null,
    val reminderOffsetsMinutes: List<Long>? = null,
    val deletedAt: Long? = null,
    val isHidden: Boolean = false
) {
    val isLegacyCountdown: Boolean
        get() = eventType.equals("COUNTDOWN", ignoreCase = true)

    val isDeleted: Boolean
        get() = deletedAt != null

    fun isExpiredInTrash(nowMillis: Long = System.currentTimeMillis()): Boolean {
        val deleted = deletedAt ?: return false
        return (nowMillis - deleted) >= TRASH_RETENTION_MILLIS
    }

    fun trashDaysRemaining(nowMillis: Long = System.currentTimeMillis()): Int {
        val deleted = deletedAt ?: return TRASH_RETENTION_DAYS.toInt()
        val remainingMs = (deleted + TRASH_RETENTION_MILLIS) - nowMillis
        if (remainingMs < 86_400_000L) return 0
        return ((remainingMs + 86_400_000L - 1L) / 86_400_000L)
            .toInt()
            .coerceIn(1, TRASH_RETENTION_DAYS.toInt())
    }

    val effectiveRepeatYearly: Boolean
        get() = if (repeatYearlyConfigured == true) repeatYearly else true

    fun effectiveReminders(): List<Long> {
        val explicit = reminderOffsetsMinutes
        if (explicit != null) {
            return explicit.filter { it >= 0L }.distinct().sorted()
        }
        val legacy = mutableListOf<Long>()
        if (remindDayBefore) legacy.add(1440L)
        if (remindOnDay) legacy.add(0L)
        return legacy.sorted()
    }

    fun normalized(): BirthdayEvent {
        val safeName = name
        val safeGender = runCatching { gender }.getOrNull() ?: Gender.MALE
        val safeLang = runCatching { cardLang }.getOrNull() ?: detectLanguage(safeName)
        val resolvedReminders = effectiveReminders()
        val resolvedRepeat = effectiveRepeatYearly
        return copy(
            id = id.ifBlank { UUID.randomUUID().toString() },
            gender = safeGender,
            cardLang = safeLang,
            eventType = null,
            repeatYearly = resolvedRepeat,
            repeatYearlyConfigured = true,
            remindDayBefore = resolvedReminders.contains(1440L),
            remindOnDay = resolvedReminders.contains(0L),
            reminderOffsetsMinutes = resolvedReminders,
            deletedAt = deletedAt,
            isHidden = isHidden
        )
    }

    fun nextOccurrence(now: LocalDate = LocalDate.now()): LocalDate {
        var target = safeDate(now.year, month, day)
        if (target.isBefore(now)) target = safeDate(now.year + 1, month, day)
        return target
    }

    fun nextTargetDateTime(now: LocalDateTime = LocalDateTime.now()): LocalDateTime =
        nextOccurrence(now.toLocalDate()).atStartOfDay()

    fun baseReminderDateTimeForYear(targetYear: Int): LocalDateTime =
        safeDate(targetYear, month, day).atTime(9, 0, 0)

    fun isBirthdayToday(now: LocalDateTime = LocalDateTime.now()): Boolean =
        nextOccurrence(now.toLocalDate()) == now.toLocalDate()

    fun turningAge(now: LocalDate = LocalDate.now()): Int =
        turningAgeForYear(nextOccurrence(now).year)

    fun turningAgeForYear(targetYear: Int): Int =
        (targetYear - year).coerceAtLeast(1)

    fun countdownParts(now: LocalDateTime = LocalDateTime.now()): CountdownQuad {
        if (isBirthdayToday(now)) {
            return CountdownQuad(0, 0, 0, 0)
        }
        val target = nextTargetDateTime(now)
        val totalSec = ChronoUnit.SECONDS.between(now, target).coerceAtLeast(0)
        return CountdownQuad(
            days = totalSec / 86400,
            hours = (totalSec % 86400) / 3600,
            mins = (totalSec % 3600) / 60,
            secs = totalSec % 60
        )
    }

    fun daysRemaining(now: LocalDateTime = LocalDateTime.now()): Long =
        countdownParts(now).days

    fun sortKey(now: LocalDateTime = LocalDateTime.now()): Long {
        if (isBirthdayToday(now)) return 0L
        return ChronoUnit.SECONDS.between(now, nextTargetDateTime(now)).coerceAtLeast(1L)
    }

    fun widgetRemainingLabel(now: LocalDateTime = LocalDateTime.now()): String {
        val q = countdownParts(now)
        return when {
            isBirthdayToday(now) -> "اليوم! 🎉"
            q.days == 0L && q.hours == 0L -> "${q.mins}د ${q.secs}ث"
            q.days == 0L -> "${q.hours}س ${q.mins}د"
            else -> "متبقي ${q.days} يوم"
        }
    }

    private fun safeDate(y: Int, m: Int, d: Int): LocalDate {
        val safeYear = y.coerceIn(1900, 9999)
        val ym = YearMonth.of(safeYear, m.coerceIn(1, 12))
        return LocalDate.of(safeYear, ym.monthValue, d.coerceIn(1, ym.lengthOfMonth()))
    }
}

data class CountdownQuad(
    val days: Long,
    val hours: Long,
    val mins: Long,
    val secs: Long
)

fun detectLanguage(name: String): CardLang {
    if (name.any { it in '\u0600'..'\u06FF' }) return CardLang.AR
    val lower = name.lowercase(Locale.ROOT)
    val filHints = listOf(
        "santos", "reyes", "cruz", "bautista", "garcia",
        "mendoza", "villanueva", "delos", "ramos", "aquino", "marisol", "jayson"
    )
    if (filHints.any { lower.contains(it) }) return CardLang.FIL
    return CardLang.EN
}

/* ==================== التخزين المحلي وسلة المحذوفات ==================== */

class EventRepository(context: Context) {
    private val prefs = context.getSharedPreferences("alnil_birthdays_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()

    fun loadAllEvents(nowMillis: Long = System.currentTimeMillis()): List<BirthdayEvent> {
        val json = prefs.getString("events", null) ?: return defaultEvents()
        val type = object : TypeToken<List<BirthdayEvent>>() {}.type
        return runCatching {
            gson.fromJson<List<BirthdayEvent>>(json, type)
                ?.filterNot { it.isLegacyCountdown || it.isExpiredInTrash(nowMillis) }
                ?.map { it.normalized() }
                ?: defaultEvents()
        }.getOrElse { defaultEvents() }
    }

    fun loadActiveEvents(nowMillis: Long = System.currentTimeMillis()): List<BirthdayEvent> =
        loadAllEvents(nowMillis).filterNot { it.isDeleted }

    fun loadEvents(nowMillis: Long = System.currentTimeMillis()): List<BirthdayEvent> =
        loadAllEvents(nowMillis).filter { !it.isDeleted && !it.isHidden }

    fun loadTrashedEvents(nowMillis: Long = System.currentTimeMillis()): List<BirthdayEvent> =
        loadAllEvents(nowMillis)
            .filter { it.isDeleted }
            .sortedByDescending { it.deletedAt ?: 0L }

    fun purgeExpiredTrash(context: Context, nowMillis: Long = System.currentTimeMillis()): List<BirthdayEvent> {
        val json = prefs.getString("events", null) ?: return defaultEvents()
        val type = object : TypeToken<List<BirthdayEvent>>() {}.type
        val raw = runCatching { gson.fromJson<List<BirthdayEvent>>(json, type) }.getOrNull() ?: return defaultEvents()

        val removed = mutableListOf<BirthdayEvent>()
        val kept = mutableListOf<BirthdayEvent>()
        for (ev in raw) {
            if (ev.isLegacyCountdown || ev.isExpiredInTrash(nowMillis)) {
                removed.add(ev)
            } else {
                kept.add(ev.normalized())
            }
        }

        removed.forEach { ev ->
            if (ev.id.isNotBlank()) ReminderScheduler.cancelById(context, ev.id)
        }
        kept.filter { it.isDeleted }.forEach { ev ->
            if (ev.id.isNotBlank()) ReminderScheduler.cancelById(context, ev.id)
        }

        if (removed.isNotEmpty()) {
            saveAllEvents(kept)
        }

        val activeIds = kept.filterNot { it.isDeleted }.mapNotNull { it.id.takeIf(String::isNotBlank) }.toSet()
        ReminderScheduler.cancelOrphanedAlarms(context, activeIds)
        return kept
    }

    fun saveAllEvents(list: List<BirthdayEvent>) {
        val cleaned = list.filterNot { it.isLegacyCountdown }.map { it.normalized() }
        prefs.edit().putString("events", gson.toJson(cleaned)).commit()
    }

    fun getColumns(): Int = prefs.getInt("columns", 2)
    fun setColumns(cols: Int) = prefs.edit().putInt("columns", cols).apply()

    fun getThemeIndex(): Int = prefs.getInt("theme_idx", 0)
    fun setThemeIndex(idx: Int) = prefs.edit().putInt("theme_idx", idx).apply()

    private fun defaultEvents() = listOf(
        BirthdayEvent(name = "أحمد المنصوري", year = 1998, month = 1, day = 15, gender = Gender.MALE, cardLang = CardLang.AR, repeatYearly = true, repeatYearlyConfigured = true),
        BirthdayEvent(name = "Sofia Miller", year = 2001, month = 2, day = 20, gender = Gender.FEMALE, cardLang = CardLang.EN, repeatYearly = true, repeatYearlyConfigured = true),
        BirthdayEvent(name = "Maria Santos", year = 1999, month = 3, day = 10, gender = Gender.FEMALE, cardLang = CardLang.FIL, repeatYearly = true, repeatYearlyConfigured = true)
    )
}

/* ==================== إعدادات الأمان وقفل التطبيق والخصوصية ==================== */

class SecurityPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("alnil_security_prefs", Context.MODE_PRIVATE)

    var isAppLockEnabled: Boolean
        get() = prefs.getBoolean("app_lock_enabled", false)
        set(value) {
            prefs.edit().putBoolean("app_lock_enabled", value).commit()
        }

    var hidePrivateContent: Boolean
        get() = prefs.getBoolean("hide_private_content", true)
        set(value) {
            prefs.edit().putBoolean("hide_private_content", value).commit()
        }

    val shouldHidePrivateContent: Boolean
        get() = isAppLockEnabled && hidePrivateContent
}

object AppLockAuthenticator {
    fun allowedAuthenticators(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        }

    fun canAuthenticate(context: Context): Boolean {
        val biometricStatus = BiometricManager.from(context).canAuthenticate(allowedAuthenticators())
        if (biometricStatus == BiometricManager.BIOMETRIC_SUCCESS) return true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            val km = context.getSystemService(KeyguardManager::class.java)
            if (km?.isDeviceSecure == true) return true
        }
        return false
    }

    fun authenticate(
        activity: FragmentActivity,
        title: String = activity.getString(R.string.biometric_prompt_title),
        subtitle: String = activity.getString(R.string.biometric_prompt_subtitle),
        requireDeviceLock: Boolean = false,
        onStarted: () -> Unit,
        onSuccess: () -> Unit,
        onErrorOrCancelled: () -> Unit
    ) {
        if (!canAuthenticate(activity)) {
            if (requireDeviceLock) {
                onErrorOrCancelled()
            } else {
                onSuccess()
            }
            return
        }
        onStarted()
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    onErrorOrCancelled()
                }
            }
        )
        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setAllowedAuthenticators(allowedAuthenticators())
        } else {
            @Suppress("DEPRECATION")
            builder.setDeviceCredentialAllowed(true)
        }
        runCatching { prompt.authenticate(builder.build()) }.onFailure { onErrorOrCancelled() }
    }
}

/* ==================== منبهات التذكير بنغمة إشعارات الهاتف ==================== */

object ReminderScheduler {
    const val CHANNEL_ID = "alnil_birthday_reminders"
    private const val REGISTRY_PREFS = "alnil_alarm_registry"

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val defaultTone = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val audioAttr = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val channel = NotificationChannel(
            CHANNEL_ID,
            "تذكيرات النيل لأعياد الميلاد",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "تنبيهات مرنة ومتعددة لأعياد الميلاد بنغمة إشعارات الهاتف"
            setSound(defaultTone, audioAttr)
            enableVibration(true)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        nm.createNotificationChannel(channel)
    }

    fun openSystemToneSettings(context: Context) {
        ensureChannel(context)
        val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL_ID)
        }
        context.startActivity(intent)
    }

    fun cancel(context: Context, event: BirthdayEvent) {
        cancelById(context, event.id)
    }

    fun cancelById(context: Context, eventId: String) {
        val am = context.getSystemService(AlarmManager::class.java)
        val reg = context.getSharedPreferences(REGISTRY_PREFS, Context.MODE_PRIVATE)
        val codes = mutableSetOf(
            (eventId.hashCode() * 31) + 1,
            (eventId.hashCode() * 31) + 2
        )
        reg.getString(eventId, null)
            ?.split(",")
            ?.mapNotNull { it.toIntOrNull() }
            ?.let { codes.addAll(it) }

        for (reqCode in codes) {
            val intent = Intent(context, ReminderReceiver::class.java)
            val pi = PendingIntent.getBroadcast(
                context, reqCode, intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pi != null) {
                am.cancel(pi)
                pi.cancel()
            }
        }
        reg.edit().remove(eventId).apply()
    }

    fun cancelOrphanedAlarms(context: Context, validIds: Set<String>) {
        val reg = context.getSharedPreferences(REGISTRY_PREFS, Context.MODE_PRIVATE)
        val orphanedIds = reg.all.keys.filterNot { it in validIds }
        orphanedIds.forEach { cancelById(context, it) }
    }

    fun rescheduleAll(context: Context) {
        ensureChannel(context)
        val repo = EventRepository(context)
        repo.purgeExpiredTrash(context)
        val now = LocalDateTime.now()
        repo.loadActiveEvents().forEach { ev ->
            schedule(context, ev, now)
        }
    }

    fun schedule(context: Context, event: BirthdayEvent, now: LocalDateTime = LocalDateTime.now()) {
        ensureChannel(context)
        cancel(context, event)
        if (event.isLegacyCountdown || event.isDeleted) return
        val ev = event.normalized()

        val am = context.getSystemService(AlarmManager::class.java)
        val initialBase = ev.nextOccurrence(now.toLocalDate()).atTime(9, 0, 0)

        val scheduledCodes = mutableListOf<Int>()
        for (offsetMin in ev.effectiveReminders()) {
            var baseYear = initialBase.year
            var baseTime = ev.baseReminderDateTimeForYear(baseYear)
            var trigger = baseTime.minusMinutes(offsetMin)

            if (!trigger.isAfter(now) && ev.effectiveRepeatYearly) {
                var guard = 0
                while (!trigger.isAfter(now) && guard < 10) {
                    baseYear += 1
                    baseTime = ev.baseReminderDateTimeForYear(baseYear)
                    trigger = baseTime.minusMinutes(offsetMin)
                    guard++
                }
            }

            if (trigger.isAfter(now)) {
                val reqCode = (ev.id.hashCode() * 31) + (offsetMin.hashCode() * 17) + 100
                val ageForOccurrence = ev.turningAgeForYear(baseTime.year)
                setExact(context, am, ev, trigger, offsetMin, reqCode, ageForOccurrence)
                scheduledCodes.add(reqCode)
            }
        }
        if (scheduledCodes.isNotEmpty()) {
            context.getSharedPreferences(REGISTRY_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(ev.id, scheduledCodes.joinToString(","))
                .apply()
        }
    }

    private fun setExact(
        context: Context,
        am: AlarmManager,
        ev: BirthdayEvent,
        trigger: LocalDateTime,
        offsetMin: Long,
        reqCode: Int,
        ageForOccurrence: Int
    ) {
        val millis = trigger.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            putExtra("eventId", ev.id)
            putExtra("name", ev.name)
            putExtra("age", ageForOccurrence)
            putExtra("dayBefore", offsetMin == 1440L)
            putExtra("offsetMin", offsetMin)
            putExtra("gender", ev.gender.name)
            putExtra("repeatYearly", ev.effectiveRepeatYearly)
            putExtra("isHidden", ev.isHidden)
        }
        val pi = PendingIntent.getBroadcast(
            context, reqCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pi)
        } else {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pi)
        }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.getStringExtra("eventType").equals("COUNTDOWN", ignoreCase = true)) {
            val legacyId = intent.getStringExtra("eventId")
            if (!legacyId.isNullOrBlank()) {
                ReminderScheduler.cancelById(context, legacyId)
            }
            return
        }

        ReminderScheduler.ensureChannel(context)
        val name = intent.getStringExtra("name") ?: return
        val eventId = intent.getStringExtra("eventId") ?: name
        val repo = EventRepository(context)
        val allEvents = repo.loadAllEvents()
        val matched = allEvents.firstOrNull { it.id == eventId }
        if (matched != null && matched.isDeleted) {
            ReminderScheduler.cancelById(context, eventId)
            return
        }
        val savedEvent = matched?.takeUnless { it.isDeleted }
        val isHiddenPerson = (savedEvent?.isHidden == true) || intent.getBooleanExtra("isHidden", false)

        val age = intent.getIntExtra("age", savedEvent?.turningAge() ?: 1)
        val legacyDayBefore = intent.getBooleanExtra("dayBefore", true)
        val rawOffset = intent.getLongExtra("offsetMin", -1L)
        val offsetMin = if (rawOffset >= 0L) rawOffset else if (legacyDayBefore) 1440L else 0L
        val isFemale = intent.getStringExtra("gender") == Gender.FEMALE.name
        val offsetLabel = formatReminderLabel(offsetMin)

        val genericTitle = context.getString(R.string.app_name)
        val genericBody = context.getString(R.string.notif_locked_public_text)

        val title: String
        val body: String
        if (isHiddenPerson) {
            title = genericTitle
            body = genericBody
        } else {
            val verb = if (isFemale) "تُتم" else "يُتم"
            if (offsetMin == 0L) {
                title = "🎂 اليوم عيد ميلاد $name!"
                body = "$name $verb $age عاماً — اضغط لإرسال بطاقة التهنئة."
            } else {
                title = "⏰ تذكير ($offsetLabel): عيد ميلاد $name"
                body = "$name $verb $age عاماً — اضغط لتجهيز بطاقة التهنئة."
            }
        }

        val notifId = eventId.hashCode() xor offsetMin.hashCode()
        val openIntent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openApp = PendingIntent.getActivity(
            context, notifId, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val hidePrivate = isHiddenPerson || SecurityPreferences(context).shouldHidePrivateContent
        val builder = NotificationCompat.Builder(context, ReminderScheduler.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openApp)

        if (hidePrivate) {
            val publicVersion = NotificationCompat.Builder(context, ReminderScheduler.CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(genericTitle)
                .setContentText(genericBody)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(openApp)
                .build()
            builder
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion)
        }

        context.getSystemService(NotificationManager::class.java)
            .notify(notifId, builder.build())

        /* إعادة الجدولة التلقائية للسنة القادمة لكل عيد ميلاد مفعّل فيه التكرار السنوي */
        if (savedEvent != null && savedEvent.effectiveRepeatYearly) {
            ReminderScheduler.schedule(context, savedEvent, LocalDateTime.now().plusSeconds(2))
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            ReminderScheduler.rescheduleAll(context)
        }
    }
}

/* ==================== استوديو بطاقات التهنئة (12 تصميماً × 3 لغات) ==================== */

data class CardDesign(
    val id: Int,
    val name: String,
    val startColor: Int,
    val endColor: Int,
    val accentColor: Int,
    val emoji: String
)

object CardStudioEngine {
    val designs = listOf(
        CardDesign(1, "النيل الملكي", 0xFF0A2463.toInt(), 0xFF1E88E5.toInt(), 0xFFFFD54F.toInt(), "🎂"),
        CardDesign(2, "ذهبي فاخر", 0xFF1C1917.toInt(), 0xFF44403C.toInt(), 0xFFF59E0B.toInt(), "👑"),
        CardDesign(3, "وردي مخملي", 0xFF831843.toInt(), 0xFFEC4899.toInt(), 0xFFFDE68A.toInt(), "🌸"),
        CardDesign(4, "زمردي أنيق", 0xFF064E3B.toInt(), 0xFF10B981.toInt(), 0xFFA7F3D0.toInt(), "✨"),
        CardDesign(5, "غروب دافئ", 0xFF7C2D12.toInt(), 0xFFF97316.toInt(), 0xFFFEF08A.toInt(), "🎉"),
        CardDesign(6, "بنفسجي ليلي", 0xFF312E81.toInt(), 0xFF7C3AED.toInt(), 0xFFDDD6FE.toInt(), "🎈"),
        CardDesign(7, "تركواز بحري", 0xFF134E4A.toInt(), 0xFF14B8A6.toInt(), 0xFFCCFBF1.toInt(), "🎁"),
        CardDesign(8, "قرمزي احتفالي", 0xFF7F1D1D.toInt(), 0xFFEF4444.toInt(), 0xFFFECACA.toInt(), "🎊"),
        CardDesign(9, "لؤلؤي ناعم", 0xFF334155.toInt(), 0xFF64748B.toInt(), 0xFFE2E8F0.toInt(), "💐"),
        CardDesign(10, "سماء الفجر", 0xFF1E3A8A.toInt(), 0xFF38BDF8.toInt(), 0xFFE0F2FE.toInt(), "🌟"),
        CardDesign(11, "لافندر حالم", 0xFF581C87.toInt(), 0xFFC084FC.toInt(), 0xFFFAE8FF.toInt(), "🦋"),
        CardDesign(12, "كلاسيك فحمي", 0xFF0F172A.toInt(), 0xFF334155.toInt(), 0xFF38BDF8.toInt(), "🥂")
    )

    fun defaultMessage(lang: CardLang, gender: Gender): String = when (lang) {
        CardLang.AR -> if (gender == Gender.FEMALE)
            "كل عام وأنتِ بألف خير، أتمنى لكِ عاماً مليئاً بالسعادة والنجاح وتحقيق الأمنيات"
        else
            "كل عام وأنت بألف خير، أتمنى لك عاماً مليئاً بالصحة والسعادة والتوفيق الدائم"
        CardLang.EN ->
            "Wishing you a wonderful birthday filled with joy, good health, and unforgettable moments!"
        CardLang.FIL ->
            "Maligayang Kaarawan! Nawa'y pagpalain ka ng masayang taon, mabuting kalusugan, at tagumpay!"
    }

    fun renderBitmap(ev: BirthdayEvent, design: CardDesign, lang: CardLang, msg: String): Bitmap {
        val size = 1080
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)

        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, size.toFloat(), size.toFloat(), design.startColor, design.endColor, Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bg)

        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = design.accentColor
            style = Paint.Style.STROKE
            strokeWidth = 6f
            alpha = 185
        }
        c.drawRoundRect(RectF(48f, 48f, size - 48f, size - 48f), 48f, 48f, border)

        val headline = when (lang) {
            CardLang.AR -> "عيد ميلاد سعيد"
            CardLang.EN -> "Happy Birthday!"
            CardLang.FIL -> "Maligayang Kaarawan!"
        }
        val age = ev.turningAge()
        val ageLine = when (lang) {
            CardLang.AR -> if (ev.gender == Gender.FEMALE) "تُتم $age عاماً" else "يُتم $age عاماً"
            CardLang.EN -> "Turning $age Today!"
            CardLang.FIL -> "Ika-$age Kaarawan!"
        }
        val footer = when (lang) {
            CardLang.AR -> "مع أطيب التمنيات • النيل لأعياد الميلاد"
            CardLang.EN -> "With warmest wishes • Al-Nil Birthdays"
            CardLang.FIL -> "Mula sa puso • Al-Nil Birthdays"
        }

        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            color = Color.WHITE
        }
        p.textSize = 120f; c.drawText(design.emoji, size / 2f, 230f, p)
        p.color = design.accentColor; p.textSize = 68f; p.isFakeBoldText = true; c.drawText(headline, size / 2f, 350f, p)
        p.color = Color.WHITE; p.textSize = 84f; c.drawText(ev.name, size / 2f, 490f, p)
        p.color = design.accentColor; p.textSize = 46f; c.drawText("★  $ageLine  ★", size / 2f, 585f, p)
        p.color = Color.WHITE; p.isFakeBoldText = false; p.textSize = 40f
        drawWrappedText(c, msg, size / 2f, 690f, size - 180f, p)
        p.alpha = 195; p.textSize = 30f; c.drawText(footer, size / 2f, size - 95f, p)
        return bmp
    }

    private fun drawWrappedText(c: Canvas, text: String, cx: Float, startY: Float, maxW: Float, p: Paint) {
        var line = ""
        var y = startY
        for (w in text.split(" ")) {
            val test = if (line.isEmpty()) w else "$line $w"
            if (p.measureText(test) > maxW && line.isNotEmpty()) {
                c.drawText(line, cx, y, p); line = w; y += 56f
            } else line = test
        }
        if (line.isNotEmpty()) c.drawText(line, cx, y, p)
    }

    fun saveInsideApp(context: Context, bmp: Bitmap, ev: BirthdayEvent, lang: CardLang): File {
        val dir = File(context.filesDir, "saved_cards").apply { mkdirs() }
        val file = File(dir, "card_${ev.id}_${lang.name}_${System.currentTimeMillis()}.png")
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    fun saveToGallery(context: Context, bmp: Bitmap, title: String): Uri? {
        val cv = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "AlNil_${title}_${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AlNilBirthdays")
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)
        uri?.let { context.contentResolver.openOutputStream(it)?.use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) } }
        return uri
    }

    fun shareCard(context: Context, bmp: Bitmap, caption: String, whatsappOnly: Boolean) {
        val dir = File(context.cacheDir, "shared_cards").apply { mkdirs() }
        val file = File(dir, "alnil_share.png")
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)

        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, caption)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (whatsappOnly) setPackage("com.whatsapp")
        }
        try {
            context.startActivity(Intent.createChooser(intent, "مشاركة بطاقة التهنئة"))
        } catch (_: ActivityNotFoundException) {
            intent.setPackage(null)
            context.startActivity(Intent.createChooser(intent, "مشاركة بطاقة التهنئة"))
        }
    }
}

/* ==================== الـ 4 ودجت الأصلية لشاشة الهاتف ==================== */

abstract class BaseAlNilWidget(private val mode: Int) : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        if (SecurityPreferences(context).shouldHidePrivateContent) {
            val appTitle = context.getString(R.string.app_name)
            val lockedMessage = context.getString(R.string.widget_locked_message)
            provideContent { LockedWidgetBody(appTitle, lockedMessage, mode) }
            return
        }
        val now = LocalDateTime.now()
        val sorted = EventRepository(context).loadEvents().sortedBy { it.sortKey(now) }
        provideContent { WidgetBody(sorted, mode, now) }
    }
}

@Composable
private fun LockedWidgetBody(appTitle: String, lockedMessage: String, mode: Int) {
    val bgColor = DayNightColorProvider(
        day = ComposeColor(0xFFF1F5F9),
        night = ComposeColor(0xFF191F28)
    )
    val titleColor = DayNightColorProvider(
        day = ComposeColor(0xFF0F172A),
        night = ComposeColor(0xFFF8FAFC)
    )
    val subtitleColor = DayNightColorProvider(
        day = ComposeColor(0xFF334155),
        night = ComposeColor(0xFFCBD5E1)
    )
    GlanceColumn(
        modifier = GlanceModifier.glanceFillMaxSize()
            .background(bgColor)
            .clickable(actionStartActivity<MainActivity>())
            .glancePadding(if (mode == 1) 8.dp else 14.dp),
        verticalAlignment = GlanceAlignment.CenterVertically,
        horizontalAlignment = GlanceAlignment.CenterHorizontally
    ) {
        if (mode == 1) {
            GlanceText(
                text = "🔒 $lockedMessage",
                style = GlanceTextStyle(
                    color = titleColor,
                    fontWeight = GlanceFontWeight.Bold,
                    fontSize = 12.sp,
                    textAlign = GlanceTextAlign.Center
                ),
                maxLines = 2
            )
        } else {
            GlanceText(
                text = "🔒",
                style = GlanceTextStyle(
                    color = titleColor,
                    fontSize = if (mode == 4) 28.sp else 22.sp,
                    textAlign = GlanceTextAlign.Center
                )
            )
            GlanceSpacer(GlanceModifier.glanceHeight(4.dp))
            GlanceText(
                text = appTitle,
                style = GlanceTextStyle(
                    color = titleColor,
                    fontWeight = GlanceFontWeight.Bold,
                    fontSize = 13.sp,
                    textAlign = GlanceTextAlign.Center
                ),
                maxLines = 1
            )
            GlanceSpacer(GlanceModifier.glanceHeight(4.dp))
            GlanceText(
                text = lockedMessage,
                style = GlanceTextStyle(
                    color = subtitleColor,
                    fontSize = 12.sp,
                    textAlign = GlanceTextAlign.Center
                ),
                maxLines = 2
            )
        }
    }
}

@Composable
private fun WidgetBody(events: List<BirthdayEvent>, mode: Int, now: LocalDateTime) {
    val next = events.firstOrNull()
    GlanceColumn(
        modifier = GlanceModifier.glanceFillMaxSize()
            .background(ComposeColor(0xFF0E2A5C))
            .clickable(actionStartActivity<MainActivity>())
            .glancePadding(12.dp),
        verticalAlignment = GlanceAlignment.CenterVertically
    ) {
        if (next == null) {
            GlanceText("🎂 النيل لأعياد الميلاد", style = GlanceTextStyle(color = ColorProvider(ComposeColor.White)))
            return@GlanceColumn
        }
        val nextQuad = next.countdownParts(now)
        when (mode) {
            1 -> {
                GlanceText("🎂 ${next.name}", style = GlanceTextStyle(color = ColorProvider(ComposeColor.White), fontWeight = GlanceFontWeight.Bold, fontSize = 14.sp))
                GlanceText(next.widgetRemainingLabel(now), style = GlanceTextStyle(color = ColorProvider(ComposeColor(0xFFFFD54F)), fontSize = 12.sp))
            }
            2 -> {
                GlanceText("المناسبة القادمة", style = GlanceTextStyle(color = ColorProvider(ComposeColor(0xFF93C5FD)), fontSize = 11.sp))
                GlanceText("🎂 ${next.name}", style = GlanceTextStyle(color = ColorProvider(ComposeColor.White), fontWeight = GlanceFontWeight.Bold, fontSize = 16.sp))
                val bigValue = when {
                    next.isBirthdayToday(now) -> "اليوم! 🎉"
                    nextQuad.days == 0L -> "${nextQuad.hours}س ${nextQuad.mins}د"
                    else -> "${nextQuad.days} يوم"
                }
                GlanceText(bigValue, style = GlanceTextStyle(color = ColorProvider(ComposeColor(0xFFFFD54F)), fontWeight = GlanceFontWeight.Bold, fontSize = 22.sp))
            }
            3 -> {
                GlanceText("🎂 ${next.name}", style = GlanceTextStyle(color = ColorProvider(ComposeColor.White), fontWeight = GlanceFontWeight.Bold, fontSize = 15.sp))
                GlanceSpacer(GlanceModifier.glanceHeight(6.dp))
                val line = if (next.isBirthdayToday(now)) {
                    "اليوم عيد الميلاد! 🎉"
                } else {
                    "${nextQuad.days}d  |  ${nextQuad.hours}h  |  ${nextQuad.mins}m"
                }
                GlanceText(line, style = GlanceTextStyle(color = ColorProvider(ComposeColor(0xFFFFD54F)), fontWeight = GlanceFontWeight.Bold, fontSize = 16.sp))
            }
            else -> {
                GlanceText("🎂 القادمون في النيل", style = GlanceTextStyle(color = ColorProvider(ComposeColor(0xFFFFD54F)), fontWeight = GlanceFontWeight.Bold, fontSize = 14.sp))
                GlanceSpacer(GlanceModifier.glanceHeight(6.dp))
                events.take(4).forEach { ev ->
                    GlanceText("🎂 ${ev.name} — ${ev.widgetRemainingLabel(now)}", style = GlanceTextStyle(color = ColorProvider(ComposeColor.White), fontSize = 13.sp))
                    GlanceSpacer(GlanceModifier.glanceHeight(4.dp))
                }
            }
        }
    }
}

class WidgetCompact : BaseAlNilWidget(1)
class WidgetCard : BaseAlNilWidget(2)
class WidgetCountdown : BaseAlNilWidget(3)
class WidgetList : BaseAlNilWidget(4)

class WidgetCompactReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget = WidgetCompact() }
class WidgetCardReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget = WidgetCard() }
class WidgetCountdownReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget = WidgetCountdown() }
class WidgetListReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget = WidgetList() }

suspend fun refreshAllWidgets(context: Context) {
    runCatching { WidgetCompact().updateAll(context) }
    runCatching { WidgetCard().updateAll(context) }
    runCatching { WidgetCountdown().updateAll(context) }
    runCatching { WidgetList().updateAll(context) }
}

/* ==================== واجهة المستخدم الرئيسية وقفل التطبيق ==================== */

private val appPalettes = listOf(
    ComposeColor(0xFF0284C7), ComposeColor(0xFF4F46E5), ComposeColor(0xFF059669),
    ComposeColor(0xFFD97706), ComposeColor(0xFFDB2777), ComposeColor(0xFF7C3AED),
    ComposeColor(0xFF0D9488), ComposeColor(0xFFDC2626), ComposeColor(0xFF2563EB),
    ComposeColor(0xFF475569)
)

class MainActivity : FragmentActivity() {
    private val notifLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    private var isAppLockEnabled by mutableStateOf(false)
    private var hidePrivateContent by mutableStateOf(true)
    private var isUnlocked by mutableStateOf(true)
    private var isTrashOpen by mutableStateOf(false)
    private var isHiddenPeopleOpen by mutableStateOf(false)
    private var authInProgress = false
    private var promptShownForCurrentLock = false

    private fun updateSecureWindowFlag(secure: Boolean) {
        if (secure) {
            window.setFlags(
                WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE
            )
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private fun refreshSecureWindowFlag() {
        updateSecureWindowFlag(isAppLockEnabled || isTrashOpen || isHiddenPeopleOpen)
    }

    private fun triggerUnlockPrompt() {
        if (authInProgress) return
        AppLockAuthenticator.authenticate(
            activity = this,
            onStarted = { authInProgress = true },
            onSuccess = {
                authInProgress = false
                isUnlocked = true
                promptShownForCurrentLock = false
            },
            onErrorOrCancelled = {
                authInProgress = false
            }
        )
    }

    private fun requestOpenTrash(onVerified: () -> Unit) {
        if (authInProgress) return
        if (!AppLockAuthenticator.canAuthenticate(this)) {
            Toast.makeText(
                this,
                getString(R.string.trash_lock_unavailable),
                Toast.LENGTH_LONG
            ).show()
            return
        }
        AppLockAuthenticator.authenticate(
            activity = this,
            title = getString(R.string.trash_auth_title),
            subtitle = getString(R.string.trash_auth_subtitle),
            requireDeviceLock = true,
            onStarted = { authInProgress = true },
            onSuccess = {
                authInProgress = false
                onVerified()
                isTrashOpen = true
                refreshSecureWindowFlag()
            },
            onErrorOrCancelled = {
                authInProgress = false
            }
        )
    }

    private fun closeTrash() {
        isTrashOpen = false
        refreshSecureWindowFlag()
    }

    private fun requestOpenHiddenPeople(onVerified: () -> Unit) {
        if (authInProgress) return
        if (!AppLockAuthenticator.canAuthenticate(this)) {
            Toast.makeText(
                this,
                getString(R.string.hidden_lock_unavailable),
                Toast.LENGTH_LONG
            ).show()
            return
        }
        AppLockAuthenticator.authenticate(
            activity = this,
            title = getString(R.string.hidden_auth_title),
            subtitle = getString(R.string.hidden_auth_subtitle),
            requireDeviceLock = true,
            onStarted = { authInProgress = true },
            onSuccess = {
                authInProgress = false
                onVerified()
                isHiddenPeopleOpen = true
                refreshSecureWindowFlag()
            },
            onErrorOrCancelled = {
                authInProgress = false
            }
        )
    }

    private fun requestVerifyUnhide(onVerified: () -> Unit) {
        if (authInProgress) return
        if (!AppLockAuthenticator.canAuthenticate(this)) {
            Toast.makeText(
                this,
                getString(R.string.hidden_lock_unavailable),
                Toast.LENGTH_LONG
            ).show()
            return
        }
        AppLockAuthenticator.authenticate(
            activity = this,
            title = getString(R.string.unhide_auth_title),
            subtitle = getString(R.string.unhide_auth_subtitle),
            requireDeviceLock = true,
            onStarted = { authInProgress = true },
            onSuccess = {
                authInProgress = false
                onVerified()
            },
            onErrorOrCancelled = {
                authInProgress = false
            }
        )
    }

    private fun closeHiddenPeople() {
        isHiddenPeopleOpen = false
        refreshSecureWindowFlag()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sec = SecurityPreferences(this)
        isAppLockEnabled = sec.isAppLockEnabled
        hidePrivateContent = sec.hidePrivateContent
        isUnlocked = !isAppLockEnabled
        isTrashOpen = false
        isHiddenPeopleOpen = false
        promptShownForCurrentLock = false
        refreshSecureWindowFlag()

        ReminderScheduler.ensureChannel(this)
        ReminderScheduler.rescheduleAll(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent {
            val repo = remember { EventRepository(this) }
            var themeIdx by remember { mutableIntStateOf(repo.getThemeIndex()) }
            val primary = appPalettes[themeIdx.coerceIn(0, appPalettes.lastIndex)]
            val scheme = if (isSystemInDarkTheme()) darkColorScheme(primary = primary) else lightColorScheme(primary = primary)

            MaterialTheme(colorScheme = scheme) {
                if (isAppLockEnabled && !isUnlocked) {
                    AppLockScreen(
                        onUnlockClick = { triggerUnlockPrompt() }
                    )
                } else {
                    AlNilAppRoot(
                        repo = repo,
                        themeIdx = themeIdx,
                        onThemeChange = { idx ->
                            themeIdx = idx
                            repo.setThemeIndex(idx)
                        },
                        isAppLockEnabled = isAppLockEnabled,
                        hidePrivateContent = hidePrivateContent,
                        isTrashOpen = isTrashOpen,
                        onRequestOpenTrash = { onVerified -> requestOpenTrash(onVerified) },
                        onCloseTrash = { closeTrash() },
                        isHiddenPeopleOpen = isHiddenPeopleOpen,
                        onRequestOpenHiddenPeople = { onVerified -> requestOpenHiddenPeople(onVerified) },
                        onCloseHiddenPeople = { closeHiddenPeople() },
                        onRequestVerifyUnhide = { onVerified -> requestVerifyUnhide(onVerified) },
                        onToggleAppLock = { enable ->
                            if (enable && !AppLockAuthenticator.canAuthenticate(this)) {
                                Toast.makeText(
                                    this,
                                    getString(R.string.app_lock_unavailable),
                                    Toast.LENGTH_LONG
                                ).show()
                                false
                            } else {
                                sec.isAppLockEnabled = enable
                                isAppLockEnabled = enable
                                isUnlocked = true
                                promptShownForCurrentLock = false
                                refreshSecureWindowFlag()
                                true
                            }
                        },
                        onToggleHidePrivateContent = { hide ->
                            sec.hidePrivateContent = hide
                            hidePrivateContent = hide
                        }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (isAppLockEnabled && !isUnlocked && !authInProgress && !promptShownForCurrentLock) {
            promptShownForCurrentLock = true
            window.decorView.post {
                if (!isFinishing && !isDestroyed && isAppLockEnabled && !isUnlocked && !authInProgress) {
                    triggerUnlockPrompt()
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!authInProgress && !isChangingConfigurations) {
            var changed = false
            if (isTrashOpen) {
                isTrashOpen = false
                changed = true
            }
            if (isHiddenPeopleOpen) {
                isHiddenPeopleOpen = false
                changed = true
            }
            if (changed) {
                refreshSecureWindowFlag()
            }
            if (SecurityPreferences(this).isAppLockEnabled) {
                isUnlocked = false
                promptShownForCurrentLock = false
            }
        }
    }
}

@Composable
fun AppLockScreen(onUnlockClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(88.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(44.dp)
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.lock_screen_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(28.dp))
            Button(
                onClick = onUnlockClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
            ) {
                Icon(Icons.Default.Fingerprint, contentDescription = null, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.lock_screen_unlock_btn),
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlNilAppRoot(
    repo: EventRepository,
    themeIdx: Int,
    onThemeChange: (Int) -> Unit,
    isAppLockEnabled: Boolean,
    hidePrivateContent: Boolean,
    isTrashOpen: Boolean,
    onRequestOpenTrash: (() -> Unit) -> Unit,
    onCloseTrash: () -> Unit,
    isHiddenPeopleOpen: Boolean,
    onRequestOpenHiddenPeople: (() -> Unit) -> Unit,
    onCloseHiddenPeople: () -> Unit,
    onRequestVerifyUnhide: (() -> Unit) -> Unit,
    onToggleAppLock: (Boolean) -> Boolean,
    onToggleHidePrivateContent: (Boolean) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var allEvents by remember { mutableStateOf(repo.loadAllEvents()) }
    val visibleEvents = remember(allEvents) {
        val now = LocalDateTime.now()
        allEvents.filter { !it.isDeleted && !it.isHidden }.sortedBy { it.sortKey(now) }
    }
    val hiddenEvents = remember(allEvents) {
        val now = LocalDateTime.now()
        allEvents.filter { !it.isDeleted && it.isHidden }.sortedBy { it.sortKey(now) }
    }
    val trashedEvents = remember(allEvents) {
        allEvents.filter { it.isDeleted }.sortedByDescending { it.deletedAt ?: 0L }
    }
    var columns by remember { mutableIntStateOf(repo.getColumns()) }
    var tab by remember { mutableIntStateOf(0) }
    var selectedEventId by remember { mutableStateOf<String?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var editTarget by remember { mutableStateOf<BirthdayEvent?>(null) }
    var cardTarget by remember { mutableStateOf<BirthdayEvent?>(null) }

    LaunchedEffect(isHiddenPeopleOpen) {
        if (!isHiddenPeopleOpen) {
            if (editTarget?.isHidden == true) editTarget = null
            if (cardTarget?.isHidden == true) cardTarget = null
        }
    }

    val openTrash: () -> Unit = {
        onRequestOpenTrash {
            allEvents = repo.purgeExpiredTrash(ctx)
        }
    }

    val openHiddenPeople: () -> Unit = {
        onRequestOpenHiddenPeople {
            allEvents = repo.purgeExpiredTrash(ctx)
        }
    }

    LaunchedEffect(Unit) {
        allEvents = repo.purgeExpiredTrash(ctx)
        refreshAllWidgets(ctx)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("🎂 ${stringResource(R.string.app_name)}", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                actions = {
                    IconButton(onClick = openTrash) {
                        Icon(
                            Icons.Default.DeleteOutline,
                            contentDescription = stringResource(R.string.trash_settings_title)
                        )
                    }
                    IconButton(onClick = {
                        columns = if (columns == 1) 2 else 1
                        repo.setColumns(columns)
                    }) {
                        Icon(if (columns == 2) Icons.Default.ViewAgenda else Icons.Default.GridView, contentDescription = null)
                    }
                }
            )
        },
        floatingActionButton = {
            if (tab == 0) {
                FloatingActionButton(onClick = {
                    editTarget = null
                    showAdd = true
                }) {
                    Icon(Icons.Default.Add, contentDescription = null)
                }
            }
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Default.Cake, null) }, label = { Text(stringResource(R.string.tab_events), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) })
                NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.Default.PhotoLibrary, null) }, label = { Text(stringResource(R.string.tab_cards), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) })
                NavigationBarItem(tab == 2, { tab = 2 }, { Icon(Icons.Default.Settings, null) }, label = { Text(stringResource(R.string.tab_settings), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) })
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> EventsScreen(
                    events = visibleEvents,
                    columns = columns,
                    selectedEventId = selectedEventId,
                    onSelectEvent = { selectedEventId = it },
                    onOpenCard = { cardTarget = it },
                    onEdit = { editTarget = it },
                    onHide = { ev ->
                        val hiddenEv = ev.copy(isHidden = true).normalized()
                        val updatedAll = allEvents.map { if (it.id == hiddenEv.id) hiddenEv else it }
                        allEvents = updatedAll
                        if (selectedEventId == ev.id) selectedEventId = null
                        repo.saveAllEvents(updatedAll)
                        ReminderScheduler.schedule(ctx, hiddenEv)
                        scope.launch { refreshAllWidgets(ctx) }
                        Toast.makeText(ctx, ctx.getString(R.string.hidden_toast, hiddenEv.name), Toast.LENGTH_SHORT).show()
                    },
                    onDelete = { ev ->
                        ReminderScheduler.cancel(ctx, ev)
                        val nowMs = System.currentTimeMillis()
                        val updatedAll = allEvents.map {
                            if (it.id == ev.id) it.copy(deletedAt = nowMs) else it
                        }
                        allEvents = updatedAll
                        if (selectedEventId == ev.id) selectedEventId = null
                        repo.saveAllEvents(updatedAll)
                        scope.launch { refreshAllWidgets(ctx) }
                    }
                )
                1 -> SavedCardsScreen()
                2 -> SettingsScreen(
                    themeIdx = themeIdx,
                    columns = columns,
                    isAppLockEnabled = isAppLockEnabled,
                    hidePrivateContent = hidePrivateContent,
                    onTheme = onThemeChange,
                    onCols = { columns = it; repo.setColumns(it) },
                    onToneSettings = { ReminderScheduler.openSystemToneSettings(ctx) },
                    onToggleAppLock = { enabled ->
                        if (onToggleAppLock(enabled)) {
                            scope.launch { refreshAllWidgets(ctx) }
                        }
                    },
                    onToggleHidePrivateContent = { hide ->
                        onToggleHidePrivateContent(hide)
                        scope.launch { refreshAllWidgets(ctx) }
                    },
                    onOpenHiddenPeople = openHiddenPeople,
                    onOpenTrash = openTrash
                )
            }
        }
    }

    if (isTrashOpen) {
        TrashScreenDialog(
            trashedEvents = trashedEvents,
            onDismiss = onCloseTrash,
            onRestore = { ev ->
                val restored = ev.copy(deletedAt = null).normalized()
                val updatedAll = allEvents.map { if (it.id == restored.id) restored else it }
                allEvents = updatedAll
                repo.saveAllEvents(updatedAll)
                ReminderScheduler.schedule(ctx, restored)
                scope.launch { refreshAllWidgets(ctx) }
                Toast.makeText(ctx, ctx.getString(R.string.restored_toast, restored.name), Toast.LENGTH_SHORT).show()
            },
            onPermanentDelete = { ev ->
                ReminderScheduler.cancel(ctx, ev)
                val updatedAll = allEvents.filterNot { it.id == ev.id }
                allEvents = updatedAll
                repo.saveAllEvents(updatedAll)
                scope.launch { refreshAllWidgets(ctx) }
            },
            onEmptyTrash = {
                trashedEvents.forEach { ReminderScheduler.cancel(ctx, it) }
                val updatedAll = allEvents.filterNot { it.isDeleted }
                allEvents = updatedAll
                repo.saveAllEvents(updatedAll)
                scope.launch { refreshAllWidgets(ctx) }
            }
        )
    }

    if (isHiddenPeopleOpen) {
        HiddenPeopleDialog(
            hiddenEvents = hiddenEvents,
            onDismiss = onCloseHiddenPeople,
            onUnhide = { ev ->
                onRequestVerifyUnhide {
                    val unhidden = ev.copy(isHidden = false).normalized()
                    val updatedAll = allEvents.map { if (it.id == unhidden.id) unhidden else it }
                    allEvents = updatedAll
                    repo.saveAllEvents(updatedAll)
                    ReminderScheduler.schedule(ctx, unhidden)
                    scope.launch { refreshAllWidgets(ctx) }
                    Toast.makeText(ctx, ctx.getString(R.string.unhidden_toast, unhidden.name), Toast.LENGTH_SHORT).show()
                }
            },
            onOpenCard = { cardTarget = it },
            onEdit = { editTarget = it },
            onPermanentDelete = { ev ->
                ReminderScheduler.cancel(ctx, ev)
                val updatedAll = allEvents.filterNot { it.id == ev.id }
                allEvents = updatedAll
                repo.saveAllEvents(updatedAll)
                scope.launch { refreshAllWidgets(ctx) }
            }
        )
    }

    if (showAdd || editTarget != null) {
        AddOrEditEventDialog(
            existing = editTarget,
            onRequestVerifyUnhide = onRequestVerifyUnhide,
            onDismiss = {
                showAdd = false
                editTarget = null
            },
            onSave = { ev ->
                val normalizedEv = ev.copy(deletedAt = null).normalized()
                val updatedAll = if (editTarget != null) {
                    allEvents.map { if (it.id == normalizedEv.id) normalizedEv else it }
                } else {
                    allEvents + normalizedEv
                }
                allEvents = updatedAll
                repo.saveAllEvents(updatedAll)
                ReminderScheduler.schedule(ctx, normalizedEv)
                if (normalizedEv.isHidden) {
                    if (selectedEventId == normalizedEv.id) selectedEventId = null
                } else {
                    selectedEventId = normalizedEv.id
                }
                scope.launch { refreshAllWidgets(ctx) }
                showAdd = false
                editTarget = null
            }
        )
    }

    cardTarget?.let { ev -> CardStudioDialog(event = ev, onDismiss = { cardTarget = null }) }
}

@Composable
private fun PillTabButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
        modifier = modifier.heightIn(min = if (compact) 36.dp else 40.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(
                horizontal = 14.dp,
                vertical = if (compact) 6.dp else 8.dp
            )
        ) {
            Text(
                text = label,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
fun EventsScreen(
    events: List<BirthdayEvent>,
    columns: Int,
    selectedEventId: String?,
    onSelectEvent: (String) -> Unit,
    onOpenCard: (BirthdayEvent) -> Unit,
    onEdit: (BirthdayEvent) -> Unit,
    onHide: (BirthdayEvent) -> Unit,
    onDelete: (BirthdayEvent) -> Unit
) {
    var tick by remember { mutableLongStateOf(0L) }
    var eventToHide by remember { mutableStateOf<BirthdayEvent?>(null) }
    var eventToDelete by remember { mutableStateOf<BirthdayEvent?>(null) }
    LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }

    val now = remember(tick) { LocalDateTime.now() }
    val hero = remember(events, selectedEventId, tick) {
        selectedEventId?.let { id -> events.firstOrNull { it.id == id } } ?: events.firstOrNull()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        /* ---------- البوستر المثبت في الأعلى (لا يتحرك عند التمرير) ---------- */
        if (hero != null) {
            val q = hero.countdownParts(now)
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp)
            ) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    val repeatBadge = if (hero.effectiveRepeatYearly) " • 🔁 سنوي" else ""
                    val headerText = "${stringResource(R.string.next_event)} • ${hero.cardLang.flag}$repeatBadge"
                    Text(headerText, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(hero.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val subtitleText = if (hero.isBirthdayToday(now)) {
                        if (hero.gender == Gender.FEMALE) "اليوم عيد ميلادها! 🎉" else "اليوم عيد ميلاده! 🎉"
                    } else {
                        val verb = if (hero.gender == Gender.FEMALE) "تُتم" else "يُتم"
                        "$verb ${hero.turningAge(now.toLocalDate())} عاماً"
                    }
                    Text(subtitleText, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CountdownBox(String.format(Locale.US, "%d", q.days), "يوم", Modifier.weight(1f))
                        CountdownBox(String.format(Locale.US, "%02d", q.hours), "ساعة", Modifier.weight(1f))
                        CountdownBox(String.format(Locale.US, "%02d", q.mins), "دقيقة", Modifier.weight(1f))
                        CountdownBox(String.format(Locale.US, "%02d", q.secs), "ثانية", Modifier.weight(1f))
                    }
                }
            }
        }

        /* ---------- قائمة بطاقات أعياد الميلاد القابلة للتمرير وحدها أسفل البوستر ---------- */
        if (events.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "لا توجد أعياد ميلاد بعد — اضغط + للإضافة",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                contentPadding = PaddingValues(top = 2.dp, bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                items(events, key = { it.id }) { ev ->
                    val q = ev.countdownParts(now)
                    val isSelected = hero?.id == ev.id
                    ElevatedCard(
                        onClick = { onSelectEvent(ev.id) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (isSelected) Modifier.border(
                                    1.5.dp,
                                    MaterialTheme.colorScheme.primary,
                                    RoundedCornerShape(12.dp)
                                ) else Modifier
                            )
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(if (ev.gender == Gender.FEMALE) "♀️" else "♂️")
                                    Text(ev.cardLang.flag)
                                }
                                if (ev.effectiveRepeatYearly) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.tertiaryContainer
                                    ) {
                                        Text(
                                            "🔁 سنوي",
                                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            Text(ev.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                when {
                                    ev.isBirthdayToday(now) -> "اليوم! 🎉"
                                    q.days == 0L -> "غداً • ${q.hours}س ${q.mins}د ⏰"
                                    q.days == 1L -> "متبقي 1 يوم"
                                    else -> "متبقي ${q.days} يوم"
                                },
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = { onOpenCard(ev) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    "🎉 ${stringResource(R.string.greet_btn)}",
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = { onEdit(ev) }, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.Default.Edit, contentDescription = "تعديل", tint = MaterialTheme.colorScheme.primary)
                                }
                                IconButton(onClick = { eventToHide = ev }, modifier = Modifier.size(36.dp)) {
                                    Icon(
                                        Icons.Default.VisibilityOff,
                                        contentDescription = stringResource(R.string.hide_btn),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(onClick = { eventToDelete = ev }, modifier = Modifier.size(36.dp)) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = stringResource(R.string.delete_btn),
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    eventToHide?.let { target ->
        AlertDialog(
            onDismissRequest = { eventToHide = null },
            icon = {
                Icon(
                    imageVector = Icons.Default.VisibilityOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(30.dp)
                )
            },
            title = {
                Text(
                    text = stringResource(R.string.confirm_hide_title),
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.confirm_hide_msg, target.name),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onHide(target)
                        eventToHide = null
                    },
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                    modifier = Modifier.heightIn(min = 44.dp)
                ) {
                    Text(
                        text = stringResource(R.string.hide_btn),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { eventToHide = null },
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                    modifier = Modifier.heightIn(min = 44.dp)
                ) {
                    Text(
                        text = stringResource(R.string.cancel_btn),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        )
    }

    eventToDelete?.let { target ->
        ConfirmDeleteDialog(
            message = stringResource(R.string.confirm_move_to_trash_msg, target.name),
            confirmLabel = stringResource(R.string.move_to_trash_btn),
            onConfirm = {
                onDelete(target)
                eventToDelete = null
            },
            onDismiss = { eventToDelete = null }
        )
    }
}

@Composable
fun ConfirmDeleteDialog(
    message: String,
    confirmLabel: String = stringResource(R.string.delete_btn),
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.DeleteForever,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(32.dp)
            )
        },
        title = {
            Text(
                text = stringResource(R.string.confirm_delete_title),
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
        },
        text = {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = ComposeColor.White
                ),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                modifier = Modifier.heightIn(min = 44.dp)
            ) {
                Text(
                    text = confirmLabel,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                modifier = Modifier.heightIn(min = 44.dp)
            ) {
                Text(
                    text = stringResource(R.string.cancel_btn),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TrashScreenDialog(
    trashedEvents: List<BirthdayEvent>,
    onDismiss: () -> Unit,
    onRestore: (BirthdayEvent) -> Unit,
    onPermanentDelete: (BirthdayEvent) -> Unit,
    onEmptyTrash: () -> Unit
) {
    var permanentDeleteTarget by remember { mutableStateOf<BirthdayEvent?>(null) }
    var showEmptyConfirm by remember { mutableStateOf(false) }
    val nowMs = remember(trashedEvents) { System.currentTimeMillis() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            securePolicy = SecureFlagPolicy.SecureOn
        )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            color = MaterialTheme.colorScheme.background
        ) {
            Scaffold(
                contentWindowInsets = WindowInsets(0),
                topBar = {
                    Column(Modifier.fillMaxWidth()) {
                        TopAppBar(
                            windowInsets = WindowInsets(0),
                            title = {
                                Text(
                                    text = stringResource(R.string.trash_title),
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            navigationIcon = {
                                IconButton(onClick = onDismiss) {
                                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cancel_btn))
                                }
                            },
                            actions = {
                                if (trashedEvents.isNotEmpty()) {
                                    TextButton(
                                        onClick = { showEmptyConfirm = true },
                                        colors = ButtonDefaults.textButtonColors(
                                            contentColor = MaterialTheme.colorScheme.error
                                        )
                                    ) {
                                        Text(
                                            text = stringResource(R.string.empty_trash_btn),
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        )
                        HorizontalDivider()
                    }
                }
            ) { pad ->
                Column(
                    modifier = Modifier
                        .padding(pad)
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    /* ---------- تنبيه الحذف التلقائي بعد 30 يوماً ---------- */
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = stringResource(R.string.trash_auto_delete_notice),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }

                    if (trashedEvents.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                                    modifier = Modifier.size(56.dp)
                                )
                                Text(
                                    text = stringResource(R.string.trash_empty_msg),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(bottom = 24.dp)
                        ) {
                            items(trashedEvents, key = { it.id }) { ev ->
                                val daysLeft = ev.trashDaysRemaining(nowMs)
                                val formattedDob = String.format(Locale.US, "%02d/%02d/%04d", ev.day, ev.month, ev.year)
                                val remainingText = if (daysLeft <= 0) {
                                    stringResource(R.string.trash_deletes_today)
                                } else {
                                    stringResource(
                                        R.string.trash_days_remaining,
                                        String.format(Locale.US, "%d", daysLeft)
                                    )
                                }

                                ElevatedCard(
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = ev.name,
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Text(if (ev.gender == Gender.FEMALE) "♀️" else "♂️")
                                                Text(ev.cardLang.flag)
                                            }
                                        }
                                        Text(
                                            text = "🎂 $formattedDob",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = remainingText,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (daysLeft <= 3) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        FlowRow(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Button(
                                                onClick = { onRestore(ev) },
                                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                                modifier = Modifier.heightIn(min = 44.dp)
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.restore_btn),
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                            OutlinedButton(
                                                onClick = { permanentDeleteTarget = ev },
                                                colors = ButtonDefaults.outlinedButtonColors(
                                                    contentColor = MaterialTheme.colorScheme.error
                                                ),
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.7f)),
                                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                                modifier = Modifier.heightIn(min = 44.dp)
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.permanent_delete_btn),
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    permanentDeleteTarget?.let { target ->
        ConfirmDeleteDialog(
            message = stringResource(R.string.confirm_permanent_delete_msg, target.name),
            confirmLabel = stringResource(R.string.permanent_delete_btn),
            onConfirm = {
                onPermanentDelete(target)
                permanentDeleteTarget = null
            },
            onDismiss = { permanentDeleteTarget = null }
        )
    }

    if (showEmptyConfirm) {
        ConfirmDeleteDialog(
            message = stringResource(
                R.string.confirm_empty_trash_msg,
                String.format(Locale.US, "%d", trashedEvents.size)
            ),
            confirmLabel = stringResource(R.string.empty_trash_btn),
            onConfirm = {
                onEmptyTrash()
                showEmptyConfirm = false
            },
            onDismiss = { showEmptyConfirm = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HiddenPeopleDialog(
    hiddenEvents: List<BirthdayEvent>,
    onDismiss: () -> Unit,
    onUnhide: (BirthdayEvent) -> Unit,
    onOpenCard: (BirthdayEvent) -> Unit,
    onEdit: (BirthdayEvent) -> Unit,
    onPermanentDelete: (BirthdayEvent) -> Unit
) {
    var permanentDeleteTarget by remember { mutableStateOf<BirthdayEvent?>(null) }
    val now = remember(hiddenEvents) { LocalDateTime.now() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            securePolicy = SecureFlagPolicy.SecureOn
        )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            color = MaterialTheme.colorScheme.background
        ) {
            Scaffold(
                contentWindowInsets = WindowInsets(0),
                topBar = {
                    Column(Modifier.fillMaxWidth()) {
                        TopAppBar(
                            windowInsets = WindowInsets(0),
                            title = {
                                Text(
                                    text = stringResource(R.string.hidden_people_title),
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            navigationIcon = {
                                IconButton(onClick = onDismiss) {
                                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cancel_btn))
                                }
                            }
                        )
                        HorizontalDivider()
                    }
                }
            ) { pad ->
                if (hiddenEvents.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .padding(pad)
                            .fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(horizontal = 24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.VisibilityOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                                modifier = Modifier.size(56.dp)
                            )
                            Text(
                                text = stringResource(R.string.hidden_people_empty_msg),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .padding(pad)
                            .fillMaxSize()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        items(hiddenEvents, key = { it.id }) { ev ->
                            val q = ev.countdownParts(now)
                            val formattedDob = String.format(Locale.US, "%02d/%02d/%04d", ev.day, ev.month, ev.year)
                            val remainingLabel = when {
                                ev.isBirthdayToday(now) -> "اليوم! 🎉"
                                q.days == 0L -> "غداً • ${q.hours}س ${q.mins}د ⏰"
                                q.days == 1L -> "متبقي 1 يوم"
                                else -> "متبقي ${q.days} يوم"
                            }

                            ElevatedCard(
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = ev.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(if (ev.gender == Gender.FEMALE) "♀️" else "♂️")
                                            Text(ev.cardLang.flag)
                                        }
                                    }
                                    Text(
                                        text = "🎂 $formattedDob • $remainingLabel",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    FlowRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Button(
                                            onClick = { onUnhide(ev) },
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                            modifier = Modifier.heightIn(min = 44.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.unhide_btn),
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                        FilledTonalButton(
                                            onClick = { onOpenCard(ev) },
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                            modifier = Modifier.heightIn(min = 44.dp)
                                        ) {
                                            Text(
                                                text = "🎉 ${stringResource(R.string.greet_btn)}",
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = { onEdit(ev) },
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                            modifier = Modifier.heightIn(min = 44.dp)
                                        ) {
                                            Icon(Icons.Default.Edit, contentDescription = "تعديل", modifier = Modifier.size(18.dp))
                                        }
                                        OutlinedButton(
                                            onClick = { permanentDeleteTarget = ev },
                                            colors = ButtonDefaults.outlinedButtonColors(
                                                contentColor = MaterialTheme.colorScheme.error
                                            ),
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.7f)),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                            modifier = Modifier.heightIn(min = 44.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.Delete,
                                                contentDescription = stringResource(R.string.permanent_delete_btn),
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    permanentDeleteTarget?.let { target ->
        ConfirmDeleteDialog(
            message = stringResource(R.string.confirm_permanent_delete_msg, target.name),
            confirmLabel = stringResource(R.string.permanent_delete_btn),
            onConfirm = {
                onPermanentDelete(target)
                permanentDeleteTarget = null
            },
            onDismiss = { permanentDeleteTarget = null }
        )
    }
}

@Composable
private fun CountdownBox(value: String, label: String, modifier: Modifier = Modifier) {
    Surface(shape = RoundedCornerShape(10.dp), tonalElevation = 4.dp, modifier = modifier) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, softWrap = false)
            Text(label, fontSize = 11.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardStudioDialog(event: BirthdayEvent, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var lang by remember { mutableStateOf(event.cardLang) }
    var designIdx by remember { mutableIntStateOf(0) }
    var msg by remember(lang) { mutableStateOf(CardStudioEngine.defaultMessage(lang, event.gender)) }
    val bmp = remember(lang, designIdx, msg) {
        CardStudioEngine.renderBitmap(event, CardStudioEngine.designs[designIdx], lang, msg)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            securePolicy = if (event.isHidden) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit
        )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            color = MaterialTheme.colorScheme.background
        ) {
            Scaffold(
                contentWindowInsets = WindowInsets(0),
                topBar = {
                    TopAppBar(
                        windowInsets = WindowInsets(0),
                        title = {
                            Text(
                                "استوديو بطاقة التهنئة",
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = onDismiss) {
                                Icon(Icons.Default.Close, contentDescription = "إغلاق")
                            }
                        }
                    )
                },
                bottomBar = {
                    Surface(
                        tonalElevation = 6.dp,
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            HorizontalDivider()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .navigationBarsPadding()
                                    .imePadding()
                                    .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Button(
                                    onClick = {
                                        CardStudioEngine.saveToGallery(ctx, bmp, event.name)
                                        Toast.makeText(ctx, "تم حفظ الصورة في المعرض", Toast.LENGTH_SHORT).show()
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = ComposeColor.White
                                    ),
                                    modifier = Modifier
                                        .weight(1.4f)
                                        .heightIn(min = 52.dp)
                                ) {
                                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        "حفظ بالمعرض",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                OutlinedButton(
                                    onClick = onDismiss,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 52.dp)
                                ) {
                                    Text(
                                        "إغلاق",
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 15.sp,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }
            ) { pad ->
                Column(
                    Modifier
                        .padding(pad)
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Image(
                        bmp.asImageBitmap(),
                        null,
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(16.dp))
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CardLang.entries.forEach { l ->
                            FilterChip(
                                selected = lang == l,
                                onClick = { lang = l },
                                label = {
                                    Text(
                                        "${l.flag} ${l.label}",
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            )
                        }
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CardStudioEngine.designs.forEachIndexed { i, d ->
                            FilterChip(
                                selected = designIdx == i,
                                onClick = { designIdx = i },
                                label = {
                                    Text(
                                        "${d.emoji} ${d.name}",
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = msg,
                        onValueChange = { msg = it },
                        label = { Text("نص التهنئة", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { CardStudioEngine.shareCard(ctx, bmp, msg, true) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("واتساب", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { CardStudioEngine.shareCard(ctx, bmp, msg, false) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("مشاركة", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            CardStudioEngine.saveInsideApp(ctx, bmp, event, lang)
                            Toast.makeText(ctx, "تم تخزين البطاقة داخل التطبيق", Toast.LENGTH_SHORT).show()
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("تخزين داخل التطبيق", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}

@Composable
fun SavedCardsScreen() {
    val ctx = LocalContext.current
    var files by remember { mutableStateOf(File(ctx.filesDir, "saved_cards").listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList()) }
    var cardToDelete by remember { mutableStateOf<File?>(null) }

    if (files.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("لا توجد بطاقات محفوظة بعد") }
    } else {
        LazyVerticalGrid(GridCells.Fixed(2), contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(files, key = { it.absolutePath }) { f ->
                val bmp = remember(f) { BitmapFactory.decodeFile(f.absolutePath) }
                ElevatedCard {
                    Column(Modifier.padding(8.dp)) {
                        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(8.dp))) }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            IconButton(onClick = { bmp?.let { CardStudioEngine.shareCard(ctx, it, "🎂", false) } }) { Icon(Icons.Default.Share, null) }
                            IconButton(onClick = { cardToDelete = f }) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = stringResource(R.string.delete_btn),
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    cardToDelete?.let { target ->
        ConfirmDeleteDialog(
            message = stringResource(R.string.confirm_delete_card_msg),
            onConfirm = {
                target.delete()
                files = files.filterNot { it == target }
                cardToDelete = null
            },
            onDismiss = { cardToDelete = null }
        )
    }
}

@Composable
fun SettingsScreen(
    themeIdx: Int,
    columns: Int,
    isAppLockEnabled: Boolean,
    hidePrivateContent: Boolean,
    onTheme: (Int) -> Unit,
    onCols: (Int) -> Unit,
    onToneSettings: () -> Unit,
    onToggleAppLock: (Boolean) -> Unit,
    onToggleHidePrivateContent: (Boolean) -> Unit,
    onOpenHiddenPeople: () -> Unit,
    onOpenTrash: () -> Unit
) {
    val ctx = LocalContext.current
    val versionInfo = remember(ctx) {
        runCatching {
            val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.packageManager.getPackageInfo(
                    ctx.packageName,
                    android.content.pm.PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            }
            val vName = pi.versionName ?: "1.0.16"
            val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pi.longVersionCode else {
                @Suppress("DEPRECATION")
                pi.versionCode.toLong()
            }
            vName to String.format(Locale.US, "%d", vCode)
        }.getOrElse { "1.0.16" to "17" }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        /* ---------- بطاقة الأمان وقفل التطبيق والخصوصية ---------- */
        ElevatedCard(
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.security_section_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.app_lock_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = stringResource(R.string.app_lock_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = isAppLockEnabled,
                        onCheckedChange = onToggleAppLock
                    )
                }
                if (isAppLockEnabled) {
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = stringResource(R.string.hide_private_content_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = stringResource(R.string.hide_private_content_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = hidePrivateContent,
                            onCheckedChange = onToggleHidePrivateContent
                        )
                    }
                }
            }
        }

        /* ---------- بطاقة الأشخاص المخفيون 🔒 (بدون إظهار العدد من الخارج) ---------- */
        ElevatedCard(
            onClick = onOpenHiddenPeople,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.VisibilityOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.hidden_people_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.hidden_people_settings_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        /* ---------- بطاقة سلة المحذوفات 🔒 (بدون إظهار عدد المحذوفات) ---------- */
        ElevatedCard(
            onClick = onOpenTrash,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.trash_settings_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.trash_settings_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Text("لوحات الألوان (10 ألوان)", fontWeight = FontWeight.Bold)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            appPalettes.forEachIndexed { i, c ->
                Box(Modifier.size(40.dp).clip(CircleShape).background(c)
                    .border(if (i == themeIdx) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                    .clickable { onTheme(i) })
            }
        }
        Text("ترتيب العرض في الرئيسية", fontWeight = FontWeight.Bold)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilterChip(columns == 1, { onCols(1) }, { Text("عمود 1", maxLines = 1, softWrap = false) })
            FilterChip(columns == 2, { onCols(2) }, { Text("عمودين", maxLines = 1, softWrap = false) })
        }
        Text("نغمة التذكير والنظام", fontWeight = FontWeight.Bold)
        Button(onClick = onToneSettings) { Text("🔔 اختيار نغمة التذكير من نغمات الهاتف", maxLines = 1, overflow = TextOverflow.Ellipsis) }
        Text("الوضع الداكن والفاتح ولغة التطبيق يتبعان إعدادات هاتفك تلقائياً.", style = MaterialTheme.typography.bodySmall)

        HorizontalDivider()
        Surface(
            shape = RoundedCornerShape(12.dp),
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = stringResource(R.string.app_version_label, versionInfo.first, versionInfo.second),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp, horizontal = 16.dp)
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}

private fun parseLongSafe(raw: String, fallback: Long): Long {
    val ascii = buildString(raw.length) {
        for (ch in raw.trim()) {
            when (ch) {
                in '\u0660'..'\u0669' -> append(('0'.code + (ch.code - '\u0660'.code)).toChar())
                in '\u06F0'..'\u06F9' -> append(('0'.code + (ch.code - '\u06F0'.code)).toChar())
                in '0'..'9' -> append(ch)
            }
        }
    }
    return ascii.toLongOrNull() ?: fallback
}

private fun parseIntSafe(raw: String, fallback: Int): Int =
    parseLongSafe(raw, fallback.toLong()).coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AddOrEditEventDialog(
    existing: BirthdayEvent? = null,
    onRequestVerifyUnhide: (() -> Unit) -> Unit = { it() },
    onDismiss: () -> Unit,
    onSave: (BirthdayEvent) -> Unit
) {
    val ctx = LocalContext.current
    val isEdit = existing != null

    var name by remember(existing?.id) { mutableStateOf(existing?.name ?: "") }
    var year by remember(existing?.id) { mutableStateOf((existing?.year ?: 1995).toString()) }
    var month by remember(existing?.id) { mutableStateOf((existing?.month ?: 1).toString()) }
    var day by remember(existing?.id) { mutableStateOf((existing?.day ?: 15).toString()) }
    var repeatYearly by remember(existing?.id) { mutableStateOf(existing?.effectiveRepeatYearly ?: true) }
    var isHidden by remember(existing?.id) { mutableStateOf(existing?.isHidden ?: false) }
    var gender by remember(existing?.id) { mutableStateOf(existing?.gender ?: Gender.MALE) }
    var cardLang by remember(existing?.id) { mutableStateOf(existing?.cardLang ?: CardLang.AR) }
    var langManuallyPicked by remember(existing?.id) { mutableStateOf(isEdit) }

    val defaultReminders = remember(existing?.id) {
        existing?.effectiveReminders()?.toSet() ?: setOf(1440L, 0L)
    }
    var selectedReminders by remember(existing?.id) { mutableStateOf(defaultReminders) }
    var customRemValue by remember(existing?.id) { mutableStateOf("") }
    var customRemUnit by remember(existing?.id) { mutableStateOf(ReminderUnit.DAY) }

    val dialogTitle = if (isEdit) "تعديل عيد ميلاد" else "إضافة عيد ميلاد جديد"

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            securePolicy = if (existing?.isHidden == true || isHidden) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit
        )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            color = MaterialTheme.colorScheme.background
        ) {
            Scaffold(
                contentWindowInsets = WindowInsets(0),
                topBar = {
                    Column(Modifier.fillMaxWidth()) {
                        TopAppBar(
                            windowInsets = WindowInsets(0),
                            title = {
                                Text(
                                    text = dialogTitle,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            navigationIcon = {
                                IconButton(onClick = onDismiss) {
                                    Icon(Icons.Default.Close, contentDescription = "إغلاق")
                                }
                            }
                        )
                        HorizontalDivider()
                    }
                },
                bottomBar = {
                    Surface(
                        tonalElevation = 6.dp,
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            HorizontalDivider()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .navigationBarsPadding()
                                    .imePadding()
                                    .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Button(
                                    onClick = {
                                        if (name.isBlank()) {
                                            Toast.makeText(ctx, "يرجى إدخال الاسم", Toast.LENGTH_SHORT).show()
                                            return@Button
                                        }

                                        val finalYear = parseIntSafe(year, existing?.year ?: 1995).coerceIn(1900, 9999)
                                        val finalMonth = parseIntSafe(month, existing?.month ?: 1).coerceIn(1, 12)
                                        val finalDay = parseIntSafe(day, existing?.day ?: 1).coerceIn(1, 31)
                                        val reminderList = selectedReminders.sorted()

                                        val saved = existing?.copy(
                                            name = name.trim(),
                                            year = finalYear,
                                            month = finalMonth,
                                            day = finalDay,
                                            gender = gender,
                                            cardLang = cardLang,
                                            remindDayBefore = reminderList.contains(1440L),
                                            remindOnDay = reminderList.contains(0L),
                                            eventType = null,
                                            repeatYearly = repeatYearly,
                                            repeatYearlyConfigured = true,
                                            reminderOffsetsMinutes = reminderList,
                                            isHidden = isHidden
                                        ) ?: BirthdayEvent(
                                            name = name.trim(),
                                            year = finalYear,
                                            month = finalMonth,
                                            day = finalDay,
                                            gender = gender,
                                            cardLang = cardLang,
                                            remindDayBefore = reminderList.contains(1440L),
                                            remindOnDay = reminderList.contains(0L),
                                            eventType = null,
                                            repeatYearly = repeatYearly,
                                            repeatYearlyConfigured = true,
                                            reminderOffsetsMinutes = reminderList,
                                            isHidden = isHidden
                                        )
                                        onSave(saved)
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = ComposeColor.White
                                    ),
                                    modifier = Modifier
                                        .weight(1.4f)
                                        .heightIn(min = 52.dp)
                                ) {
                                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        if (isEdit) "تحديث" else "حفظ",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 16.sp,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                                OutlinedButton(
                                    onClick = onDismiss,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 52.dp)
                                ) {
                                    Text(
                                        "إغلاق",
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 15.sp,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }
            ) { pad ->
                Column(
                    Modifier
                        .padding(pad)
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = {
                            name = it
                            if (!langManuallyPicked) {
                                cardLang = detectLanguage(it)
                            }
                        },
                        label = { Text("الاسم", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = day,
                            onValueChange = { day = it },
                            label = { Text("اليوم", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = month,
                            onValueChange = { month = it },
                            label = { Text("الشهر", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = year,
                            onValueChange = { year = it },
                            label = { Text("السنة", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PillTabButton("♂️ ذكر", gender == Gender.MALE, { gender = Gender.MALE })
                        PillTabButton("♀️ أنثى", gender == Gender.FEMALE, { gender = Gender.FEMALE })
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CardLang.entries.forEach { l ->
                            PillTabButton(
                                label = "${l.flag} ${l.label}",
                                selected = cardLang == l,
                                onClick = {
                                    cardLang = l
                                    langManuallyPicked = true
                                }
                            )
                        }
                    }

                    /* ---------- مفتاح التذكير السنوي التلقائي كل عام ---------- */
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        tonalElevation = 2.dp,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    "🔁 تذكير سنوي تلقائي كل عام",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    "يُعيد جدولة جميع التذكيرات تلقائياً للسنة القادمة بعد انتهاء المناسبة",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = repeatYearly,
                                onCheckedChange = { repeatYearly = it }
                            )
                        }
                    }

                    /* ---------- مفتاح الإخفاء من القائمة الرئيسية للخصوصية ---------- */
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        tonalElevation = 2.dp,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = stringResource(R.string.hide_from_main_switch_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = stringResource(R.string.hide_from_main_switch_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = isHidden,
                                onCheckedChange = { wantHide ->
                                    if (!wantHide && existing?.isHidden == true) {
                                        onRequestVerifyUnhide {
                                            isHidden = false
                                        }
                                    } else {
                                        isHidden = wantHide
                                    }
                                }
                            )
                        }
                    }

                    /* ---------- قسم التذكير المفتوح والمرن لعيد الميلاد ---------- */
                    HorizontalDivider()
                    Text(
                        "🔔 التذكيرات (يمكن تفعيل أكثر من تذكير)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        reminderPresets.forEach { preset ->
                            val active = selectedReminders.contains(preset.offsetMinutes)
                            PillTabButton(
                                label = preset.label,
                                selected = active,
                                onClick = {
                                    selectedReminders = if (active) {
                                        selectedReminders - preset.offsetMinutes
                                    } else {
                                        selectedReminders + preset.offsetMinutes
                                    }
                                }
                            )
                        }
                    }

                    Text(
                        "تذكير مخصص مفتوح",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = customRemValue,
                            onValueChange = { customRemValue = it },
                            label = { Text("الرقم", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        FilledTonalButton(
                            onClick = {
                                val num = parseLongSafe(customRemValue, 0L)
                                if (num > 0L) {
                                    val totalMinutes = (num * customRemUnit.minutesPerUnit).coerceAtMost(525600L * 50L)
                                    selectedReminders = selectedReminders + totalMinutes
                                    customRemValue = ""
                                } else {
                                    Toast.makeText(ctx, "أدخل رقماً أكبر من صفر", Toast.LENGTH_SHORT).show()
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Text("+ إضافة", maxLines = 1, softWrap = false)
                        }
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ReminderUnit.entries.forEach { unit ->
                            PillTabButton(
                                label = unit.label,
                                selected = customRemUnit == unit,
                                onClick = { customRemUnit = unit }
                            )
                        }
                    }

                    if (selectedReminders.isEmpty()) {
                        Text(
                            "لا توجد تذكيرات مفعّلة لعيد الميلاد هذا.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            "التذكيرات المفعّلة (${selectedReminders.size}) — اضغط للإزالة:",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            selectedReminders.sorted().forEach { offsetMin ->
                                PillTabButton(
                                    label = "${formatReminderLabel(offsetMin)}  ✕",
                                    selected = true,
                                    onClick = {
                                        selectedReminders = selectedReminders - offsetMin
                                    }
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}
