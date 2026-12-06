package com.myprogress.app

import android.app.*
import android.content.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextDirectionHeuristics
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject
import java.io.*
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

var UiLight by mutableStateOf(false)
fun applyUiTheme(light: Boolean) { UiLight = light }

private const val V17_CHANNEL = "jundi_prayer_alerts"

class PrayerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val name = intent.getStringExtra("prayer") ?: "الصلاة"
        val prefs = context.getSharedPreferences("my_progress", Context.MODE_PRIVATE)
        val index = listOf("الفجر", "الظهر", "العصر", "المغرب", "العشاء").indexOf(name)
        if (index >= 0 && !prefs.getBoolean("prayer_alert_$index", true)) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(NotificationChannel(V17_CHANNEL, "تنبيهات الصلاة", NotificationManager.IMPORTANCE_HIGH))
        val notification = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, V17_CHANNEL) else Notification.Builder(context)
        notification.setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle("حان وقت $name").setContentText("حافظ على صلاتك — جندي احتياط").setAutoCancel(true)
        manager.notify(name.hashCode(), notification.build())
        val pairs=listOf("الفجر" to "Fajr","الظهر" to "Dhuhr","العصر" to "Asr","المغرب" to "Maghrib","العشاء" to "Isha"); val times=runCatching{JSONObject(prefs.getString("prayer_times_raw","{}")?:"{}")}.getOrElse{JSONObject()}; pairs.forEachIndexed { i,p -> if(times.has(p.second) && prefs.getBoolean("prayer_alert_$i", true)) schedulePrayerAlarm(context,p.first,times.optString(p.second),710+i) }
    }
}


class PrayerBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs=context.getSharedPreferences("my_progress",Context.MODE_PRIVATE)
        val times=runCatching { JSONObject(prefs.getString("prayer_times_raw","{}")?:"{}") }.getOrElse { JSONObject() }
        listOf("Fajr" to "الفجر","Dhuhr" to "الظهر","Asr" to "العصر","Maghrib" to "المغرب","Isha" to "العشاء").forEachIndexed { i,p -> if(times.has(p.first) && prefs.getBoolean("prayer_alert_$i", true)) schedulePrayerAlarm(context,p.second,times.optString(p.first),710+i) }
    }
}

class AutomaticBackupWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result = try {
        val prefs = applicationContext.getSharedPreferences("my_progress", Context.MODE_PRIVATE)
        val root = JSONObject(); val data = JSONObject()
        prefs.all.forEach { (k,v) -> when(v) {
            is String -> data.put(k, JSONObject().put("type","string").put("value",v))
            is Boolean -> data.put(k, JSONObject().put("type","boolean").put("value",v))
            is Int -> data.put(k, JSONObject().put("type","int").put("value",v))
            is Long -> data.put(k, JSONObject().put("type","long").put("value",v))
            is Float -> data.put(k, JSONObject().put("type","float").put("value",v.toDouble()))
            is Set<*> -> data.put(k, JSONObject().put("type","stringSet").put("value",JSONArray(v.toList())))
        } }
        val photoFile = File(applicationContext.filesDir, "profile-photo.jpg")
        root.put("format","jundi-ehtiyat-backup").put("version",2).put("preferences",data)
        if (photoFile.exists()) root.put("profilePhotoBase64", android.util.Base64.encodeToString(photoFile.readBytes(), android.util.Base64.NO_WRAP))
        val dir = File(applicationContext.filesDir,"automatic-backups").apply { mkdirs() }
        File(dir,"backup-${System.currentTimeMillis()}.json").writeText(root.toString(2))
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(7)?.forEach { it.delete() }
        Result.success()
    } catch (_: Exception) { Result.retry() }
}

fun scheduleAutomaticBackup(context: Context) {
    val request = PeriodicWorkRequestBuilder<AutomaticBackupWorker>(24, TimeUnit.HOURS).build()
    WorkManager.getInstance(context).enqueueUniquePeriodicWork("jundi_auto_backup", ExistingPeriodicWorkPolicy.KEEP, request)
}

class DailyPrayerRefreshWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = try {
        val prefs = applicationContext.getSharedPreferences("my_progress", Context.MODE_PRIVATE)
        val city = prefs.getString("prayer_city", "Buraydah") ?: "Buraydah"
        val country = prefs.getString("prayer_country", "Saudi Arabia") ?: "Saudi Arabia"
        val method = prefs.getInt("prayer_method", 4)
        val timings = withContext(Dispatchers.IO) {
            val url = URL("https://api.aladhan.com/v1/timingsByCity?city=${URLEncoder.encode(city, "UTF-8")}&country=${URLEncoder.encode(country, "UTF-8")}&method=$method")
            val connection = url.openConnection() as HttpURLConnection
            connection.connectTimeout = 12000; connection.readTimeout = 12000
            try {
                if (connection.responseCode !in 200..299) throw IOException("Prayer API unavailable")
                JSONObject(connection.inputStream.bufferedReader().use { it.readText() }).getJSONObject("data").getJSONObject("timings")
            } finally { connection.disconnect() }
        }
        val names = listOf("Fajr" to "الفجر", "Dhuhr" to "الظهر", "Asr" to "العصر", "Maghrib" to "المغرب", "Isha" to "العشاء")
        val display = names.joinToString("\n") { "${it.second}: ${timings.optString(it.first)}" }
        prefs.edit().putString("prayer_times_raw", timings.toString()).putString("prayer_times", display)
            .putString("prayer_status", "تم التحديث التلقائي • ${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}").apply()
        names.forEachIndexed { i, pair -> if (prefs.getBoolean("prayer_alert_$i", true)) schedulePrayerAlarm(applicationContext, pair.second, timings.optString(pair.first), 710 + i) }
        Result.success()
    } catch (_: Exception) { Result.retry() }
}

fun schedulePrayerRefresh(context: Context) {
    val request = PeriodicWorkRequestBuilder<DailyPrayerRefreshWorker>(24, TimeUnit.HOURS).build()
    WorkManager.getInstance(context).enqueueUniquePeriodicWork("jundi_daily_prayer_refresh", ExistingPeriodicWorkPolicy.UPDATE, request)
}

private fun schedulePrayerAlarm(context: Context, prayer: String, time: String, requestCode: Int) {
    val parts = time.split(":"); if (parts.size < 2) return
    val cal = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, parts[0].toIntOrNull() ?: return); set(Calendar.MINUTE, parts[1].take(2).toIntOrNull() ?: return); set(Calendar.SECOND, 0); if (time.contains("PM", true) && get(Calendar.HOUR_OF_DAY) < 12) add(Calendar.HOUR_OF_DAY,12); if (time.contains("AM", true) && get(Calendar.HOUR_OF_DAY) == 12) set(Calendar.HOUR_OF_DAY,0); if (time.contains("PM", true) && get(Calendar.HOUR_OF_DAY) < 12) add(Calendar.HOUR_OF_DAY,12); if (before(Calendar.getInstance())) add(Calendar.DAY_OF_YEAR,1) }
    val intent = Intent(context, PrayerAlarmReceiver::class.java).putExtra("prayer", prayer)
    val pending = PendingIntent.getBroadcast(context, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    if (Build.VERSION.SDK_INT >= 23) alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pending) else alarm.set(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pending)
}

