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
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment as GlanceAlignment
import androidx.glance.layout.Column as GlanceColumn
import androidx.glance.layout.Spacer as GlanceSpacer
import androidx.glance.layout.fillMaxSize as glanceFillMaxSize
import androidx.glance.layout.height as glanceHeight
import androidx.glance.layout.padding as glancePadding
import androidx.glance.text.FontWeight as GlanceFontWeight
import androidx.glance.text.Text as GlanceText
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

/* ==================== النماذج ومحرك العد التنازلي ==================== */

enum class EventType { BIRTHDAY, COUNTDOWN }

enum class EventFilter { ALL, BIRTHDAYS, COUNTDOWNS }

enum class CountdownInputMode { DATE_TIME, DURATION_FROM_NOW }

enum class ReminderUnit(val label: String, val minutesPerUnit: Long) {
    MINUTE("دقيقة", 1L),
    HOUR("ساعة", 60L),
    DAY("يوم", 1440L),
    WEEK("أسبوع", 10080L),
    YEAR("سنة", 525600L)
}

data class ReminderPreset(val offsetMinutes: Long, val label: String)

val reminderPresets = listOf(
    ReminderPreset(0L, "🔔 عند انتهاء الوقت"),
    ReminderPreset(15L, "قبل 15 دقيقة"),
    ReminderPreset(60L, "قبل ساعة"),
    ReminderPreset(360L, "قبل 6 ساعات"),
    ReminderPreset(1440L, "قبل يوم"),
    ReminderPreset(4320L, "قبل 3 أيام"),
    ReminderPreset(10080L, "قبل أسبوع"),
    ReminderPreset(43200L, "قبل شهر")
)