@Composable
fun AdvancedFeaturesScreen(prefs: android.content.SharedPreferences, onThemeChanged: () -> Unit) {
    val context = LocalContext.current
    var city by remember { mutableStateOf(prefs.getString("prayer_city", "Buraydah") ?: "Buraydah") }
    var country by remember { mutableStateOf(prefs.getString("prayer_country", "Saudi Arabia") ?: "Saudi Arabia") }
    var method by remember { mutableStateOf(prefs.getInt("prayer_method", 4)) }
    var prayerStatus by remember { mutableStateOf(prefs.getString("prayer_status", "لم يتم جلب المواقيت بعد") ?: "لم يتم جلب المواقيت بعد") }
    var prayerTimes by remember { mutableStateOf(prefs.getString("prayer_times", "") ?: "") }
    var loading by remember { mutableStateOf(false) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    var scheduleRows by remember { mutableStateOf(loadScheduleRows(prefs)) }
    var challenge by remember { mutableStateOf(prefs.getInt("active_challenge", 7)) }
    val challengeRunKey = "challenge_reward_${challenge}_${prefs.getString("challenge_start", todayString()) ?: todayString()}"
    var rewardClaimed by remember(challengeRunKey) { mutableStateOf(prefs.getBoolean(challengeRunKey, prefs.getBoolean("challenge_reward_$challenge", false))) }
    var biometricEnabled by remember { mutableStateOf(prefs.getBoolean("biometric_enabled_v17", false)) }
    var light by remember { mutableStateOf(prefs.getBoolean("light_theme", false)) }; SideEffect { applyUiTheme(light) }
    val xlsxLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")) { uri -> if (uri != null) runCatching { context.contentResolver.openOutputStream(uri)?.use { writeXlsx(it, prefs) } } }
    val pdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri -> if (uri != null) runCatching { context.contentResolver.openOutputStream(uri)?.use { writePdf(it, prefs) } } }
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { ScreenTitle("جندي احتياط 1.11", "إدارة الانضباط والحماية والنسخ والتصدير") }
        item { Card { Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.End) {
            Text("جدولة العادات والعبادات", fontWeight = FontWeight.Bold)
            Text("حدد أيام التكرار وأوقف أي بند مؤقتًا دون حذفه", style = MaterialTheme.typography.bodySmall)
            val all = loadHabits(prefs).map { Triple("عادة", it.title, it.id) } + loadWorship(prefs).map { Triple("عبادة", it.title, it.id) }
            all.forEach { (category, title, habitId) ->
                val label = "$category: $habitId"
                val old = scheduleRows.optJSONObject(label) ?: scheduleRows.optJSONObject("$category: $title") ?: JSONObject().put("days","1111111").put("paused",false)
                var paused by remember(label, scheduleRows.toString()) { mutableStateOf(old.optBoolean("paused",false)) }
                var days by remember(label, scheduleRows.toString()) { mutableStateOf(old.optString("days","1111111")) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("$category: $title", modifier = Modifier.weight(1f))
                    Text("إيقاف", style = MaterialTheme.typography.labelSmall)
                    Switch(checked = paused, onCheckedChange = { paused = it; val o=JSONObject(scheduleRows.toString()).put(label,JSONObject().put("days",days).put("paused",it)); scheduleRows=o; prefs.edit().putString("habit_schedule_v17",o.toString()).apply() })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) { listOf("ح","ن","ث","ر","خ","ج","س").forEachIndexed { i,d -> FilterChip(selected = days.getOrNull(i)=='1', onClick = { days=days.mapIndexed { j,c -> if(j==i) if(c=='1') '0' else '1' else c }.joinToString(""); val o=JSONObject(scheduleRows.toString()).put(label,JSONObject().put("days",days).put("paused",paused)); scheduleRows=o; prefs.edit().putString("habit_schedule_v17",o.toString()).apply() }, label = { Text(d) }) } }
                Divider()
            }
        } } }
        item { Card { Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("مواقيت الصلاة والتنبيهات", fontWeight = FontWeight.Bold)
            OutlinedTextField(city,{city=it},label={Text("المدينة")},singleLine=true)
            OutlinedTextField(country,{country=it},label={Text("الدولة")},singleLine=true)
            OutlinedTextField(method.toString(),{method=it.toIntOrNull()?:4},label={Text("طريقة الحساب (AlAdhan) مثال 4 أم القرى")},singleLine=true)
            Button(onClick={
                if (Build.VERSION.SDK_INT >= 33) notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                prefs.edit().putString("prayer_city",city).putString("prayer_country",country).putInt("prayer_method",method).apply(); loading=true
                kotlinx.coroutines.MainScope().launch {
                    val result = withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { val url=java.net.URL("https://api.aladhan.com/v1/timingsByCity?city=${java.net.URLEncoder.encode(city,"UTF-8")}&country=${java.net.URLEncoder.encode(country,"UTF-8")}&method=$method"); val c=url.openConnection() as java.net.HttpURLConnection; c.connectTimeout=12000;c.readTimeout=12000; JSONObject(c.inputStream.bufferedReader().readText()).getJSONObject("data").getJSONObject("timings") }.getOrNull() }
                    loading=false
                    if(result!=null) { val names=listOf("Fajr" to "الفجر","Dhuhr" to "الظهر","Asr" to "العصر","Maghrib" to "المغرب","Isha" to "العشاء"); val out=names.joinToString("\n") { "${it.second}: ${result.optString(it.first)}" }; prayerTimes=out; prefs.edit().putString("prayer_times_raw",result.toString()).apply(); prayerStatus="تم التحديث من AlAdhan • ${java.text.SimpleDateFormat("yyyy-MM-dd",Locale.US).format(Date())}"; prefs.edit().putString("prayer_times",out).putString("prayer_status",prayerStatus).apply(); names.forEachIndexed { i,p -> schedulePrayerAlarm(context,p.second,result.optString(p.first),710+i) }; schedulePrayerRefresh(context) }
                    else prayerStatus="تعذر جلب المواقيت؛ تحقق من الاتصال والمدينة"
                }
            }, enabled=!loading) { Text(if(loading) "جارٍ الجلب..." else "جلب المواقيت وجدولة التنبيهات") }
            Text(prayerStatus, style=MaterialTheme.typography.bodySmall)
            listOf("الفجر", "الظهر", "العصر", "المغرب", "العشاء").forEachIndexed { i, prayer ->
                var enabled by remember { mutableStateOf(prefs.getBoolean("prayer_alert_$i", true)) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = enabled, onCheckedChange = { enabled = it; prefs.edit().putBoolean("prayer_alert_$i", it).apply(); if (it && prayerTimes.isNotBlank()) { val key = listOf("Fajr", "Dhuhr", "Asr", "Maghrib", "Isha")[i]; schedulePrayerAlarm(context, prayer, runCatching { JSONObject(prefs.getString("prayer_times_raw", "{}") ?: "{}").optString(key) }.getOrDefault(""), 710+i) } else { val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager; val pi = PendingIntent.getBroadcast(context, 710+i, Intent(context, PrayerAlarmReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE); alarm.cancel(pi) } })
                    Text("تنبيه $prayer", modifier = Modifier.weight(1f))
                }
            }
            if(prayerTimes.isNotBlank()) Text(prayerTimes)
            Text("المصدر: AlAdhan API. راجع طريقة الحساب وتوقيت المدينة؛ التنبيهات تعمل بعد منح إذن الإشعارات.", style=MaterialTheme.typography.bodySmall)
        } } }
        item { Card { Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("الحماية بالبصمة", fontWeight = FontWeight.Bold)
            Button(onClick={
                val activity=context as? androidx.fragment.app.FragmentActivity
                if(activity!=null) { val executor=ContextCompat.getMainExecutor(context); val prompt=BiometricPrompt(activity,executor,object:BiometricPrompt.AuthenticationCallback(){ override fun onAuthenticationSucceeded(result:BiometricPrompt.AuthenticationResult){ prefs.edit().putBoolean("biometric_enabled_v17",true).apply(); biometricEnabled = true } }); val info=BiometricPrompt.PromptInfo.Builder().setTitle("جندي احتياط").setSubtitle("تأكيد هويتك بالبصمة أو قفل الجهاز").setAllowedAuthenticators(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG or androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL).build(); prompt.authenticate(info) }
            }) { Text("اختبار وتفعيل المصادقة الحيوية") }
            Text(if(biometricEnabled) "المصادقة الحيوية مفعلة وسيطلبها التطبيق عند الرجوع إليه بعد الخروج" else "يتطلب جهازًا يدعم البصمة أو قفل الشاشة")
            if(biometricEnabled) OutlinedButton(onClick={prefs.edit().putBoolean("biometric_enabled_v17",false).apply(); biometricEnabled=false}) { Text("إيقاف البصمة") }
        } } }
        item { Card { Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.End) {
            Text("المظهر", fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically) { Text(if(light) "الوضع النهاري" else "الوضع الليلي", modifier=Modifier.weight(1f)); Switch(checked=light,onCheckedChange={light=it;prefs.edit().putBoolean("light_theme",it).apply();applyUiTheme(it);onThemeChanged()}) }
        } } }
        item { Card { Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("تحديات الانضباط", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) { listOf(7,30,90).forEach { FilterChip(selected=challenge==it,onClick={challenge=it;prefs.edit().putInt("active_challenge",it).putString("challenge_start",todayString()).apply()},label={Text("$it يوم")}) } }
            val progress = challengeDaysDone(prefs, challenge)
            val completed = challengeCompleted(prefs, challenge)
            Text("التحدي الحالي: $progress / $challenge يوم • النقاط الإجمالية: ${calculatePoints(prefs)}")
            LinearProgressIndicator(progress={progress.toFloat()/challenge},modifier=Modifier.fillMaxWidth())
            if (completed && !rewardClaimed) Button(onClick = { prefs.edit().putBoolean(challengeRunKey, true).putBoolean("challenge_reward_$challenge", true).apply(); rewardClaimed = true }, modifier = Modifier.fillMaxWidth()) { Text("استلام وسام التحدي ومكافأة ${challenge} نقطة") }
            else if (rewardClaimed) Text("تم استلام مكافأة هذا التحدي مرة واحدة", color = Color(0xFFE5C16B))
            else Text("حقق 70% على الأقل من البنود المجدولة في كل يوم من مدة التحدي لفتح المكافأة.",style=MaterialTheme.typography.bodySmall)
            Text("النقاط محفوظة على مستوى كل يوم، ومكافأة التحدي لا تُضاف أكثر من مرة.",style=MaterialTheme.typography.bodySmall)
        } } }
        item { Card { Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("تصدير التقارير", fontWeight = FontWeight.Bold)
            Button(onClick={xlsxLauncher.launch("Jundi-Ehtiyat-${todayString()}.xlsx")},modifier=Modifier.fillMaxWidth()) { Icon(Icons.Default.TableChart,null); Text("تصدير Excel XLSX") }
            OutlinedButton(onClick={pdfLauncher.launch("Jundi-Ehtiyat-${todayString()}.pdf")},modifier=Modifier.fillMaxWidth()) { Icon(Icons.Default.PictureAsPdf,null); Text("تصدير تقرير PDF") }
            Text("يشمل التقرير الحركات المالية والحسابات والأهداف والمهام وسجل الأيام.",style=MaterialTheme.typography.bodySmall)
        } } }
        item { Card { Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.End) {
            Text("النسخ الاحتياطي التلقائي",fontWeight=FontWeight.Bold)
            Button(onClick={scheduleAutomaticBackup(context)},modifier=Modifier.fillMaxWidth()) { Icon(Icons.Default.Backup,null); Text("تفعيل نسخة احتياطية يومية") }
            Text("تُحفظ آخر 7 نسخ داخل مساحة التطبيق الخاصة. لا تحذف التطبيق قبل تصدير نسخة خارجية.",style=MaterialTheme.typography.bodySmall)
        } } }
    }
}

private fun todayString()=SimpleDateFormat("yyyy-MM-dd",Locale.US).format(Date())
private fun loadScheduleRows(p: android.content.SharedPreferences)=runCatching { JSONObject(p.getString("habit_schedule_v17","{}")?:"{}") }.getOrElse { JSONObject() }

private fun writePdf(out: OutputStream,p:android.content.SharedPreferences) {
    val document = PdfDocument()
    val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { textSize = 12f; color = android.graphics.Color.BLACK }
    val pageWidth = 595; val pageHeight = 842; val margin = 36; val contentWidth = pageWidth - margin * 2
    var pageNo = 1
    var page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNo).create())
    var canvas = page.canvas
    var y = 40f
    fun newPage() { document.finishPage(page); pageNo++; page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNo).create()); canvas = page.canvas; y = 40f }
    fun paragraph(text: String, size: Float = 12f, bold: Boolean = false) {
        paint.textSize = size; paint.typeface = if (bold) android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD) else android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, contentWidth).setAlignment(Layout.Alignment.ALIGN_OPPOSITE).setTextDirection(TextDirectionHeuristics.RTL).setIncludePad(false).build()
        if (y + layout.height > pageHeight - 36) newPage()
        canvas.save(); canvas.translate(margin.toFloat(), y); layout.draw(canvas); canvas.restore(); y += layout.height + 10f
    }
    paragraph("جندي احتياط — تقرير التقدم والمالية", 18f, true)
    paragraph("تاريخ إنشاء التقرير: ${todayString()}")
    paragraph("الحركات المالية", 15f, true)
    val entries = runCatching { val a=JSONArray(p.getString("entries", "[]")); (0 until a.length()).map { a.getJSONObject(it) } }.getOrDefault(emptyList())
    entries.forEach { paragraph("${it.optString("date")} | ${it.optString("type")} | ${it.optString("title")} | ${it.optDouble("amount")} ${it.optString("currency")} | ${it.optString("accountName")}") }
    val transfers = runCatching { val a=JSONArray(p.getString("account_transfers_v1", "[]")); (0 until a.length()).map { a.getJSONObject(it) } }.getOrDefault(emptyList())
    transfers.forEach { paragraph("تحويل داخلي: من ${it.optString("from")} إلى ${it.optString("to")} | ${it.optDouble("amount")} ${it.optString("currency")} | ${it.optString("date")}") }
    paragraph("الديون والمستحقات", 15f, true)
    val debts = runCatching { val a=JSONArray(p.getString("debts_v1", "[]")); (0 until a.length()).map { a.getJSONObject(it) } }.getOrDefault(emptyList())
    debts.forEach { paragraph("${it.optString("kind")} — ${it.optString("person")} | أصل ${it.optDouble("amount")} ${it.optString("currency")} | مسدد ${it.optDouble("paid")} | متبقي ${ (it.optDouble("amount")-it.optDouble("paid")).coerceAtLeast(0.0) } | استحقاق ${it.optString("due")}") }
    paragraph("سجل عمليات السداد", 13f, true)
    val payments = runCatching { val a=JSONArray(p.getString("debt_payments_v1", "[]")); (0 until a.length()).map { a.getJSONObject(it) } }.getOrDefault(emptyList())
    payments.forEach { payment ->
        val person = debts.firstOrNull { it.optString("id") == payment.optString("debtId") }?.optString("person") ?: "دين محذوف"
        paragraph("${payment.optString("date")} | ${person} | ${payment.optDouble("amount")}")
    }
    paragraph("الأهداف", 15f, true)
    val goals = runCatching { val a=JSONArray(p.getString("goals", "[]")); (0 until a.length()).map { a.getJSONObject(it) } }.getOrDefault(emptyList())
    goals.forEach { paragraph("${it.optString("title")}: ${it.optDouble("current")} من ${it.optDouble("target")} ${it.optString("currency")}") }
    paragraph("المهام", 15f, true)
    val tasks = runCatching { val a=JSONArray(p.getString("tasks_v1", "[]")); (0 until a.length()).map { a.getJSONObject(it) } }.getOrDefault(emptyList())
    tasks.forEach { paragraph("${if (it.optBoolean("done")) "مكتملة" else "مفتوحة"} — ${it.optString("title")} — ${it.optString("due")}") }
    document.finishPage(page); document.writeTo(out); document.close()
}