fun formatReminderLabel(offsetMinutes: Long, isCountdown: Boolean = true): String {
    if (offsetMinutes <= 0L) {
        return if (isCountdown) "🔔 عند انتهاء الوقت" else "🎂 وقت المناسبة"
    }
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

data class CountdownIconOption(val emoji: String, val label: String)

val countdownIconOptions = listOf(
    CountdownIconOption("⏳", "عداد تنازلي عام"),
    CountdownIconOption("🌙", "شهر رمضان"),
    CountdownIconOption("🕌", "العيد"),
    CountdownIconOption("❤️", "ذكرى زواج"),
    CountdownIconOption("✈️", "سفر"),
    CountdownIconOption("💍", "خطوبة / زواج"),
    CountdownIconOption("🎓", "تخرج / دراسة"),
    CountdownIconOption("🚗", "سيارة"),
    CountdownIconOption("🎯", "هدف / مشروع"),
    CountdownIconOption("📅", "موعد / تقويم")
)

fun countdownIconLabel(emoji: String): String =
    countdownIconOptions.firstOrNull { it.emoji == emoji }?.label ?: "عداد تنازلي عام"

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
    val eventType: EventType? = EventType.BIRTHDAY,
    val hour: Int = 0,
    val minute: Int = 0,
    val second: Int = 0,
    val emoji: String? = "⏳",
    val repeatYearly: Boolean = true,
    val repeatYearlyConfigured: Boolean? = null,
    val reminderOffsetsMinutes: List<Long>? = null
) {
    val effectiveType: EventType
        get() = eventType ?: EventType.BIRTHDAY

    val isCountdown: Boolean
        get() = effectiveType == EventType.COUNTDOWN

    val displayEmoji: String
        get() = if (isCountdown) (emoji?.takeIf { it.isNotBlank() } ?: "⏳") else "🎂"

    val effectiveRepeatYearly: Boolean
        get() = if (repeatYearlyConfigured == true) {
            repeatYearly
        } else {
            if (isCountdown) repeatYearly else true
        }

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
        val safeType = eventType ?: EventType.BIRTHDAY
        val safeGender = runCatching { gender }.getOrNull() ?: Gender.MALE
        val safeLang = runCatching { cardLang }.getOrNull() ?: detectLanguage(safeName)
        val safeEmoji = emoji?.takeIf { it.isNotBlank() } ?: if (safeType == EventType.COUNTDOWN) "⏳" else "🎂"
        val resolvedReminders = effectiveReminders()
        val resolvedRepeat = effectiveRepeatYearly
        return copy(
            id = id.ifBlank { UUID.randomUUID().toString() },
            gender = safeGender,
            cardLang = safeLang,
            eventType = safeType,
            hour = hour.coerceIn(0, 23),
            minute = minute.coerceIn(0, 59),
            second = second.coerceIn(0, 59),
            emoji = safeEmoji,
            repeatYearly = resolvedRepeat,
            repeatYearlyConfigured = true,
            remindDayBefore = resolvedReminders.contains(1440L),
            remindOnDay = resolvedReminders.contains(0L),
            reminderOffsetsMinutes = resolvedReminders
        )
    }

    fun nextOccurrence(now: LocalDate = LocalDate.now()): LocalDate {
        if (isCountdown && !effectiveRepeatYearly) {
            return safeDate(year, month, day)
        }
        var target = safeDate(now.year, month, day)
        if (target.isBefore(now)) target = safeDate(now.year + 1, month, day)
        return target
    }

    fun nextTargetDateTime(now: LocalDateTime = LocalDateTime.now()): LocalDateTime {
        if (!isCountdown) {
            return nextOccurrence(now.toLocalDate()).atStartOfDay()
        }
        val h = hour.coerceIn(0, 23)
        val m = minute.coerceIn(0, 59)
        val s = second.coerceIn(0, 59)
        if (!effectiveRepeatYearly) {
            return safeDate(year, month, day).atTime(h, m, s)
        }
        var target = safeDate(now.year, month, day).atTime(h, m, s)
        if (!target.isAfter(now)) {
            target = safeDate(now.year + 1, month, day).atTime(h, m, s)
        }
        return target
    }

    fun baseReminderDateTimeForYear(targetYear: Int): LocalDateTime {
        val date = safeDate(targetYear, month, day)
        return if (isCountdown) {
            date.atTime(hour.coerceIn(0, 23), minute.coerceIn(0, 59), second.coerceIn(0, 59))
        } else {
            date.atTime(9, 0, 0)
        }
    }

    fun isBirthdayToday(now: LocalDateTime = LocalDateTime.now()): Boolean =
        !isCountdown && nextOccurrence(now.toLocalDate()) == now.toLocalDate()

    fun isFinished(now: LocalDateTime = LocalDateTime.now()): Boolean =
        isCountdown && !effectiveRepeatYearly && !nextTargetDateTime(now).isAfter(now)

    fun turningAge(now: LocalDate = LocalDate.now()): Int =
        turningAgeForYear(nextOccurrence(now).year)

    fun turningAgeForYear(targetYear: Int): Int =
        (targetYear - year).coerceAtLeast(1)

    fun countdownParts(now: LocalDateTime = LocalDateTime.now()): CountdownQuad {
        if (isBirthdayToday(now)) {
            return CountdownQuad(0, 0, 0, 0, isFinished = false)
        }
        val target = nextTargetDateTime(now)
        if (isCountdown && !effectiveRepeatYearly && !target.isAfter(now)) {
            return CountdownQuad(0, 0, 0, 0, isFinished = true)
        }
        val totalSec = ChronoUnit.SECONDS.between(now, target).coerceAtLeast(0)
        return CountdownQuad(
            days = totalSec / 86400,
            hours = (totalSec % 86400) / 3600,
            mins = (totalSec % 3600) / 60,
            secs = totalSec % 60,
            isFinished = false
        )
    }

    fun daysRemaining(now: LocalDateTime = LocalDateTime.now()): Long =
        countdownParts(now).days

    fun sortKey(now: LocalDateTime = LocalDateTime.now()): Long {
        if (isBirthdayToday(now)) return 0L
        if (isFinished(now)) return Long.MAX_VALUE
        return ChronoUnit.SECONDS.between(now, nextTargetDateTime(now)).coerceAtLeast(1L)
    }

    fun formattedTargetSummary(now: LocalDateTime = LocalDateTime.now()): String {
        val t = nextTargetDateTime(now)
        return String.format(Locale.US, "%04d/%02d/%02d • %02d:%02d", t.year, t.monthValue, t.dayOfMonth, t.hour, t.minute)
    }

    fun widgetRemainingLabel(now: LocalDateTime = LocalDateTime.now()): String {
        val q = countdownParts(now)
        return when {
            q.isFinished -> "انتهى ✅"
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
    val secs: Long,
    val isFinished: Boolean = false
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

/* ==================== التخزين المحلي ==================== */

class EventRepository(context: Context) {
    private val prefs = context.getSharedPreferences("alnil_birthdays_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()

    fun loadEvents(): List<BirthdayEvent> {
        val json = prefs.getString("events", null) ?: return defaultEvents()
        val type = object : TypeToken<List<BirthdayEvent>>() {}.type
        return runCatching {
            gson.fromJson<List<BirthdayEvent>>(json, type)
                ?.map { it.normalized() }
                ?: defaultEvents()
        }.getOrElse { defaultEvents() }
    }

    fun saveEvents(list: List<BirthdayEvent>) {
        prefs.edit().putString("events", gson.toJson(list)).apply()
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
            description = "تنبيهات مرنة ومتعددة للمناسبات والعد التنازلي بنغمة إشعارات الهاتف"
            setSound(defaultTone, audioAttr)
            enableVibration(true)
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
        val am = context.getSystemService(AlarmManager::class.java)
        val reg = context.getSharedPreferences(REGISTRY_PREFS, Context.MODE_PRIVATE)
        val codes = mutableSetOf(
            (event.id.hashCode() * 31) + 1,
            (event.id.hashCode() * 31) + 2
        )
        reg.getString(event.id, null)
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
        reg.edit().remove(event.id).apply()
    }

    fun rescheduleAll(context: Context) {
        ensureChannel(context)
        val now = LocalDateTime.now()
        EventRepository(context).loadEvents().forEach { ev ->
            schedule(context, ev, now)
        }
    }

    fun schedule(context: Context, event: BirthdayEvent, now: LocalDateTime = LocalDateTime.now()) {
        ensureChannel(context)
        cancel(context, event)
        val ev = event.normalized()
        if (ev.isFinished(now)) return

        val am = context.getSystemService(AlarmManager::class.java)
        val initialBase = if (ev.isCountdown) {
            ev.nextTargetDateTime(now)
        } else {
            ev.nextOccurrence(now.toLocalDate()).atTime(9, 0, 0)
        }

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
            putExtra("eventType", ev.effectiveType.name)
            putExtra("emoji", ev.displayEmoji)
            putExtra("repeatYearly", ev.effectiveRepeatYearly)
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
        ReminderScheduler.ensureChannel(context)
        val name = intent.getStringExtra("name") ?: return
        val eventId = intent.getStringExtra("eventId") ?: name
        val savedEvent = EventRepository(context).loadEvents().firstOrNull { it.id == eventId }

        val age = intent.getIntExtra("age", savedEvent?.turningAge() ?: 1)
        val legacyDayBefore = intent.getBooleanExtra("dayBefore", true)
        val rawOffset = intent.getLongExtra("offsetMin", -1L)
        val offsetMin = if (rawOffset >= 0L) rawOffset else if (legacyDayBefore) 1440L else 0L
        val isFemale = intent.getStringExtra("gender") == Gender.FEMALE.name
        val isCountdown = intent.getStringExtra("eventType") == EventType.COUNTDOWN.name
        val emoji = intent.getStringExtra("emoji") ?: "⏳"
        val offsetLabel = formatReminderLabel(offsetMin, isCountdown)

        val title: String
        val body: String
        if (isCountdown) {
            if (offsetMin == 0L) {
                title = "$emoji حان موعد $name الآن!"
                body = "انتهى العد التنازلي لمناسبة $name ✅"
            } else {
                title = "⏰ تذكير ($offsetLabel): $emoji $name"
                body = "اقترب موعد $name — افتح التطبيق لمتابعة العد التنازلي."
            }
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
        val openApp = PendingIntent.getActivity(
            context, notifId,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, ReminderScheduler.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openApp)
            .build()
        context.getSystemService(NotificationManager::class.java)
            .notify(notifId, notif)

        /* إعادة الجدولة التلقائية للسنة القادمة لكل حدث مفعّل فيه التكرار السنوي */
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
        val now = LocalDateTime.now()
        val sorted = EventRepository(context).loadEvents().sortedBy { it.sortKey(now) }
        val upcoming = sorted.filterNot { it.isFinished(now) }
        val displayList = upcoming.ifEmpty { sorted }
        provideContent { WidgetBody(displayList, mode, now) }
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
            GlanceText("🎂 النيل للمناسبات", style = GlanceTextStyle(color = ColorProvider(ComposeColor.White)))
            return@GlanceColumn
        }
        val nextQuad = next.countdownParts(now)
        when (mode) {
            1 -> {
                GlanceText("${next.displayEmoji} ${next.name}", style = GlanceTextStyle(color = ColorProvider(ComposeColor.White), fontWeight = GlanceFontWeight.Bold, fontSize = 14.sp))
                GlanceText(next.widgetRemainingLabel(now), style = GlanceTextStyle(color = ColorProvider(ComposeColor(0xFFFFD54F)), fontSize = 12.sp))
            }
            2 -> {
                GlanceText(if (next.isCountdown) "العد التنازلي القادم" else "المناسبة القادمة", style = GlanceTextStyle(color = ColorProvider(ComposeColor(0xFF93C5FD)), fontSize = 11.sp))
                GlanceText("${next.displayEmoji} ${next.name}", style = GlanceTextStyle(color = ColorProvider(ComposeColor.White), fontWeight = GlanceFontWeight.Bold, fontSize = 16.sp))
                val bigValue = when {
                    nextQuad.isFinished -> "انتهى ✅"
                    next.isBirthdayToday(now) -> "اليوم! 🎉"
                    nextQuad.days == 0L -> "${nextQuad.hours}س ${nextQuad.mins}د"
                    else -> "${nextQuad.days} يوم"
                }
                GlanceText(bigValue, style = GlanceTextStyle(color = ColorProvider(ComposeColor(0xFFFFD54F)), fontWeight = GlanceFontWeight.Bold, fontSize = 22.sp))
            }
            3 -> {
                GlanceText("${next.displayEmoji} ${next.name}", style = GlanceTextStyle(color = ColorProvider(ComposeColor.White), fontWeight = GlanceFontWeight.Bold, fontSize = 15.sp))
                GlanceSpacer(GlanceModifier.glanceHeight(6.dp))
                val line = if (nextQuad.isFinished) {
                    "انتهى العد التنازلي ✅"
                } else {
                    "${nextQuad.days}d  |  ${nextQuad.hours}h  |  ${nextQuad.mins}m"
                }
                GlanceText(line, style = GlanceTextStyle(color = ColorProvider(ComposeColor(0xFFFFD54F)), fontWeight = GlanceFontWeight.Bold, fontSize = 16.sp))
            }
            else -> {
                GlanceText("📅 القادمون في النيل", style = GlanceTextStyle(color = ColorProvider(ComposeColor(0xFFFFD54F)), fontWeight = GlanceFontWeight.Bold, fontSize = 14.sp))
                GlanceSpacer(GlanceModifier.glanceHeight(6.dp))
                events.take(4).forEach { ev ->
                    GlanceText("${ev.displayEmoji} ${ev.name} — ${ev.widgetRemainingLabel(now)}", style = GlanceTextStyle(color = ColorProvider(ComposeColor.White), fontSize = 13.sp))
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

/* ==================== واجهة المستخدم الرئيسية ==================== */

private val appPalettes = listOf(
    ComposeColor(0xFF0284C7), ComposeColor(0xFF4F46E5), ComposeColor(0xFF059669),
    ComposeColor(0xFFD97706), ComposeColor(0xFFDB2777), ComposeColor(0xFF7C3AED),
    ComposeColor(0xFF0D9488), ComposeColor(0xFFDC2626), ComposeColor(0xFF2563EB),
    ComposeColor(0xFF475569)
)

class MainActivity : ComponentActivity() {
    private val notifLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ReminderScheduler.ensureChannel(this)
        ReminderScheduler.rescheduleAll(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent { AlNilAppRoot() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlNilAppRoot() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember { EventRepository(ctx) }
    var events by remember { mutableStateOf(repo.loadEvents().sortedBy { it.sortKey() }) }
    var columns by remember { mutableIntStateOf(repo.getColumns()) }
    var themeIdx by remember { mutableIntStateOf(repo.getThemeIndex()) }
    var tab by remember { mutableIntStateOf(0) }
    var eventFilter by remember { mutableStateOf(EventFilter.ALL) }
    var selectedEventId by remember { mutableStateOf<String?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var editTarget by remember { mutableStateOf<BirthdayEvent?>(null) }
    var cardTarget by remember { mutableStateOf<BirthdayEvent?>(null) }

    val primary = appPalettes[themeIdx.coerceIn(0, appPalettes.lastIndex)]
    val scheme = if (isSystemInDarkTheme()) darkColorScheme(primary = primary) else lightColorScheme(primary = primary)

    MaterialTheme(colorScheme = scheme) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("🎂 ${stringResource(R.string.app_name)}", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    actions = {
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
                        events = events,
                        columns = columns,
                        filter = eventFilter,
                        onFilterChange = { newFilter ->
                            eventFilter = newFilter
                            selectedEventId = null
                        },
                        selectedEventId = selectedEventId,
                        onSelectEvent = { selectedEventId = it },
                        onOpenCard = { cardTarget = it },
                        onEdit = { editTarget = it },
                        onDelete = { ev ->
                            ReminderScheduler.cancel(ctx, ev)
                            events = events.filterNot { it.id == ev.id }
                            if (selectedEventId == ev.id) selectedEventId = null
                            repo.saveEvents(events)
                            scope.launch { refreshAllWidgets(ctx) }
                        }
                    )
                    1 -> SavedCardsScreen()
                    2 -> SettingsScreen(
                        themeIdx = themeIdx,
                        columns = columns,
                        onTheme = { themeIdx = it; repo.setThemeIndex(it) },
                        onCols = { columns = it; repo.setColumns(it) },
                        onToneSettings = { ReminderScheduler.openSystemToneSettings(ctx) }
                    )
                }
            }
        }

        if (showAdd || editTarget != null) {
            val initialType = editTarget?.effectiveType
                ?: if (eventFilter == EventFilter.COUNTDOWNS) EventType.COUNTDOWN else EventType.BIRTHDAY
            AddOrEditEventDialog(
                existing = editTarget,
                initialEventType = initialType,
                onDismiss = {
                    showAdd = false
                    editTarget = null
                },
                onSave = { ev ->
                    val normalizedEv = ev.normalized()
                    val now = LocalDateTime.now()
                    val updated = if (editTarget != null) {
                        events.map { if (it.id == normalizedEv.id) normalizedEv else it }
                    } else {
                        events + normalizedEv
                    }.sortedBy { it.sortKey(now) }
                    events = updated
                    repo.saveEvents(updated)
                    ReminderScheduler.schedule(ctx, normalizedEv)
                    if (normalizedEv.isCountdown && eventFilter == EventFilter.BIRTHDAYS) {
                        eventFilter = EventFilter.COUNTDOWNS
                    } else if (!normalizedEv.isCountdown && eventFilter == EventFilter.COUNTDOWNS) {
                        eventFilter = EventFilter.BIRTHDAYS
                    }
                    selectedEventId = normalizedEv.id
                    scope.launch { refreshAllWidgets(ctx) }
                    showAdd = false
                    editTarget = null
                }
            )
        }
        cardTarget?.let { ev -> CardStudioDialog(event = ev, onDismiss = { cardTarget = null }) }
    }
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
    filter: EventFilter,
    onFilterChange: (EventFilter) -> Unit,
    selectedEventId: String?,
    onSelectEvent: (String) -> Unit,
    onOpenCard: (BirthdayEvent) -> Unit,
    onEdit: (BirthdayEvent) -> Unit,
    onDelete: (BirthdayEvent) -> Unit
) {
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }

    val now = remember(tick) { LocalDateTime.now() }
    val filteredEvents = remember(events, filter) {
        when (filter) {
            EventFilter.ALL -> events
            EventFilter.BIRTHDAYS -> events.filter { !it.isCountdown }
            EventFilter.COUNTDOWNS -> events.filter { it.isCountdown }
        }
    }
    val hero = remember(events, filteredEvents, selectedEventId, tick) {
        val manuallySelected = selectedEventId?.let { id -> filteredEvents.firstOrNull { it.id == id } ?: events.firstOrNull { it.id == id } }
        manuallySelected
            ?: filteredEvents.firstOrNull { !it.isFinished(now) }
            ?: filteredEvents.firstOrNull()
            ?: events.firstOrNull { !it.isFinished(now) }
            ?: events.firstOrNull()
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
                    .padding(bottom = 8.dp)
            ) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    val repeatBadge = if (hero.effectiveRepeatYearly) " • 🔁 سنوي" else ""
                    val headerText = if (hero.isCountdown) {
                        "${hero.displayEmoji} عداد تنازلي$repeatBadge"
                    } else {
                        "${stringResource(R.string.next_event)} • ${hero.cardLang.flag}$repeatBadge"
                    }
                    Text(headerText, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(hero.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val subtitleText = when {
                        hero.isCountdown && q.isFinished -> "انتهى العد التنازلي ✅"
                        hero.isCountdown -> hero.formattedTargetSummary(now)
                        hero.isBirthdayToday(now) -> if (hero.gender == Gender.FEMALE) "اليوم عيد ميلادها! 🎉" else "اليوم عيد ميلاده! 🎉"
                        else -> {
                            val verb = if (hero.gender == Gender.FEMALE) "تُتم" else "يُتم"
                            "$verb ${hero.turningAge(now.toLocalDate())} عاماً"
                        }
                    }
                    Text(subtitleText, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(6.dp))
                    if (hero.isCountdown && q.isFinished) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                "انتهى العد التنازلي ✅",
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CountdownBox(String.format(Locale.US, "%d", q.days), "يوم", Modifier.weight(1f))
                            CountdownBox(String.format(Locale.US, "%02d", q.hours), "ساعة", Modifier.weight(1f))
                            CountdownBox(String.format(Locale.US, "%02d", q.mins), "دقيقة", Modifier.weight(1f))
                            CountdownBox(String.format(Locale.US, "%02d", q.secs), "ثانية", Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        /* ---------- شريط الفلترة المثبت في سطر واحد فقط ---------- */
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PillTabButton(
                label = "الكل",
                selected = filter == EventFilter.ALL,
                onClick = { onFilterChange(EventFilter.ALL) },
                compact = true
            )
            PillTabButton(
                label = "🎂 أعياد الميلاد",
                selected = filter == EventFilter.BIRTHDAYS,
                onClick = { onFilterChange(EventFilter.BIRTHDAYS) },
                compact = true
            )
            PillTabButton(
                label = "⏳ العد التنازلي",
                selected = filter == EventFilter.COUNTDOWNS,
                onClick = { onFilterChange(EventFilter.COUNTDOWNS) },
                compact = true
            )
        }

        /* ---------- قائمة البطاقات القابلة للتمرير وحدها أسفل البوستر ---------- */
        if (filteredEvents.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    when (filter) {
                        EventFilter.COUNTDOWNS -> "لا توجد عدادات تنازلية بعد — اضغط + لإضافة عداد تنازلي"
                        EventFilter.BIRTHDAYS -> "لا توجد أعياد ميلاد بعد — اضغط + للإضافة"
                        EventFilter.ALL -> "لا توجد مناسبات بعد — اضغط + للإضافة"
                    },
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
                items(filteredEvents, key = { it.id }) { ev ->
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
                                    if (ev.isCountdown) {
                                        Text(ev.displayEmoji)
                                    } else {
                                        Text(if (ev.gender == Gender.FEMALE) "♀️" else "♂️")
                                        Text(ev.cardLang.flag)
                                    }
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
                                } else if (ev.isCountdown) {
                                    Text("⏳")
                                }
                            }
                            Text(ev.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (ev.isCountdown) {
                                Spacer(Modifier.height(4.dp))
                                if (q.isFinished) {
                                    Text(
                                        "انتهى العد التنازلي ✅",
                                        color = MaterialTheme.colorScheme.secondary,
                                        fontWeight = FontWeight.SemiBold,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                } else {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            String.format(
                                                Locale.US,
                                                "%dي : %02dس : %02dد : %02dث",
                                                q.days, q.hours, q.mins, q.secs
                                            ),
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            } else {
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
                                IconButton(onClick = { onDelete(ev) }, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.Default.Delete, contentDescription = "حذف", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }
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
            decorFitsSystemWindows = false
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
                            IconButton(onClick = { f.delete(); files = files.filterNot { it == f } }) { Icon(Icons.Default.Delete, null) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(themeIdx: Int, columns: Int, onTheme: (Int) -> Unit, onCols: (Int) -> Unit, onToneSettings: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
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
    initialEventType: EventType = EventType.BIRTHDAY,
    onDismiss: () -> Unit,
    onSave: (BirthdayEvent) -> Unit
) {
    val ctx = LocalContext.current
    val isEdit = existing != null
    val startType = existing?.effectiveType ?: initialEventType
    val defaultTargetNow = remember { LocalDateTime.now().plusHours(1).withSecond(0).withNano(0) }

    var eventType by remember(existing?.id, initialEventType) { mutableStateOf(startType) }
    var countdownMode by remember(existing?.id, initialEventType) { mutableStateOf(CountdownInputMode.DATE_TIME) }
    var name by remember(existing?.id, initialEventType) { mutableStateOf(existing?.name ?: "") }
    var year by remember(existing?.id, initialEventType) {
        mutableStateOf(
            (existing?.year ?: if (startType == EventType.COUNTDOWN) defaultTargetNow.year else 1995).toString()
        )
    }
    var month by remember(existing?.id, initialEventType) {
        mutableStateOf(
            (existing?.month ?: if (startType == EventType.COUNTDOWN) defaultTargetNow.monthValue else 1).toString()
        )
    }
    var day by remember(existing?.id, initialEventType) {
        mutableStateOf(
            (existing?.day ?: if (startType == EventType.COUNTDOWN) defaultTargetNow.dayOfMonth else 15).toString()
        )
    }
    var hour by remember(existing?.id, initialEventType) {
        mutableStateOf(String.format(Locale.US, "%02d", existing?.hour ?: defaultTargetNow.hour))
    }
    var minute by remember(existing?.id, initialEventType) {
        mutableStateOf(String.format(Locale.US, "%02d", existing?.minute ?: defaultTargetNow.minute))
    }
    var durDays by remember(existing?.id, initialEventType) { mutableStateOf("0") }
    var durHours by remember(existing?.id, initialEventType) { mutableStateOf("0") }
    var durMins by remember(existing?.id, initialEventType) { mutableStateOf("30") }

    var emoji by remember(existing?.id, initialEventType) {
        mutableStateOf(existing?.emoji?.takeIf { it.isNotBlank() && it != "🎂" } ?: "⏳")
    }
    var repeatYearly by remember(existing?.id, initialEventType) {
        mutableStateOf(existing?.effectiveRepeatYearly ?: (startType == EventType.BIRTHDAY))
    }
    var repeatManuallyEdited by remember(existing?.id, initialEventType) { mutableStateOf(isEdit) }
    var gender by remember(existing?.id, initialEventType) { mutableStateOf(existing?.gender ?: Gender.MALE) }
    var cardLang by remember(existing?.id, initialEventType) { mutableStateOf(existing?.cardLang ?: CardLang.AR) }
    var langManuallyPicked by remember(existing?.id, initialEventType) { mutableStateOf(isEdit) }
    var dateManuallyEdited by remember(existing?.id, initialEventType) { mutableStateOf(isEdit) }

    val defaultReminders = remember(existing?.id, startType) {
        existing?.effectiveReminders()?.toSet()
            ?: if (startType == EventType.COUNTDOWN) setOf(0L) else setOf(1440L, 0L)
    }
    var selectedReminders by remember(existing?.id, initialEventType) { mutableStateOf(defaultReminders) }
    var remindersManuallyEdited by remember(existing?.id, initialEventType) { mutableStateOf(isEdit) }
    var customRemValue by remember(existing?.id, initialEventType) { mutableStateOf("") }
    var customRemUnit by remember(existing?.id, initialEventType) { mutableStateOf(ReminderUnit.MINUTE) }

    val dialogTitle = when {
        isEdit && eventType == EventType.COUNTDOWN -> "تعديل عداد تنازلي"
        isEdit -> "تعديل عيد ميلاد"
        eventType == EventType.COUNTDOWN -> "إضافة عداد تنازلي جديد"
        else -> stringResource(R.string.add_birthday)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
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
                        /* ---------- زر التبديل الثابت بين عيد ميلاد وعدّاد تنازلي ---------- */
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            PillTabButton(
                                label = "🎂 عيد ميلاد",
                                selected = eventType == EventType.BIRTHDAY,
                                onClick = {
                                    eventType = EventType.BIRTHDAY
                                    if (!dateManuallyEdited) {
                                        day = "15"
                                        month = "1"
                                        year = "1995"
                                    }
                                    if (!repeatManuallyEdited) {
                                        repeatYearly = true
                                    }
                                    if (!remindersManuallyEdited) {
                                        selectedReminders = setOf(1440L, 0L)
                                    }
                                }
                            )
                            PillTabButton(
                                label = "⏳ عداد تنازلي",
                                selected = eventType == EventType.COUNTDOWN,
                                onClick = {
                                    eventType = EventType.COUNTDOWN
                                    if (!dateManuallyEdited) {
                                        day = defaultTargetNow.dayOfMonth.toString()
                                        month = defaultTargetNow.monthValue.toString()
                                        year = defaultTargetNow.year.toString()
                                        hour = String.format(Locale.US, "%02d", defaultTargetNow.hour)
                                        minute = String.format(Locale.US, "%02d", defaultTargetNow.minute)
                                    }
                                    if (!repeatManuallyEdited) {
                                        repeatYearly = false
                                    }
                                    if (!remindersManuallyEdited) {
                                        selectedReminders = setOf(0L)
                                    }
                                }
                            )
                        }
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
                                            Toast.makeText(ctx, "يرجى إدخال الاسم أو عنوان المناسبة", Toast.LENGTH_SHORT).show()
                                            return@Button
                                        }

                                        val finalYear: Int
                                        val finalMonth: Int
                                        val finalDay: Int
                                        val finalHour: Int
                                        val finalMinute: Int
                                        val finalSecond: Int

                                        if (eventType == EventType.COUNTDOWN && countdownMode == CountdownInputMode.DURATION_FROM_NOW) {
                                            val d = parseLongSafe(durDays, 0L).coerceIn(0L, 36500L)
                                            val h = parseLongSafe(durHours, 0L).coerceIn(0L, 100000L)
                                            val m = parseLongSafe(durMins, 0L).coerceIn(0L, 1000000L)
                                            if (d == 0L && h == 0L && m == 0L) {
                                                Toast.makeText(ctx, "أدخل مدة لا تقل عن دقيقة واحدة", Toast.LENGTH_SHORT).show()
                                                return@Button
                                            }
                                            val target = LocalDateTime.now().plusDays(d).plusHours(h).plusMinutes(m)
                                            finalYear = target.year
                                            finalMonth = target.monthValue
                                            finalDay = target.dayOfMonth
                                            finalHour = target.hour
                                            finalMinute = target.minute
                                            finalSecond = target.second
                                        } else {
                                            finalYear = parseIntSafe(
                                                year,
                                                if (eventType == EventType.COUNTDOWN) defaultTargetNow.year else (existing?.year ?: 1995)
                                            ).coerceIn(1900, 9999)
                                            finalMonth = parseIntSafe(
                                                month,
                                                if (eventType == EventType.COUNTDOWN) defaultTargetNow.monthValue else (existing?.month ?: 1)
                                            ).coerceIn(1, 12)
                                            finalDay = parseIntSafe(
                                                day,
                                                if (eventType == EventType.COUNTDOWN) defaultTargetNow.dayOfMonth else (existing?.day ?: 1)
                                            ).coerceIn(1, 31)
                                            finalHour = if (eventType == EventType.COUNTDOWN) parseIntSafe(hour, defaultTargetNow.hour).coerceIn(0, 23) else 0
                                            finalMinute = if (eventType == EventType.COUNTDOWN) parseIntSafe(minute, defaultTargetNow.minute).coerceIn(0, 59) else 0
                                            finalSecond = 0
                                        }

                                        val reminderList = selectedReminders.sorted()
                                        val finalEmoji = if (eventType == EventType.COUNTDOWN) emoji else "🎂"

                                        val saved = existing?.copy(
                                            name = name.trim(),
                                            year = finalYear,
                                            month = finalMonth,
                                            day = finalDay,
                                            gender = gender,
                                            cardLang = cardLang,
                                            remindDayBefore = reminderList.contains(1440L),
                                            remindOnDay = reminderList.contains(0L),
                                            eventType = eventType,
                                            hour = finalHour,
                                            minute = finalMinute,
                                            second = finalSecond,
                                            emoji = finalEmoji,
                                            repeatYearly = repeatYearly,
                                            repeatYearlyConfigured = true,
                                            reminderOffsetsMinutes = reminderList
                                        ) ?: BirthdayEvent(
                                            name = name.trim(),
                                            year = finalYear,
                                            month = finalMonth,
                                            day = finalDay,
                                            gender = gender,
                                            cardLang = cardLang,
                                            remindDayBefore = reminderList.contains(1440L),
                                            remindOnDay = reminderList.contains(0L),
                                            eventType = eventType,
                                            hour = finalHour,
                                            minute = finalMinute,
                                            second = finalSecond,
                                            emoji = finalEmoji,
                                            repeatYearly = repeatYearly,
                                            repeatYearlyConfigured = true,
                                            reminderOffsetsMinutes = reminderList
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
                            if (eventType == EventType.BIRTHDAY && !langManuallyPicked) {
                                cardLang = detectLanguage(it)
                            }
                        },
                        label = {
                            Text(
                                if (eventType == EventType.COUNTDOWN) "عنوان المناسبة (سفر، اجتماع، موعد...)" else "الاسم",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (eventType == EventType.COUNTDOWN) {
                        Text("طريقة تحديد الموعد", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            PillTabButton(
                                label = "📅 تاريخ ووقت محدد",
                                selected = countdownMode == CountdownInputMode.DATE_TIME,
                                onClick = { countdownMode = CountdownInputMode.DATE_TIME }
                            )
                            PillTabButton(
                                label = "⏱️ مدة مفتوحة من الآن",
                                selected = countdownMode == CountdownInputMode.DURATION_FROM_NOW,
                                onClick = { countdownMode = CountdownInputMode.DURATION_FROM_NOW }
                            )
                        }

                        if (countdownMode == CountdownInputMode.DATE_TIME) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedTextField(
                                    value = day,
                                    onValueChange = { day = it; dateManuallyEdited = true },
                                    label = { Text("اليوم", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = month,
                                    onValueChange = { month = it; dateManuallyEdited = true },
                                    label = { Text("الشهر", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = year,
                                    onValueChange = { year = it; dateManuallyEdited = true },
                                    label = { Text("السنة", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = hour,
                                    onValueChange = { hour = it },
                                    label = { Text("الساعة (0-23)", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = minute,
                                    onValueChange = { minute = it },
                                    label = { Text("الدقيقة (0-59)", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedTextField(
                                    value = durDays,
                                    onValueChange = { durDays = it },
                                    label = { Text("أيام", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = durHours,
                                    onValueChange = { durHours = it },
                                    label = { Text("ساعات", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = durMins,
                                    onValueChange = { durMins = it },
                                    label = { Text("دقائق", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            val previewDays = parseLongSafe(durDays, 0L).coerceIn(0L, 36500L)
                            val previewHours = parseLongSafe(durHours, 0L).coerceIn(0L, 100000L)
                            val previewMins = parseLongSafe(durMins, 0L).coerceIn(0L, 1000000L)
                            val previewTarget = LocalDateTime.now()
                                .plusDays(previewDays)
                                .plusHours(previewHours)
                                .plusMinutes(previewMins)
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = if (previewDays == 0L && previewHours == 0L && previewMins == 0L) {
                                        "أدخل دقيقة واحدة على الأقل (مثال: 30 دقيقة أو 5 ساعات أو 40 يوماً)"
                                    } else {
                                        String.format(
                                            Locale.US,
                                            "الموعد المستهدف: %04d/%02d/%02d • %02d:%02d",
                                            previewTarget.year, previewTarget.monthValue, previewTarget.dayOfMonth,
                                            previewTarget.hour, previewTarget.minute
                                        )
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }
                        }

                        Text("أيقونة المناسبة", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Text(
                            text = "المختارة: $emoji ${countdownIconLabel(emoji)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            countdownIconOptions.forEach { option ->
                                PillTabButton(
                                    label = option.emoji,
                                    selected = emoji == option.emoji,
                                    onClick = { emoji = option.emoji }
                                )
                            }
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(
                                value = day,
                                onValueChange = { day = it; dateManuallyEdited = true },
                                label = { Text("اليوم", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = month,
                                onValueChange = { month = it; dateManuallyEdited = true },
                                label = { Text("الشهر", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = year,
                                onValueChange = { year = it; dateManuallyEdited = true },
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
                                onCheckedChange = {
                                    repeatYearly = it
                                    repeatManuallyEdited = true
                                }
                            )
                        }
                    }

                    /* ---------- قسم التذكير المفتوح والمرن ---------- */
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
                            val label = if (preset.offsetMinutes == 0L && eventType == EventType.BIRTHDAY) {
                                "🎂 وقت المناسبة"
                            } else {
                                preset.label
                            }
                            PillTabButton(
                                label = label,
                                selected = active,
                                onClick = {
                                    remindersManuallyEdited = true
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
                                    remindersManuallyEdited = true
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
                            "لا توجد تذكيرات مفعّلة لهذه المناسبة.",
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
                                    label = "${formatReminderLabel(offsetMin, eventType == EventType.COUNTDOWN)}  ✕",
                                    selected = true,
                                    onClick = {
                                        remindersManuallyEdited = true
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