private fun xmlEscape(s:String)=s.filter { it == '\t' || it == '\n' || it == '\r' || it.code >= 0x20 }.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")

private fun writeXlsx(out:OutputStream,p:android.content.SharedPreferences){
    val entries=runCatching{val a=JSONArray(p.getString("entries","[]"));(0 until a.length()).map{a.getJSONObject(it)}}.getOrDefault(emptyList())
    val rows=buildString {
        append("<row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>Date</t></is></c><c r=\"B1\" t=\"inlineStr\"><is><t>Type</t></is></c><c r=\"C1\" t=\"inlineStr\"><is><t>Description</t></is></c><c r=\"D1\" t=\"inlineStr\"><is><t>Amount</t></is></c><c r=\"E1\" t=\"inlineStr\"><is><t>Currency</t></is></c><c r=\"F1\" t=\"inlineStr\"><is><t>Account</t></is></c></row>")
        entries.forEachIndexed{ i,o -> val r=i+2; append("<row r=\"$r\"><c r=\"A$r\" t=\"inlineStr\"><is><t>${xmlEscape(o.optString("date"))}</t></is></c><c r=\"B$r\" t=\"inlineStr\"><is><t>${xmlEscape(o.optString("type"))}</t></is></c><c r=\"C$r\" t=\"inlineStr\"><is><t>${xmlEscape(o.optString("title"))}</t></is></c><c r=\"D$r\"><v>${o.optDouble("amount")}</v></c><c r=\"E$r\" t=\"inlineStr\"><is><t>${xmlEscape(o.optString("currency"))}</t></is></c><c r=\"F$r\" t=\"inlineStr\"><is><t>${xmlEscape(o.optString("accountName"))}</t></is></c></row>") }
        val transfers=runCatching{val a=JSONArray(p.getString("account_transfers_v1","[]"));(0 until a.length()).map{a.getJSONObject(it)}}.getOrDefault(emptyList())
        transfers.forEachIndexed { i,o -> val r=entries.size+2+i; append("<row r=\"$r\"><c r=\"A$r\" t=\"inlineStr\"><is><t>TRANSFER</t></is></c><c r=\"B$r\" t=\"inlineStr\"><is><t>${xmlEscape(o.optString("from"))} → ${xmlEscape(o.optString("to"))}</t></is></c><c r=\"D$r\"><v>${o.optDouble("amount")}</v></c><c r=\"E$r\" t=\"inlineStr\"><is><t>${xmlEscape(o.optString("currency"))}</t></is></c><c r=\"F$r\" t=\"inlineStr\"><is><t>${xmlEscape(o.optString("date"))}</t></is></c></row>") }
        val accounts=runCatching{val a=JSONArray(p.getString("finance_accounts_v1","[]"));(0 until a.length()).map{a.getJSONObject(it)}}.getOrDefault(emptyList())
        accounts.forEach { o -> val r=entries.size+transfers.size+2+accounts.indexOf(o); append("<row r=\"$r\"><c r=\"A$r\" t=\"inlineStr\"><is><t>ACCOUNT</t></is></c><c r=\"C$r\" t=\"inlineStr\"><is><t>${xmlEscape(o.optString("name"))}</t></is></c><c r=\"D$r\"><v>${o.optDouble("openingBalance")}</v></c><c r=\"E$r\" t=\"inlineStr\"><is><t>${xmlEscape(o.optString("currency"))}</t></is></c></row>") }
        val goals=runCatching{val a=JSONArray(p.getString("goals","[]"));(0 until a.length()).map{a.getJSONObject(it)}}.getOrDefault(emptyList())
        goals.forEachIndexed { i,o -> val r=entries.size+transfers.size+accounts.size+2+i; append("<row r=\"$r\"><c r=\"A$r\" t=\"inlineStr\"><is><t>GOAL</t></is></c><c r=\"C$r\" t=\"inlineStr\"><is><t>${xmlEscape(o.optString("title"))}</t></is></c><c r=\"D$r\"><v>${o.optDouble("current")}</v></c><c r=\"E$r\" t=\"inlineStr\"><is><t>${xmlEscape(o.optString("currency"))}</t></is></c><c r=\"F$r\"><v>${o.optDouble("target")}</v></c></row>") }
        val debts=runCatching{val a=JSONArray(p.getString("debts_v1","[]"));(0 until a.length()).map{a.getJSONObject(it)}}.getOrDefault(emptyList())
        debts.forEachIndexed { i,o -> val r=entries.size+transfers.size+accounts.size+goals.size+2+i; append("<row r=\"$r\"><c r=\"A$r\" t=\"inlineStr\"><is><t>DEBT</t></is></c><c r=\"C$r\" t=\"inlineStr\"><is><t>${xmlEscape(o.optString("person"))}</t></is></c><c r=\"D$r\"><v>${o.optDouble("amount")}</v></c><c r=\"E$r\" t=\"inlineStr\"><is><t>${xmlEscape(o.optString("currency"))}</t></is></c><c r=\"F$r\"><v>${(o.optDouble("amount")-o.optDouble("paid")).coerceAtLeast(0.0)}</v></c></row>") }
        val payments=runCatching{val a=JSONArray(p.getString("debt_payments_v1","[]"));(0 until a.length()).map{a.getJSONObject(it)}}.getOrDefault(emptyList())
        payments.forEachIndexed { i,o -> val r=entries.size+transfers.size+accounts.size+goals.size+debts.size+2+i; append("<row r=\"$r\"><c r=\"A$r\" t=\"inlineStr\"><is><t>DEBT_PAYMENT</t></is></c><c r=\"B$r\" t=\"inlineStr\"><is><t>${xmlEscape(o.optString("date"))}</t></is></c><c r=\"C$r\" t=\"inlineStr\"><is><t>${xmlEscape(o.optString("debtId"))}</t></is></c><c r=\"D$r\"><v>${o.optDouble("amount")}</v></c></row>") }
    }
    val zip=ZipOutputStream(out);fun file(name:String,content:String){zip.putNextEntry(ZipEntry(name));zip.write(content.toByteArray(Charsets.UTF_8));zip.closeEntry()}
    file("[Content_Types].xml","<?xml version=\"1.0\" encoding=\"UTF-8\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/><Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/></Types>")
    file("_rels/.rels","<?xml version=\"1.0\" encoding=\"UTF-8\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>")
    file("xl/workbook.xml","<?xml version=\"1.0\" encoding=\"UTF-8\"?><workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets><sheet name=\"Finance\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>")
    file("xl/_rels/workbook.xml.rels","<?xml version=\"1.0\" encoding=\"UTF-8\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/></Relationships>")
    file("xl/worksheets/sheet1.xml","<?xml version=\"1.0\" encoding=\"UTF-8\"?><worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>$rows</sheetData></worksheet>");zip.finish()
}
