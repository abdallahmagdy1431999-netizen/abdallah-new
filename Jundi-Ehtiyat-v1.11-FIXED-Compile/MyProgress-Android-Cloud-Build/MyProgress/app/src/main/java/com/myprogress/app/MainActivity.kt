package com.myprogress.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.net.Uri
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

private var Bg by mutableStateOf(Color(0xFF06152F))
private var Panel by mutableStateOf(Color(0xFF102B50))
private var Blue by mutableStateOf(Color(0xFF00D6E8))
private var Muted by mutableStateOf(Color(0xFF9BB2CE))
private var White by mutableStateOf(Color(0xFFF3F8FF))
private var Green by mutableStateOf(Color(0xFF35D6C0))
private fun applyPalette(light: Boolean) { if(light) { Bg=Color(0xFFF1F5F9); Panel=Color.White; Blue=Color(0xFF006B78); Muted=Color(0xFF526579); White=Color(0xFF172333); Green=Color(0xFF16836D) } else { Bg=Color(0xFF06152F); Panel=Color(0xFF102B50); Blue=Color(0xFF00D6E8); Muted=Color(0xFF9BB2CE); White=Color(0xFFF3F8FF); Green=Color(0xFF35D6C0) } }

class MainActivity : androidx.fragment.app.FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("my_progress", MODE_PRIVATE)
        migrateStableFinanceIds(prefs)
        migrateStableHabitIds(prefs)
        scheduleAutomaticBackup(this)
        if (prefs.contains("prayer_times_raw")) schedulePrayerRefresh(this)
        applyUiTheme(prefs.getBoolean("light_theme", false))
        setContent { MyProgressApp(prefs) }
    }
}

private fun migrateStableFinanceIds(prefs: android.content.SharedPreferences) {
    val accounts = loadFinanceAccounts(prefs)
    if (accounts.isNotEmpty()) saveFinanceAccounts(prefs, accounts)
    val accountByName = accounts.associateBy { it.name to it.currency }
    val entries = loadEntries(prefs).map { e -> e.copy(accountId = e.accountId.ifBlank { accountByName[e.accountName to e.currency]?.id.orEmpty() }) }
    if (entries.isNotEmpty()) saveEntries(prefs, entries)
    val transfers = loadTransfers(prefs).map { t ->
        val from = accounts.firstOrNull { it.name == t.from && it.currency == t.currency }
        val to = accounts.firstOrNull { it.name == t.to && it.currency == t.currency }
        t.copy(fromId = t.fromId.ifBlank { from?.id.orEmpty() }, toId = t.toId.ifBlank { to?.id.orEmpty() })
    }
    if (transfers.isNotEmpty()) saveTransfers(prefs, transfers)
    val debts = loadDebts(prefs)
    if (debts.isNotEmpty()) saveDebts(prefs, debts)
}

data class Entry(val title: String, val amount: Double, val currency: String, val type: String, val date: String, val rateToEgp: Double = 0.0, val accountName: String = "", val id: String = java.util.UUID.randomUUID().toString(), val accountId: String = "")
data class Habit(val title: String, val done: Boolean, val rating: Int = 0, val id: String = java.util.UUID.randomUUID().toString())
data class Goal(val title: String, val current: Double, val target: Double, val currency: String)
data class TaskItem(val title: String, val due: String, val priority: String, val done: Boolean = false, val completedOn: String = "")
data class DailyNote(val date: String, val note: String, val rating: Int, val tomorrow: String)
data class FinanceAccount(val name: String, val currency: String, val openingBalance: Double, val id: String = java.util.UUID.randomUUID().toString())
data class DebtRecord(val person: String, val amount: Double, val currency: String, val kind: String, val due: String, val note: String, val paid: Double = 0.0, val id: String = java.util.UUID.randomUUID().toString())
data class DebtPayment(val debtId: String, val amount: Double, val date: String, val note: String = "", val id: String = java.util.UUID.randomUUID().toString())

private fun todayKey() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

@Composable
fun MyProgressApp(prefs: android.content.SharedPreferences) {
    var tab by remember { mutableStateOf(0) }
    var entries by remember { mutableStateOf(loadEntries(prefs)) }
    var habits by remember { mutableStateOf(loadHabits(prefs)) }
    var worship by remember { mutableStateOf(loadWorship(prefs)) }
    var goals by remember { mutableStateOf(loadGoals(prefs)) }
    var tasks by remember { mutableStateOf(loadTasks(prefs)) }
    var notes by remember { mutableStateOf(loadDailyNotes(prefs)) }
    val activeHabitIndices = visibleHabitIndices(prefs, habits, "عادة")
    val activeWorshipIndices = visibleHabitIndices(prefs, worship, "عبادة")
    val visibleHabits = activeHabitIndices.mapNotNull { habits.getOrNull(it) }
    val visibleWorship = activeWorshipIndices.mapNotNull { worship.getOrNull(it) }
    var showTask by remember { mutableStateOf(false) }
    var editingTaskIndex by remember { mutableStateOf<Int?>(null) }
    var editingGoalIndex by remember { mutableStateOf<Int?>(null) }
    var showDaily by remember { mutableStateOf(false) }
    var showEntry by remember { mutableStateOf(false) }
    var editingEntry by remember { mutableStateOf<Entry?>(null) }
    var showHabit by remember { mutableStateOf(false) }
    var showGoal by remember { mutableStateOf(false) }
    var showAccounts by remember { mutableStateOf(false) }
    var showProfile by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var locked by remember { mutableStateOf(hasPin(prefs) || prefs.getBoolean("biometric_enabled_v17", false)) }
    var pinDraft by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf("") }
    var exchange by remember { mutableStateOf(prefs.getFloat("exchange", 13.0f).toDouble()) }
    var rateText by remember { mutableStateOf("1 SAR ≈ ${"%.2f".format(exchange)} EGP") }
    var rateBusy by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, prefs) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP &&
                (hasPin(prefs) || prefs.getBoolean("biometric_enabled_v17", false))) {
                locked = true
                pinDraft = ""
                pinError = ""
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var personName by remember { mutableStateOf(prefs.getString("profile_name", "الجندي") ?: "الجندي") }
    var slogan by remember { mutableStateOf((0..2).map { prefs.getString("slogan_$it", listOf("الواجب", "الشرف", "الوطن")[it]) ?: "" }) }
    var photoUri by remember { mutableStateOf(prefs.getString("profile_photo", null)) }
    val backupExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) runCatching { context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(exportPreferences(prefs, context)) } }
    }
    val backupImport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { restorePreferences(prefs, it.readText(), context) } }.onSuccess { locked = hasPin(prefs) || prefs.getBoolean("biometric_enabled_v17", false); (context as? MainActivity)?.recreate() }
    }
    val csvExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) runCatching { context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write("\uFEFF" + exportFinanceCsv(loadEntries(prefs), loadFinanceAccounts(prefs), loadDebts(prefs), loadTransfers(prefs))) } }
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            runCatching {
                val target = java.io.File(context.filesDir, "profile-photo.jpg")
                context.contentResolver.openInputStream(uri)?.use { input -> target.outputStream().use { output -> input.copyTo(output) } }
                val stored = "file://${target.absolutePath}"
                prefs.edit().putString("profile_photo", stored).apply(); photoUri = stored
            }
        }
    }
    val income = entries.filter { it.type == "دخل" }.sumOf { it.amount }
    val expense = entries.filter { it.type == "مصروف" }.sumOf { it.amount }
    val doneCount = visibleHabits.count { it.done } + visibleWorship.count { it.done }
    val totalCount = visibleHabits.size + visibleWorship.size
    val earnedPoints = calculatePoints(prefs)
    val streakDays = calculateStreak(prefs)

    val lightMode = UiLight
    SideEffect { applyPalette(lightMode); applyUiTheme(lightMode) }
    val appColors = if (lightMode) lightColorScheme(primary = Color(0xFF006B78), background = Color(0xFFF4F7FA), surface = Color.White, onBackground = Color(0xFF172333), onSurface = Color(0xFF172333)) else darkColorScheme(primary = Blue, background = Bg, surface = Panel, onBackground = White, onSurface = White)
    MaterialTheme(colorScheme = appColors) {
        Scaffold(containerColor = Bg, bottomBar = {
            NavigationBar(containerColor = Panel, contentColor = White) {
                listOf("الرئيسية", "عباداتي", "عاداتي", "مهامي", "سجلي", "أموالي", "أهدافي", "تقاريري", "الإعدادات").forEachIndexed { index, label ->
                    val icons = listOf(Icons.Default.Dashboard, Icons.Default.Favorite, Icons.Default.Repeat, Icons.Default.Checklist, Icons.Default.CalendarMonth, Icons.Default.AccountBalanceWallet, Icons.Default.Flag, Icons.Default.BarChart, Icons.Default.Settings)
                    NavigationBarItem(selected = tab == index, onClick = { tab = index }, icon = { Icon(icons[index], null) }, label = { Text(label, fontSize = 10.sp) }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Blue, selectedTextColor = Blue, indicatorColor = Blue.copy(alpha = .15f), unselectedIconColor = Muted, unselectedTextColor = Muted))
                }
            }
        }) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when (tab) {
                    0 -> Dashboard(entries, visibleHabits + visibleWorship, goals, income, expense, doneCount, rateText, personName, slogan, photoUri, earnedPoints, streakDays, onProfile = { showProfile = true }, onAdd = { showEntry = true }, onHabits = { tab = 2 }, onDailyLog = { tab = 4 }, onAccounts = { showAccounts = true })
                    1 -> HabitsScreen("عباداتي", "انضباطك في عبادتك", visibleWorship, onAdd = { showHabit = true }, onToggle = { i, rating -> val j=activeWorshipIndices[i]; worship = worship.toMutableList().also { it[j] = it[j].copy(done = !it[j].done, rating = rating) }; saveWorship(prefs, worship) }, onEdit = { i, name -> val j=activeWorshipIndices[i]; worship = worship.toMutableList().also { it[j] = it[j].copy(title = name) }; saveWorship(prefs, worship) }, onDelete = { i -> val j=activeWorshipIndices[i]; worship = worship.toMutableList().also { it.removeAt(j) }; saveWorship(prefs, worship) })
                    2 -> HabitsScreen("عاداتي", "خطوة صغيرة كل يوم", visibleHabits, onAdd = { showHabit = true }, onToggle = { i, rating -> val j=activeHabitIndices[i]; habits = habits.toMutableList().also { it[j] = it[j].copy(done = !it[j].done, rating = rating) }; saveHabits(prefs, habits) }, onEdit = { i, name -> val j=activeHabitIndices[i]; habits = habits.toMutableList().also { it[j] = it[j].copy(title = name) }; saveHabits(prefs, habits) }, onDelete = { i -> val j=activeHabitIndices[i]; habits = habits.toMutableList().also { it.removeAt(j) }; saveHabits(prefs, habits) })
                    3 -> TasksScreen(tasks, onAdd = { showTask = true }, onToggle = { i -> tasks = tasks.toMutableList().also { val next = !it[i].done; it[i] = it[i].copy(done = next, completedOn = if (next) todayKey() else "") }; saveTasks(prefs, tasks) }, onDelete = { i -> tasks = tasks.toMutableList().also { it.removeAt(i) }; saveTasks(prefs, tasks) }, onEdit = { i -> editingTaskIndex = i; showTask = true })
                    4 -> DailyLogScreen(prefs, notes, onSave = { note -> notes = (notes.filterNot { it.date == note.date } + note).sortedByDescending { it.date }; saveDailyNotes(prefs, notes) })
                    5 -> MoneyScreen(entries, onAdd = { editingEntry = null; showEntry = true }, onAccounts = { showAccounts = true }, onEdit = { editingEntry = it; showEntry = true }, onDelete = { item -> entries = entries.filterNot { it.id == item.id }; saveEntries(prefs, entries) })
                    6 -> GoalsScreen(goals, onAdd = { showGoal = true }, onEdit = { i -> editingGoalIndex = i; showGoal = true }, onDelete = { i -> goals = goals.toMutableList().also { it.removeAt(i) }; saveGoals(prefs, goals) })
                    7 -> ReportsScreen(prefs, entries, tasks, notes, earnedPoints, streakDays)
                    else -> SettingsScreen(prefs, onExport = { backupExport.launch("Jundi-Ehtiyat-Backup-${todayKey()}.json") }, onImport = { backupImport.launch(arrayOf("application/json", "text/json", "*/*")) }, onCsvExport = { csvExport.launch("Jundi-Ehtiyat-Finance-${todayKey()}.csv") }, onPinChanged = { locked = false })
                }
            }
        }
        if (locked) {
            LockScreen(pinDraft, { pinDraft = it; pinError = "" }, pinError, onBiometric = {
                val activity=context as? androidx.fragment.app.FragmentActivity
                if(activity!=null) { val executor=androidx.core.content.ContextCompat.getMainExecutor(context); val prompt=androidx.biometric.BiometricPrompt(activity,executor,object:androidx.biometric.BiometricPrompt.AuthenticationCallback(){ override fun onAuthenticationSucceeded(result:androidx.biometric.BiometricPrompt.AuthenticationResult){ locked=false; pinDraft="" } }); val info=androidx.biometric.BiometricPrompt.PromptInfo.Builder().setTitle("جندي احتياط").setSubtitle("افتح التطبيق بالبصمة أو قفل الجهاز").setAllowedAuthenticators(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG or androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL).build(); prompt.authenticate(info) }
            }, onUnlock = {
                if (pinDraft.isNotBlank() && verifyPin(prefs, pinDraft)) { locked = false; pinDraft = "" } else pinError = "رقم PIN غير صحيح؛ حاول مرة أخرى أو استخدم البصمة"
            })
        }
        if (showEntry) EntryDialog(initial = editingEntry, exchangeRate = exchange, accounts = loadFinanceAccounts(prefs), onDismiss = { showEntry = false; editingEntry = null }, onSave = { item ->
            var accountList = loadFinanceAccounts(prefs)
            if (accountList.none { it.name==item.accountName && it.currency==item.currency }) { accountList = accountList + FinanceAccount(item.accountName, item.currency, 0.0); saveFinanceAccounts(prefs, accountList) }
            val linkedAccount = accountList.firstOrNull { it.name==item.accountName && it.currency==item.currency }
            val fixed = item.copy(accountId = linkedAccount?.id ?: item.accountId)
            entries = if (editingEntry == null) entries + fixed else entries.map { if (it.id == editingEntry!!.id) fixed.copy(id=it.id) else it }
            saveEntries(prefs, entries); showEntry = false; editingEntry = null
        })
        if (showHabit) HabitAddDialog(defaultCategory = if (tab == 1) "عبادة" else "عادة", onDismiss = { showHabit = false }, onSave = { value, category ->
            if (category == "عبادة") { if (worship.none { it.title.equals(value.trim(), true) }) { worship = worship + Habit(value.trim(), false); saveWorship(prefs, worship) } }
            else { if (habits.none { it.title.equals(value.trim(), true) }) { habits = habits + Habit(value.trim(), false); saveHabits(prefs, habits) } }
            showHabit = false
        })
        if (showGoal) GoalDialog(initial = editingGoalIndex?.let { goals.getOrNull(it) }, onDismiss = { showGoal = false; editingGoalIndex = null }) { goal -> goals = goals.toMutableList().also { list -> val i=editingGoalIndex; if(i==null) list.add(goal) else if(i in list.indices) list[i]=goal }; saveGoals(prefs, goals); showGoal = false; editingGoalIndex = null }
        if (showTask) TaskDialog(initial = editingTaskIndex?.let { tasks.getOrNull(it) }, onDismiss = { showTask = false; editingTaskIndex = null }) { task -> tasks = tasks.toMutableList().also { index -> val i = editingTaskIndex; if (i == null) index.add(task) else if (i in index.indices) index[i] = task }; saveTasks(prefs, tasks); showTask = false; editingTaskIndex = null }
        if (showProfile) ProfileDialog(personName, slogan, photoUri, onPickPhoto = { photoPicker.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, onSave = { name, words ->
            personName = name; slogan = words
            prefs.edit().putString("profile_name", name).putString("slogan_0", words[0]).putString("slogan_1", words[1]).putString("slogan_2", words[2]).apply()
            showProfile = false
        }, onClose = { showProfile = false })
        if (showAccounts) AccountsDialog(prefs, exchange, rateText, rateBusy, onClose = { showAccounts = false }, onManual = { exchange = it; prefs.edit().putFloat("exchange", it.toFloat()).putString("exchange_source", "يدوي").putString("exchange_date", todayKey()).apply(); rateText = "1 SAR ≈ ${"%.2f".format(it)} EGP • يدوي" }, onFetch = { rate -> exchange = rate; prefs.edit().putFloat("exchange", rate.toFloat()).putString("exchange_source", "Frankfurter / مصادر رسمية").putString("exchange_date", todayKey()).apply(); rateText = "1 SAR ≈ ${"%.2f".format(rate)} EGP • مرجعي"; rateBusy = false })
    }
}

@Composable
fun ScreenTitle(title: String, subtitle: String? = null) {
    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalAlignment = Alignment.End) {
        Text(title, color = White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        if (subtitle != null) Text(subtitle, color = Muted, fontSize = 12.sp)
    }
}

@Composable
fun Dashboard(entries: List<Entry>, habits: List<Habit>, goals: List<Goal>, income: Double, expense: Double, done: Int, rate: String, personName: String, slogan: List<String>, photoUri: String?, points: Int, streak: Int, onProfile: () -> Unit, onAdd: () -> Unit, onHabits: () -> Unit, onDailyLog: () -> Unit, onAccounts: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp), contentPadding = PaddingValues(top = 18.dp, bottom = 22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth().clickable { onProfile() }) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Settings, "الملف الشخصي", tint = Blue, modifier = Modifier.clickable { onProfile() }.size(24.dp))
                    Spacer(Modifier.weight(1f))
                    Column(horizontalAlignment = Alignment.End) {
                        Text("جندي احتياط", color = White, fontSize = 23.sp, fontWeight = FontWeight.Black)
                        Text("تحت الطلب", color = Blue, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text("أهلاً يا $personName 🫡", color = Muted, fontSize = 13.sp)
                        Text(slogan.joinToString(" • "), color = Color(0xFFE5C16B), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(12.dp))
                    ProfileAvatar(photoUri)
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) { Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) { MiniMetric("النقاط", points.toString(), Color(0xFFE5C16B), Modifier.weight(1f)); MiniMetric("سلسلة الالتزام", "$streak يوم", Green, Modifier.weight(1f)); MiniMetric("الرتبة", rankFor(points), Blue, Modifier.weight(1f)) } }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.End) {
                    Text("ملخص المهمة اليومية", color = Muted, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("${if (habits.isEmpty()) 0 else done * 100 / habits.size}%", color = Blue, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                    LinearProgressIndicator(progress = { if (habits.isEmpty()) 0f else done.toFloat() / habits.size }, modifier = Modifier.fillMaxWidth().height(8.dp), color = Green, trackColor = Bg)
                    Spacer(Modifier.height(8.dp)); Text("تم إنجاز $done من ${habits.size} بند", color = Muted, fontSize = 11.sp)
                }
            }
        }
        item { Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { StatCard("الإنجازات", "$done / ${habits.size}", Icons.Default.CheckCircle, Modifier.weight(1f)); StatCard("الأهداف", "${goals.size} أهداف", Icons.Default.Flag, Modifier.weight(1f)) } }
        item { HabitsAnalyticsCard(habits) }
        item { Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().clickable { onAccounts() }) { Row(Modifier.fillMaxWidth().padding(15.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.ChevronLeft, null, tint = Muted); Spacer(Modifier.weight(1f)); Column(horizontalAlignment = Alignment.End) { Text("العملات والحسابات", color = White, fontWeight = FontWeight.SemiBold); Text(rate, color = Muted, fontSize = 12.sp) }; Spacer(Modifier.width(10.dp)); Icon(Icons.Default.CurrencyExchange, null, tint = Blue) } } }
        item { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text("إضافة حركة", color = Blue, modifier = Modifier.clickable { onAdd() }); Spacer(Modifier.weight(1f)); Text("مركز القيادة", color = White, fontWeight = FontWeight.Bold, fontSize = 18.sp) } }
        item { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) { ActionTile("تسجيل دخل", Icons.Default.AddCircle, Modifier.weight(1f), onAdd); ActionTile("تسجيل مصروف", Icons.Default.RemoveCircle, Modifier.weight(1f), onAdd); ActionTile("العادات", Icons.Default.TaskAlt, Modifier.weight(1f), onHabits) } }
        item { Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) { Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.End) { Text("الموقف المالي المسجل", color = Muted, fontSize = 12.sp); Text(money(income - expense), color = White, fontSize = 24.sp, fontWeight = FontWeight.Bold); Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { MiniMetric("الدخل", money(income), Green, Modifier.weight(1f)); MiniMetric("المصروفات", money(expense), Color(0xFFFF718A), Modifier.weight(1f)) } } } }
        item { Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().clickable { onDailyLog() }) { Row(Modifier.fillMaxWidth().padding(15.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.CalendarMonth, null, tint = Blue); Spacer(Modifier.weight(1f)); Column(horizontalAlignment = Alignment.End) { Text("سجّل يومك", color = White, fontWeight = FontWeight.Bold); Text("راجع إنجازاتك وخطتك لليوم التالي", color = Muted, fontSize = 11.sp) } } } }
        item { Text("آخر الحركات", color = White, fontWeight = FontWeight.Bold, fontSize = 18.sp) }
        if (entries.isEmpty()) item { EmptyCard("لسه مفيش حركات مالية", "ابدأ بتسجيل أول دخل أو مصروف") }
        items(entries.takeLast(4).reversed()) { EntryRow(it) }
    }
}

@Composable fun HabitsAnalyticsCard(habits: List<Habit>) {
    val completed = habits.count { it.done }
    val percent = if (habits.isEmpty()) 0 else completed * 100 / habits.size
    val rated = habits.filter { it.rating > 0 }
    val average = if (rated.isEmpty()) 0.0 else rated.map { it.rating }.average()
    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.End) {
            Text("إحصائيات الأداء", color = White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Spacer(Modifier.height(5.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MiniMetric("متوسط التقييم", if (rated.isEmpty()) "—" else String.format(Locale.US, "%.1f/5", average), Color(0xFFE5C16B), Modifier.weight(1f))
                MiniMetric("نسبة الإنجاز", "$percent%", Green, Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            Text("مخطط إنجاز البنود", color = Muted, fontSize = 12.sp)
            habits.take(6).forEach { habit ->
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (habit.done) "مكتمل" else "متبقي", color = if (habit.done) Green else Muted, fontSize = 10.sp)
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f).height(8.dp).background(Bg, RoundedCornerShape(8.dp))) {
                        if (habit.done) Box(Modifier.fillMaxWidth().height(8.dp).background(Green, RoundedCornerShape(8.dp)))
                    }
                    Spacer(Modifier.width(8.dp)); Text(habit.title, color = White, fontSize = 11.sp)
                }
            }
            if (habits.isEmpty()) Text("أضف عباداتك وعاداتك لبدء الإحصائيات", color = Muted, fontSize = 11.sp)
        }
    }
}

@Composable fun MiniMetric(label: String, value: String, color: Color, modifier: Modifier) { Column(modifier.background(Bg, RoundedCornerShape(14.dp)).padding(12.dp), horizontalAlignment = Alignment.End) { Text(label, color = Muted, fontSize = 11.sp); Text(value, color = color, fontWeight = FontWeight.Bold, fontSize = 16.sp) } }
@Composable fun StatCard(label: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier) { Card(modifier, colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) { Column(Modifier.padding(15.dp).fillMaxWidth(), horizontalAlignment = Alignment.End) { Icon(icon, null, tint = Blue); Spacer(Modifier.height(12.dp)); Text(value, color = White, fontSize = 20.sp, fontWeight = FontWeight.Bold); Text(label, color = Muted, fontSize = 12.sp) } } }
@Composable fun ActionTile(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier, onClick: () -> Unit) { Card(modifier.clickable { onClick() }, colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(15.dp)) { Column(Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) { Icon(icon, null, tint = Blue); Spacer(Modifier.height(6.dp)); Text(label, color = White, fontSize = 11.sp) } } }

@Composable fun HabitsScreen(title: String, subtitle: String, habits: List<Habit>, onAdd: () -> Unit, onToggle: (Int, Int) -> Unit, onEdit: (Int, String) -> Unit, onDelete: (Int) -> Unit) {
    var pendingIndex by remember { mutableStateOf<Int?>(null) }
    var editIndex by remember { mutableStateOf<Int?>(null) }
    var editName by remember { mutableStateOf("") }
    var menuIndex by remember { mutableStateOf<Int?>(null) }
    var rating by remember { mutableIntStateOf(5) }
    Column(Modifier.fillMaxSize().padding(18.dp)) {
        ScreenTitle(title, subtitle)
        Button(onClick = onAdd, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Blue)) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("إضافة بند جديد") }
        Spacer(Modifier.height(14.dp))
        val done = habits.count { it.done }
        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) { Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) { Text("${if (habits.isEmpty()) 0 else done * 100 / habits.size}%", color = Blue, fontSize = 25.sp, fontWeight = FontWeight.Bold); Spacer(Modifier.weight(1f)); Column(horizontalAlignment = Alignment.End) { Text("إنجاز اليوم", color = White, fontWeight = FontWeight.Bold); Text("$done من ${habits.size} بنود", color = Muted, fontSize = 12.sp) } } }
        Spacer(Modifier.height(12.dp))
        if (habits.isEmpty()) EmptyCard("القائمة فارغة", "أضف أول بند وابدأ تسجيل التزامك")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(9.dp)) { items(habits.size) { i -> Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(15.dp), modifier = Modifier.fillMaxWidth()) { Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) { Checkbox(checked = habits[i].done, onCheckedChange = { if (habits[i].done) onToggle(i, 0) else { rating = 5; pendingIndex = i } }, colors = CheckboxDefaults.colors(checkedColor = Green)); Spacer(Modifier.weight(1f)); Column(horizontalAlignment = Alignment.End) { Text(habits[i].title, color = White); if (habits[i].done && habits[i].rating > 0) Text("تقييمك: ${habits[i].rating}/5", color = Color(0xFFE5C16B), fontSize = 10.sp) }; Spacer(Modifier.width(8.dp)); Icon(if (habits[i].done) Icons.Default.Verified else Icons.Default.RadioButtonUnchecked, null, tint = if (habits[i].done) Green else Blue); Box { IconButton(onClick = { menuIndex = i }) { Icon(Icons.Default.MoreVert, "خيارات", tint = Muted) }; DropdownMenu(expanded = menuIndex == i, onDismissRequest = { menuIndex = null }) { DropdownMenuItem(text = { Text("تعديل الاسم") }, onClick = { editIndex = i; editName = habits[i].title; menuIndex = null }); DropdownMenuItem(text = { Text("حذف البند") }, onClick = { onDelete(i); menuIndex = null }) } } } } } }
        if (editIndex != null) AlertDialog(onDismissRequest = { editIndex = null }, containerColor = Panel, title = { Text("تعديل البند", color = White) }, text = { OutlinedTextField(editName, { editName = it }, label = { Text("الاسم") }) }, confirmButton = { TextButton(onClick = { if (editName.isNotBlank()) onEdit(editIndex!!, editName.trim()); editIndex = null }) { Text("حفظ") } }, dismissButton = { TextButton(onClick = { editIndex = null }) { Text("إلغاء") } })
        if (pendingIndex != null && pendingIndex!! < habits.size) AlertDialog(onDismissRequest = { pendingIndex = null }, containerColor = Panel, title = { Text("قيّم إنجازك", color = White) }, text = { Column(horizontalAlignment = Alignment.End) { Text("إيه تقييمك لأدائك في ${habits[pendingIndex!!].title}؟", color = Muted); Text("$rating من 5", color = Blue, fontWeight = FontWeight.Bold); Slider(value = rating.toFloat(), onValueChange = { rating = it.toInt().coerceIn(1, 5) }, valueRange = 1f..5f, steps = 3) } }, confirmButton = { TextButton(onClick = { onToggle(pendingIndex!!, rating); pendingIndex = null }) { Text("تسجيل الإنجاز") } }, dismissButton = { TextButton(onClick = { pendingIndex = null }) { Text("إلغاء") } })
    }
}

@Composable fun MoneyScreen(entries: List<Entry>, onAdd: () -> Unit, onAccounts: () -> Unit, onEdit: (Entry) -> Unit, onDelete: (Entry) -> Unit) {
    val income = entries.filter { it.type == "دخل" }.sumOf { it.amount }; val expense = entries.filter { it.type == "مصروف" }.sumOf { it.amount }
    Column(Modifier.fillMaxSize().padding(18.dp)) {
        ScreenTitle("أموالي", "تابع دخلك ومصروفاتك ببساطة")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(onClick = onAdd, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Blue)) { Icon(Icons.Default.Add, null); Text("إضافة حركة") }; OutlinedButton(onClick = onAccounts, modifier = Modifier.weight(1f)) { Icon(Icons.Default.AccountBalance, null); Text("الحسابات") } }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { MiniMetric("الدخل المسجل", money(income), Green, Modifier.weight(1f)); MiniMetric("المصروفات", money(expense), Color(0xFFFF718A), Modifier.weight(1f)) }
        Spacer(Modifier.height(18.dp)); Text("سجل الحركات", color = White, fontSize = 18.sp, fontWeight = FontWeight.Bold); Spacer(Modifier.height(8.dp))
        if (entries.isEmpty()) EmptyCard("لا توجد حركات حتى الآن", "اضغط إضافة حركة لتسجيل أول عملية") else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) { items(entries.reversed()) { entry -> Card(colors=CardDefaults.cardColors(containerColor=Panel),shape=RoundedCornerShape(14.dp)) { Column(Modifier.fillMaxWidth().padding(8.dp)) { EntryRow(entry); Row(horizontalArrangement=Arrangement.End,modifier=Modifier.fillMaxWidth()) { TextButton(onClick={onDelete(entry)}) { Text("حذف الحركة",color=Color(0xFFFF718A)) }; TextButton(onClick={onEdit(entry)}) { Text("تعديل الحركة") } } } } } }
    }
}

@Composable fun TasksScreen(tasks: List<TaskItem>, onAdd: () -> Unit, onToggle: (Int) -> Unit, onDelete: (Int) -> Unit, onEdit: (Int) -> Unit) {
    Column(Modifier.fillMaxSize().padding(18.dp)) {
        ScreenTitle("مهامي", "رتّب أولوياتك وتابع التنفيذ")
        Button(onClick = onAdd, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Blue)) { Icon(Icons.Default.Add, null); Text("إضافة مهمة") }
        Spacer(Modifier.height(12.dp))
        val done = tasks.count { it.done }
        MiniMetric("المهام المكتملة", "$done / ${tasks.size}", Green, Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        if (tasks.isEmpty()) EmptyCard("لا توجد مهام", "أضف مهمة وحدد موعدها وأولويتها")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) { items(tasks.size) { i -> Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) { Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) { IconButton(onClick = { onDelete(i) }) { Icon(Icons.Default.Delete, "حذف", tint = Color(0xFFFF718A)) }; Checkbox(checked = tasks[i].done, onCheckedChange = { onToggle(i) }); Spacer(Modifier.weight(1f)); Column(horizontalAlignment = Alignment.End, modifier = Modifier.clickable { onEdit(i) }) { Text(tasks[i].title, color = if (tasks[i].done) Muted else White, fontWeight = FontWeight.SemiBold); Text("${tasks[i].due} • أولوية ${tasks[i].priority}", color = Muted, fontSize = 10.sp); if (tasks[i].done) Text("اكتملت: ${tasks[i].completedOn.ifBlank { "تاريخ غير مسجل" }}", color = Green, fontSize = 9.sp) } } } } }
    }
}

@Composable fun TaskDialog(initial: TaskItem? = null, onDismiss: () -> Unit, onSave: (TaskItem) -> Unit) {
    var title by remember { mutableStateOf(initial?.title ?: "") }; var due by remember { mutableStateOf(initial?.due ?: todayKey()) }; var priority by remember { mutableStateOf(initial?.priority ?: "متوسطة") }
    AlertDialog(onDismissRequest = onDismiss, containerColor = Panel, title = { Text(if (initial == null) "مهمة جديدة" else "تعديل المهمة", color = White) }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedTextField(title, { title = it }, label = { Text("اسم المهمة") }); OutlinedTextField(due, { due = it }, label = { Text("الموعد (YYYY-MM-DD)") }); Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) { listOf("عالية", "متوسطة", "منخفضة").forEach { FilterChip(priority == it, { priority = it }, label = { Text(it) }) } } } }, confirmButton = { TextButton(onClick = { if (title.isNotBlank()) onSave(TaskItem(title.trim(), due.trim(), priority, initial?.done ?: false, initial?.completedOn ?: "")) }) { Text("حفظ") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } })
}

@Composable fun DailyLogScreen(prefs: android.content.SharedPreferences, notes: List<DailyNote>, onSave: (DailyNote) -> Unit) {
    val today = todayKey(); val existing = notes.firstOrNull { it.date == today }
    val historicalDates = (notes.map { it.date } + prefs.all.keys.filter { it.startsWith("habit_day_") || it.startsWith("worship_day_") }.mapNotNull { key -> key.substringAfterLast('_').takeIf { it.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) } }).distinct().filterNot { it == today }.sortedDescending()
    var note by remember(today, existing) { mutableStateOf(existing?.note ?: "") }; var rating by remember(today, existing) { mutableIntStateOf(existing?.rating ?: 5) }; var tomorrow by remember(today, existing) { mutableStateOf(existing?.tomorrow ?: "") }
    LazyColumn(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { ScreenTitle("سجلي اليومي", "راجع يومك وسجّل ما تريد تحسينه") }
        item { Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) { Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(9.dp)) { Text("تاريخ اليوم: $today", color = Blue, fontWeight = FontWeight.Bold); Text("تقييم يومك: $rating / 10", color = White); Slider(value = rating.toFloat(), onValueChange = { rating = it.toInt().coerceIn(1,10) }, valueRange = 1f..10f, steps = 8); OutlinedTextField(note, { note = it }, modifier = Modifier.fillMaxWidth(), label = { Text("ملاحظات وإنجازات اليوم") }, minLines = 3); OutlinedTextField(tomorrow, { tomorrow = it }, modifier = Modifier.fillMaxWidth(), label = { Text("خطة الغد") }, minLines = 2); Button(onClick = { onSave(DailyNote(today, note, rating, tomorrow)) }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Blue)) { Text("حفظ سجل اليوم") } } } }
        item { Text("السجلات السابقة", color = White, fontWeight = FontWeight.Bold, fontSize = 18.sp) }
        if (historicalDates.isEmpty()) item { EmptyCard("لا توجد سجلات سابقة", "سيظهر هنا كل يوم تسجل فيه إنجازًا أو تحفظ سجلك اليومي") }
        items(historicalDates) { historyDate ->
            val item = notes.firstOrNull { it.date == historyDate }
            val habitData = runCatching { JSONObject(prefs.getString("habit_day_${historyDate}", "{}") ?: "{}") }.getOrElse { JSONObject() }
            val worshipData = runCatching { JSONObject(prefs.getString("worship_day_${historyDate}", "{}") ?: "{}") }.getOrElse { JSONObject() }
            val completed = (habitData.keys().asSequence().filter { habitData.optJSONObject(it)?.optBoolean("done",false)==true }.map { "عادة: $it" } + worshipData.keys().asSequence().filter { worshipData.optJSONObject(it)?.optBoolean("done",false)==true }.map { "عبادة: $it" }).toList()
            val allCount = habitData.length() + worshipData.length()
            Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) { Column(Modifier.fillMaxWidth().padding(13.dp), horizontalAlignment = Alignment.End, verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text(historyDate, color = Blue, fontWeight = FontWeight.Bold); if(item != null) Text("التقييم: ${item.rating}/10", color = White)
                Text("إنجازات العادات والعبادات: ${completed.size} من $allCount",color=Green,fontSize=11.sp)
                if(completed.isNotEmpty()) Text(completed.joinToString("، "),color=Muted,fontSize=11.sp)
                if (item?.note?.isNotBlank() == true) Text(item.note, color = Muted)
                if (item?.tomorrow?.isNotBlank() == true) Text("خطة الغد: ${item.tomorrow}", color = Muted, fontSize = 11.sp)
            } }
        }
    }
}

@Composable fun EntryRow(entry: Entry) { Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) { Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) { Text("${if (entry.type == "دخل") "+" else "−"}${"%.2f".format(entry.amount)} ${entry.currency}", color = if (entry.type == "دخل") Green else Color(0xFFFF718A), fontWeight = FontWeight.Bold); Spacer(Modifier.weight(1f)); Column(horizontalAlignment = Alignment.End) { Text(entry.title, color = White); Text("${entry.type} • ${entry.date}${if(entry.accountName.isNotBlank()) " • ${entry.accountName}" else ""}${if (entry.rateToEgp > 0) " • 1 SAR=${"%.3f".format(entry.rateToEgp)} EGP وقت التسجيل" else ""}", color = Muted, fontSize = 10.sp) } } } }

@Composable fun GoalsScreen(goals: List<Goal>, onAdd: () -> Unit, onEdit: (Int) -> Unit, onDelete: (Int) -> Unit) {
    Column(Modifier.fillMaxSize().padding(18.dp)) { ScreenTitle("أهدافي", "خلي لكل هدف خطة واضحة")
        Button(onClick = onAdd, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Blue)) { Icon(Icons.Default.Add, null); Text("إضافة هدف") }
        Spacer(Modifier.height(14.dp))
        if (goals.isEmpty()) EmptyCard("لسه مفيش أهداف", "أضف هدفك الأول وحدد المبلغ أو النتيجة اللي عايز توصل لها")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) { items(goals.size) { i -> val goal=goals[i]; val p = if (goal.target <= 0) 0f else (goal.current / goal.target).toFloat().coerceIn(0f, 1f); Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(17.dp), modifier = Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.End) { Row(verticalAlignment=Alignment.CenterVertically) { TextButton(onClick={onDelete(i)}) { Text("حذف") }; TextButton(onClick={onEdit(i)}) { Text("تعديل") }; Spacer(Modifier.weight(1f)); Text(goal.title, color = White, fontWeight = FontWeight.Bold) }; Spacer(Modifier.height(8.dp)); Text("${goal.current} / ${goal.target} ${goal.currency}", color = Muted, fontSize = 12.sp); Spacer(Modifier.height(8.dp)); LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().height(8.dp), color = Blue, trackColor = Bg); Text("${(p * 100).toInt()}%", color = Blue, fontSize = 12.sp) } } } }
    }
}

@Composable fun ReportsScreen(prefs: android.content.SharedPreferences, entries: List<Entry>, tasks: List<TaskItem>, notes: List<DailyNote>, points: Int, streak: Int) {
    var period by remember { mutableStateOf("أسبوع") }
    var customStart by remember { mutableStateOf(LocalDate.now().minusDays(6).toString()) }
    var customEnd by remember { mutableStateOf(LocalDate.now().toString()) }
    val today = LocalDate.now()
    val days = when (period) { "شهر" -> 30L; "سنة" -> 365L; "مخصص" -> 0L; else -> 7L }
    val start = if (period == "مخصص") runCatching { LocalDate.parse(customStart) }.getOrDefault(today.minusDays(6)) else today.minusDays(days - 1)
    val end = if (period == "مخصص") runCatching { LocalDate.parse(customEnd) }.getOrDefault(today) else today
    val validRange = !end.isBefore(start)
    val selectedNotes = notes.filter { runCatching { LocalDate.parse(it.date) }.getOrNull()?.let { d -> !d.isBefore(start) && !d.isAfter(end) } == true }
    val selectedTasks = tasks.filter { it.done && runCatching { LocalDate.parse(it.completedOn) }.getOrNull()?.let { d -> !d.isBefore(start) && !d.isAfter(end) } == true }
    val periodEntries = entries.filter { runCatching { LocalDate.parse(it.date) }.getOrNull()?.let { d -> !d.isBefore(start) && !d.isAfter(end) } == true }
    val sarIncome = periodEntries.filter { it.type == "دخل" && it.currency == "SAR" }.sumOf { it.amount }
    val sarExpense = periodEntries.filter { it.type == "مصروف" && it.currency == "SAR" }.sumOf { it.amount }
    val egpIncome = periodEntries.filter { it.type == "دخل" && it.currency == "EGP" }.sumOf { it.amount }
    val egpExpense = periodEntries.filter { it.type == "مصروف" && it.currency == "EGP" }.sumOf { it.amount }
    val average = if (selectedNotes.isEmpty()) 0.0 else selectedNotes.map { it.rating }.average()
    val displayDays = if (period == "مخصص" && validRange) (java.time.temporal.ChronoUnit.DAYS.between(start, end).toInt() + 1).coerceIn(1, 366) else days.toInt()
    val history = (0 until displayDays).map { offset ->
        val d = start.plusDays(offset.toLong())
        val count = listOf("habit_day_$d", "worship_day_$d").sumOf { key ->
            try { val o = JSONObject(prefs.getString(key, "{}") ?: "{}"); o.keys().asSequence().count { o.optJSONObject(it)?.optBoolean("done", false) == true } } catch (_: Exception) { 0 }
        }
        d to count
    }
    val maxCount = (history.maxOfOrNull { it.second } ?: 0).coerceAtLeast(1)
    val badges = listOf("بداية الانضباط" to (points >= 1), "عشرة إنجازات" to (points >= 10), "الجندي المثابر" to (streak >= 7), "ثلاثون يومًا" to (streak >= 30), "قائد الالتزام" to (points >= 200), "وسام تحدي 7 أيام" to prefs.getBoolean("challenge_reward_7", false), "وسام تحدي 30 يومًا" to prefs.getBoolean("challenge_reward_30", false), "وسام تحدي 90 يومًا" to prefs.getBoolean("challenge_reward_90", false))
    LazyColumn(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { ScreenTitle("تقاريري وإحصائياتي", "تابع تطور أدائك عبر الفترات") }
        item { Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf("أسبوع", "شهر", "سنة", "مخصص").forEach { FilterChip(selected = period == it, onClick = { period = it }, label = { Text(it) }) } } }
        if (period == "مخصص") item { Card(colors = CardDefaults.cardColors(containerColor = Panel)) { Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(customStart, { customStart = it }, label = { Text("من تاريخ YYYY-MM-DD") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(customEnd, { customEnd = it }, label = { Text("إلى تاريخ YYYY-MM-DD") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Text(if (validRange) "الفترة: $start إلى $end" else "تاريخ النهاية يجب أن يكون بعد البداية", color = if (validRange) Green else Color(0xFFFF718A), fontSize = 11.sp)
        } } }
        item { Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) { Column(Modifier.fillMaxWidth().padding(15.dp), horizontalAlignment = Alignment.End) {
            Text("إنجاز العادات والعبادات", color = White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("عدد البنود المكتملة يوميًا خلال الفترة", color = Muted, fontSize = 11.sp)
            history.takeLast(if (period == "أسبوع") 7 else 14).forEach { (date, count) ->
                Row(Modifier.fillMaxWidth().padding(top = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(count.toString(), color = Blue, fontSize = 11.sp, modifier = Modifier.width(24.dp))
                    Box(Modifier.weight(1f).height(9.dp).background(Bg, RoundedCornerShape(8.dp))) { if (count > 0) Box(Modifier.fillMaxWidth(count.toFloat() / maxCount).height(9.dp).background(Green, RoundedCornerShape(8.dp))) }
                    Text(date.toString().takeLast(5), color = Muted, fontSize = 10.sp, modifier = Modifier.width(48.dp), textAlign = TextAlign.End)
                }
            }
        } } }
        item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { MiniMetric("تقييم الأيام", if (selectedNotes.isEmpty()) "—" else String.format(Locale.US, "%.1f/10", average), Color(0xFFE5C16B), Modifier.weight(1f)); MiniMetric("سجلات الفترة", selectedNotes.size.toString(), Blue, Modifier.weight(1f)) } }
        item { Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) { Column(Modifier.fillMaxWidth().padding(15.dp), horizontalAlignment = Alignment.End) {
            Text("الملخص المالي", color = White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("SAR  • دخل ${money(sarIncome)}  |  مصروف ${money(sarExpense)}  |  صافي ${money(sarIncome-sarExpense)}", color = Muted, fontSize = 11.sp)
            Spacer(Modifier.height(6.dp)); Text("EGP  • دخل ${money(egpIncome)}  |  مصروف ${money(egpExpense)}  |  صافي ${money(egpIncome-egpExpense)}", color = Muted, fontSize = 11.sp)
            Text(if (period == "مخصص") "الأرقام تخص الفترة: $start إلى $end" else "الأرقام تخص الفترة المختارة فقط: آخر $days يومًا.", color = Color(0xFFE5C16B), fontSize = 10.sp)
        } } }
        item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { MiniMetric("نقاط الفترة", pointsInRange(prefs, start, end).toString(), Color(0xFFE5C16B), Modifier.weight(1f)); MiniMetric("سلسلة الالتزام", "$streak يوم", Green, Modifier.weight(1f)); MiniMetric("مهام مكتملة", selectedTasks.size.toString(), Blue, Modifier.weight(1f)) } }
        item { Text("الرتب العسكرية", color = White, fontWeight = FontWeight.Bold, fontSize = 17.sp) }
        item { Card(colors=CardDefaults.cardColors(containerColor=Panel), modifier=Modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp), verticalArrangement=Arrangement.spacedBy(6.dp), horizontalAlignment=Alignment.End) {
            Text("رتبتك الحالية: ${rankFor(points)}", color=Color(0xFFE5C16B), fontWeight=FontWeight.Bold)
            val next = nextRank(points)
            Text(if(next==null) "وصلت إلى أعلى رتبة متاحة" else "الرتبة التالية: ${next.title} • تحتاج ${next.minimumPoints-points} نقطة", color=Muted, fontSize=11.sp)
            LinearProgressIndicator(progress={rankProgress(points)}, modifier=Modifier.fillMaxWidth())
            Text("الترقية تلقائية عند بلوغ نقاط الرتبة، ولا تُضاف نقاط لمجرد عرض الرتبة.", color=Muted, fontSize=10.sp)
        } } }
        item { Text("الشارات", color = White, fontWeight = FontWeight.Bold, fontSize = 17.sp) }
        items(badges) { (name, unlocked) -> Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(13.dp), modifier = Modifier.fillMaxWidth()) { Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) { Icon(if (unlocked) Icons.Default.MilitaryTech else Icons.Default.Lock, null, tint = if (unlocked) Color(0xFFE5C16B) else Muted); Spacer(Modifier.weight(1f)); Text(name, color = if (unlocked) White else Muted) } } }
        item { Text("ملاحظة: تحليل المهام الحالي يعتمد على المهام المكتملة الموجودة الآن، وسيحتاج سجلًا تاريخيًا مستقلًا لعرض تطور المهام بدقة.", color = Muted, fontSize = 11.sp) }
    }
}

@Composable fun SettingsScreen(prefs: android.content.SharedPreferences, onExport: () -> Unit, onImport: () -> Unit, onCsvExport: () -> Unit, onPinChanged: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var askPin by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var localBackups by remember { mutableStateOf(java.io.File(context.filesDir, "automatic-backups").listFiles()?.filter { it.isFile && it.extension == "json" }?.sortedByDescending { it.lastModified() } ?: emptyList()) }
    var restoreMessage by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenTitle("الإعدادات والأمان", "حماية بياناتك وإدارة النسخ الاحتياطية")
        OutlinedButton(onClick = { advanced = true }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Tune, null); Text("مركز تطوير الإصدار 1.11") }
        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.End) {
                Text("قفل التطبيق", color = White, fontWeight = FontWeight.Bold)
                Text(if (hasPin(prefs) || prefs.getBoolean("biometric_enabled_v17",false)) "مفعل" else "غير مفعل", color = Muted, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { prefs.edit().remove("app_pin").remove("app_pin_hash").apply(); message = "تم إلغاء الرقم السري"; onPinChanged() }) { Text("إلغاء القفل") }
                    Button(onClick = { askPin = true; pin = ""; confirm = "" }, colors = ButtonDefaults.buttonColors(containerColor = Blue)) { Text("تعيين / تغيير PIN") }
                }
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.End) {
                Text("النسخ الاحتياطي والاستعادة", color = White, fontWeight = FontWeight.Bold)
                Text("احفظ نسخة من بياناتك وإعداداتك في ملف JSON، ويمكنك استعادتها لاحقًا على نفس التطبيق.", color = Muted, fontSize = 12.sp)
                Button(onClick = onExport, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Blue)) { Icon(Icons.Default.Backup, null); Text("تصدير نسخة احتياطية") }
                OutlinedButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.Restore, null); Text("استعادة نسخة احتياطية") }
                OutlinedButton(onClick = onCsvExport, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.FileDownload, null); Text("تصدير الحسابات والديون والحركات CSV لفتحها في Excel") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { localBackups = java.io.File(context.filesDir, "automatic-backups").listFiles()?.filter { it.isFile && it.extension == "json" }?.sortedByDescending { it.lastModified() } ?: emptyList() }) { Text("تحديث القائمة") }
                    Spacer(Modifier.weight(1f))
                    Text("النسخ التلقائية المحفوظة على الجهاز", color = Blue, fontWeight = FontWeight.Bold)
                }
                if (localBackups.isEmpty()) Text("لا توجد نسخ تلقائية بعد. فعّل النسخ اليومي من مركز التطوير.", color = Muted, fontSize = 11.sp)
                localBackups.forEach { file ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { runCatching { restorePreferences(prefs, file.readText(), context); (context as? MainActivity)?.recreate() }.onSuccess { restoreMessage = "تمت استعادة النسخة ${file.name}" }.onFailure { restoreMessage = "تعذر الاستعادة: ${it.message ?: "ملف غير صالح"}" } }) { Text("استعادة") }
                        Spacer(Modifier.weight(1f))
                        Text(file.name, color = White, fontSize = 10.sp)
                    }
                }
                if (restoreMessage.isNotBlank()) Text(restoreMessage, color = Green, fontSize = 11.sp)
                Text("تُحفظ آخر 7 نسخ تلقائية داخل التطبيق. الاستعادة تستبدل البيانات الحالية بعد التحقق من سلامة الملف.", color = Muted, fontSize = 10.sp)
            }
        }
        if (message.isNotBlank()) Text(message, color = Green)
        Text("تنبيه: احتفظ بملف النسخة الاحتياطية في مكان آمن. الاستعادة تستبدل البيانات المحلية الحالية بمحتوى النسخة المختارة.", color = Color(0xFFE5C16B), fontSize = 11.sp)
    }
    if (advanced) AdvancedFeaturesScreen(prefs) { advanced = false }
    if (askPin) AlertDialog(onDismissRequest = { askPin = false }, containerColor = Panel, title = { Text("تعيين رقم PIN", color = White) }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(8) }, label = { Text("رقم سري من 4 إلى 8 أرقام") }, singleLine = true)
        OutlinedTextField(confirm, { confirm = it.filter(Char::isDigit).take(8) }, label = { Text("تأكيد الرقم السري") }, singleLine = true)
        if (pin.isNotEmpty() && confirm.isNotEmpty() && pin != confirm) Text("الرقمان غير متطابقين", color = Color(0xFFFF718A), fontSize = 11.sp)
    } }, confirmButton = { TextButton(onClick = { if (pin.length in 4..8 && pin == confirm) { prefs.edit().putString("app_pin_hash", hashPin(pin)).remove("app_pin").apply(); message = "تم تفعيل قفل التطبيق"; askPin = false; onPinChanged() } }) { Text("حفظ") } }, dismissButton = { TextButton(onClick = { askPin = false }) { Text("إلغاء") } })
}

@Composable fun LockScreen(pin: String, onPin: (String) -> Unit, error: String, onBiometric: () -> Unit, onUnlock: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Bg).padding(28.dp), contentAlignment = Alignment.Center) {
        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.fillMaxWidth().padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Default.Lock, null, tint = Blue, modifier = Modifier.size(42.dp))
                Text("جندي احتياط", color = White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                Text("أدخل رقم PIN لفتح التطبيق", color = Muted)
                OutlinedTextField(pin, onPin, label = { Text("الرقم السري") }, singleLine = true)
                if (error.isNotBlank()) Text(error, color = Color(0xFFFF718A))
                Button(onClick = onUnlock, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Blue)) { Text("فتح التطبيق") }
                if(androidx.biometric.BiometricManager.from(LocalContext.current).canAuthenticate(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG or androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL)==androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS) OutlinedButton(onClick=onBiometric,modifier=Modifier.fillMaxWidth()){ Icon(Icons.Default.Fingerprint,null); Text("فتح بالبصمة") }
            }
        }
    }
}

private fun hasPin(prefs: android.content.SharedPreferences): Boolean = !prefs.getString("app_pin_hash", "").isNullOrBlank() || !prefs.getString("app_pin", "").isNullOrBlank()
private fun hashPin(pin: String): String {
    val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
    val spec = javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt, 120000, 256)
    val hash = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    spec.clearPassword()
    return android.util.Base64.encodeToString(salt, android.util.Base64.NO_WRAP) + ":" + android.util.Base64.encodeToString(hash, android.util.Base64.NO_WRAP)
}
private fun verifyPin(prefs: android.content.SharedPreferences, pin: String): Boolean {
    val stored = prefs.getString("app_pin_hash", "") ?: ""
    if (stored.isNotBlank()) return runCatching {
        val parts = stored.split(":"); require(parts.size == 2)
        val salt = android.util.Base64.decode(parts[0], android.util.Base64.DEFAULT)
        val expected = android.util.Base64.decode(parts[1], android.util.Base64.DEFAULT)
        val spec = javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt, 120000, 256)
        val actual = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        java.security.MessageDigest.isEqual(expected, actual)
    }.getOrDefault(false)
    val legacy = prefs.getString("app_pin", "") ?: ""
    if (legacy.isNotBlank() && legacy == pin) { prefs.edit().putString("app_pin_hash", hashPin(pin)).remove("app_pin").apply(); return true }
    return false
}

private fun csvCell(value: String) = "\"" + value.replace("\"", "\"\"") + "\""
private fun exportFinanceCsv(entries: List<Entry>, accounts: List<FinanceAccount>, debts: List<DebtRecord>, transfers: List<AccountTransfer>): String = buildString {
    appendLine("النوع,الاسم,المبلغ,العملة,التصنيف/النوع,التاريخ,سعر الصرف,ملاحظات")
    entries.forEach { appendLine(listOf("حركة مالية", csvCell(it.title), it.amount.toString(), it.currency, it.type, it.date, it.rateToEgp.toString(), csvCell(it.accountName)).joinToString(",")) }
    accounts.forEach { appendLine(listOf("حساب", csvCell(it.name), it.openingBalance.toString(), it.currency, "رصيد الحساب", "", "", "").joinToString(",")) }
    debts.forEach { appendLine(listOf("دين/مستحق", csvCell(it.person), it.amount.toString(), it.currency, it.kind, it.due, "", csvCell("${it.note} • مسدد ${it.paid} • متبقي ${(it.amount-it.paid).coerceAtLeast(0.0)}")).joinToString(",")) }
    transfers.forEach { appendLine(listOf("تحويل", csvCell("${it.from} → ${it.to}"), it.amount.toString(), it.currency, "تحويل داخلي", it.date, "", "لا يحتسب دخلًا أو مصروفًا").joinToString(",")) }
}

private fun exportPreferences(prefs: android.content.SharedPreferences, context: android.content.Context): String {
    val data = JSONObject()
    prefs.all.forEach { (key, value) -> when (value) {
        is String -> data.put(key, JSONObject().put("type", "string").put("value", value))
        is Boolean -> data.put(key, JSONObject().put("type", "boolean").put("value", value))
        is Int -> data.put(key, JSONObject().put("type", "int").put("value", value))
        is Long -> data.put(key, JSONObject().put("type", "long").put("value", value))
        is Float -> data.put(key, JSONObject().put("type", "float").put("value", value.toDouble()))
        is Set<*> -> data.put(key, JSONObject().put("type", "stringSet").put("value", JSONArray(value.toList())))
    } }
    val backup = JSONObject().put("format", "jundi-ehtiyat-backup").put("version", 3).put("preferences", data)
    val photoFile = java.io.File(context.filesDir, "profile-photo.jpg")
    if (photoFile.exists()) backup.put("profilePhotoBase64", android.util.Base64.encodeToString(photoFile.readBytes(), android.util.Base64.NO_WRAP))
    return backup.toString(2)
}

private fun restorePreferences(prefs: android.content.SharedPreferences, json: String, context: android.content.Context) {
    val root = JSONObject(json)
    require(root.optString("format") == "jundi-ehtiyat-backup") { "ملف النسخة غير صالح" }
    require(root.optInt("version", 0) in 1..3) { "إصدار النسخة الاحتياطية غير مدعوم" }
    val data = root.optJSONObject("preferences") ?: throw IllegalArgumentException("النسخة لا تحتوي على بيانات")
    require(data.length() > 0) { "النسخة الاحتياطية فارغة" }
    val photoBytes = root.optString("profilePhotoBase64", "").takeIf { it.isNotBlank() }?.let { encoded ->
        val decoded = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT)
        require(decoded.isNotEmpty() && decoded.size <= 12 * 1024 * 1024) { "صورة الملف الشخصي في النسخة غير صالحة أو أكبر من المسموح" }
        decoded
    }
    val validated = linkedMapOf<String, Any>()
    val keys = data.keys()
    while (keys.hasNext()) {
        val key = keys.next()
        require(key.isNotBlank() && key.length <= 200) { "اسم حقل غير صالح" }
        val item = data.optJSONObject(key) ?: throw IllegalArgumentException("بيانات غير صالحة للحقل: $key")
        val value = item.opt("value")
        when (item.optString("type")) {
            "string" -> {
                val stringValue = value?.toString() ?: ""
                when (key) {
                    "entries", "habits", "worship_habits", "goals", "tasks_v1", "daily_notes_v1", "finance_accounts_v1", "debts_v1", "debt_payments_v1", "account_transfers_v1" -> JSONArray(stringValue)
                    "habit_schedule_v17", "prayer_times_raw" -> JSONObject(stringValue)
                }
                validated[key] = stringValue
            }
            "boolean" -> { require(value is Boolean); validated[key] = value }
            "int" -> { require(value is Number); validated[key] = (value as Number).toInt() }
            "long" -> { require(value is Number); validated[key] = (value as Number).toLong() }
            "float" -> { require(value is Number); validated[key] = (value as Number).toFloat() }
            "stringSet" -> { val a = item.optJSONArray("value") ?: throw IllegalArgumentException("قائمة غير صالحة"); validated[key] = (0 until a.length()).map { a.getString(it) }.toSet() }
            else -> throw IllegalArgumentException("نوع بيانات غير مدعوم للحقل: $key")
        }
    }
    // لا يتم مسح البيانات الحالية إلا بعد نجاح التحقق الكامل من جميع الحقول.
    val editor = prefs.edit().clear()
    validated.forEach { (key, value) -> when (value) {
        is String -> editor.putString(key, value)
        is Boolean -> editor.putBoolean(key, value)
        is Int -> editor.putInt(key, value)
        is Long -> editor.putLong(key, value)
        is Float -> editor.putFloat(key, value)
        is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
    } }
    if (photoBytes != null) {
        val photoFile = java.io.File(context.filesDir, "profile-photo.jpg")
        photoFile.writeBytes(photoBytes)
        editor.putString("profile_photo", "file://${photoFile.absolutePath}")
    } else editor.remove("profile_photo")
    check(editor.commit()) { "تعذر حفظ النسخة المستعادة" }
}

@Composable fun EmptyCard(title: String, subtitle: String) { Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) { Column(Modifier.fillMaxWidth().padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) { Icon(Icons.Default.Inbox, null, tint = Muted, modifier = Modifier.size(30.dp)); Spacer(Modifier.height(8.dp)); Text(title, color = White, fontWeight = FontWeight.Bold); Text(subtitle, color = Muted, fontSize = 12.sp, textAlign = TextAlign.Center) } } }

@Composable fun ProfileAvatar(photoUri: String?) {
    val context = LocalContext.current
    val bitmap = remember(photoUri) { try { photoUri?.let { raw -> if (raw.startsWith("file://")) java.io.FileInputStream(raw.removePrefix("file://")).use { BitmapFactory.decodeStream(it) } else Uri.parse(raw).let { uri -> context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } } } } catch (_: Exception) { null } }
    if (bitmap != null) Image(bitmap.asImageBitmap(), contentDescription = "الصورة الشخصية", modifier = Modifier.size(54.dp).clip(CircleShape))
    else Box(Modifier.size(54.dp).background(Bg, CircleShape), contentAlignment = Alignment.Center) { Icon(Icons.Default.Person, null, tint = Blue, modifier = Modifier.size(30.dp)) }
}

@Composable fun ProfileDialog(name: String, words: List<String>, photoUri: String?, onPickPhoto: () -> Unit, onSave: (String, List<String>) -> Unit, onClose: () -> Unit) {
    var n by remember { mutableStateOf(name) }; var w1 by remember { mutableStateOf(words.getOrElse(0) { "الواجب" }) }; var w2 by remember { mutableStateOf(words.getOrElse(1) { "الشرف" }) }; var w3 by remember { mutableStateOf(words.getOrElse(2) { "الوطن" }) }
    AlertDialog(onDismissRequest = onClose, containerColor = Panel, title = { Text("ملف الجندي وشعاره", color = White) }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.End) {
        Text("جندي احتياط • تحت الطلب", color = Blue, fontWeight = FontWeight.Bold)
        OutlinedTextField(n, { n = it }, label = { Text("اسمك") }, singleLine = true)
        OutlinedButton(onClick = onPickPhoto, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Default.AddAPhoto, null); Spacer(Modifier.width(8.dp)); Text(if (photoUri == null) "اختيار صورة من الهاتف" else "تغيير الصورة من الهاتف") }
        Text("اختر شعارك من 3 كلمات", color = White, fontWeight = FontWeight.Bold)
        OutlinedTextField(w1, { w1 = it }, label = { Text("الكلمة الأولى") }, singleLine = true)
        OutlinedTextField(w2, { w2 = it }, label = { Text("الكلمة الثانية") }, singleLine = true)
        OutlinedTextField(w3, { w3 = it }, label = { Text("الكلمة الثالثة") }, singleLine = true)
        Text("${w1.ifBlank { "…" }} • ${w2.ifBlank { "…" }} • ${w3.ifBlank { "…" }}", color = Color(0xFFE5C16B), fontWeight = FontWeight.Bold)
    } }, confirmButton = { TextButton(onClick = { if (n.isNotBlank() && w1.isNotBlank() && w2.isNotBlank() && w3.isNotBlank()) onSave(n, listOf(w1.trim(), w2.trim(), w3.trim())) }) { Text("حفظ") } }, dismissButton = { TextButton(onClick = onClose) { Text("إغلاق") } })
}

@Composable fun HabitAddDialog(defaultCategory: String, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var value by remember { mutableStateOf("") }; var category by remember { mutableStateOf(defaultCategory) }
    AlertDialog(onDismissRequest = onDismiss, containerColor = Panel, title = { Text("إضافة بند جديد", color = White) }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value, { value = it }, label = { Text("الاسم") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(category == "عبادة", { category = "عبادة" }, label = { Text("عبادة") }); FilterChip(category == "عادة", { category = "عادة" }, label = { Text("عادة شخصية") }) }
    } }, confirmButton = { TextButton(onClick = { if (value.isNotBlank()) onSave(value.trim(), category) }) { Text("إضافة") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } })
}

@Composable fun EntryDialog(initial: Entry? = null, exchangeRate: Double, accounts: List<FinanceAccount>, onDismiss: () -> Unit, onSave: (Entry) -> Unit) {
    var title by remember { mutableStateOf(initial?.title ?: "") }; var amount by remember { mutableStateOf(initial?.amount?.toString() ?: "") }; var type by remember { mutableStateOf(initial?.type ?: "مصروف") }; var currency by remember { mutableStateOf(initial?.currency ?: "SAR") }; var date by remember { mutableStateOf(initial?.date ?: todayKey()) }; var accountName by remember { mutableStateOf(initial?.accountName ?: accounts.firstOrNull { it.currency==currency }?.name ?: accounts.firstOrNull()?.name ?: "الحساب العام") }
    AlertDialog(onDismissRequest = onDismiss, containerColor = Panel, title = { Text(if(initial==null) "إضافة حركة مالية" else "تعديل حركة مالية", color = White) }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(title, { title = it }, label = { Text("البيان") }, singleLine = true)
        OutlinedTextField(amount, { amount = it }, label = { Text("المبلغ") }, singleLine = true)
        OutlinedTextField(date, { date = it }, label = { Text("تاريخ الحركة YYYY-MM-DD") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { FilterChip(type == "مصروف", { type = "مصروف" }, label = { Text("مصروف") }); FilterChip(type == "دخل", { type = "دخل" }, label = { Text("دخل") }) }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { FilterChip(currency == "SAR", { currency = "SAR"; accountName=accounts.firstOrNull{it.currency=="SAR"}?.name?:"الحساب العام" }, label = { Text("ريال سعودي") }); FilterChip(currency == "EGP", { currency = "EGP"; accountName=accounts.firstOrNull{it.currency=="EGP"}?.name?:"الحساب العام" }, label = { Text("جنيه مصري") }) }
        Text("الحساب المرتبط", color=Blue); if(accounts.none { it.currency==currency }) FilterChip(accountName=="الحساب العام",{accountName="الحساب العام"},label={Text("الحساب العام (سيُنشأ تلقائيًا)")}); accounts.filter { it.currency==currency }.forEach { a -> FilterChip(accountName==a.name,{accountName=a.name},label={Text(a.name)}) }
    } }, confirmButton = { TextButton(onClick = { val n = amount.toDoubleOrNull(); if (title.isNotBlank() && n != null && n > 0) onSave(Entry(title, n, currency, type, date.trim(), initial?.rateToEgp ?: exchangeRate, accountName, initial?.id ?: java.util.UUID.randomUUID().toString(), accounts.firstOrNull { it.name == accountName && it.currency == currency }?.id ?: initial?.accountId.orEmpty())) }) { Text("حفظ") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("إلغاء") } })
}

@Composable fun SimpleTextDialog(title: String, hint: String, onSave: (String) -> Unit) { var value by remember { mutableStateOf("") }; AlertDialog(onDismissRequest = {}, containerColor = Panel, title = { Text(title, color = White) }, text = { OutlinedTextField(value, { value = it }, label = { Text(hint) }, singleLine = true) }, confirmButton = { TextButton(onClick = { if (value.isNotBlank()) onSave(value) }) { Text("حفظ") } }) }
@Composable fun GoalDialog(initial: Goal? = null, onDismiss: () -> Unit, onSave: (Goal) -> Unit) { var title by remember { mutableStateOf(initial?.title ?: "") }; var target by remember { mutableStateOf(initial?.target?.toString() ?: "") }; var current by remember { mutableStateOf(initial?.current?.toString() ?: "0") }; var currency by remember { mutableStateOf(initial?.currency ?: "SAR") }; AlertDialog(onDismissRequest = onDismiss, containerColor = Panel, title = { Text(if(initial==null) "هدف جديد" else "تعديل الهدف", color = White) }, text = { Column(verticalArrangement = Arrangement.spacedBy(7.dp)) { OutlinedTextField(title, { title = it }, label = { Text("اسم الهدف") }); OutlinedTextField(target, { target = it }, label = { Text("القيمة المستهدفة") }); OutlinedTextField(current, { current = it }, label = { Text("المبلغ المحقق") }); Row { FilterChip(currency == "SAR", { currency = "SAR" }, label = { Text("SAR") }); FilterChip(currency == "EGP", { currency = "EGP" }, label = { Text("EGP") }) } } }, confirmButton = { TextButton(onClick = { val t = target.toDoubleOrNull(); val c = current.toDoubleOrNull(); if (title.isNotBlank() && t != null && t > 0 && c != null) onSave(Goal(title, c, t, currency)) }) { Text("حفظ") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("إغلاق") } }) }

@Composable fun AccountsDialog(prefs: android.content.SharedPreferences, rate: Double, rateText: String, busy: Boolean, onClose: () -> Unit, onManual: (Double) -> Unit, onFetch: (Double) -> Unit) {
    var accounts by remember { mutableStateOf(loadFinanceAccounts(prefs)) }; var debts by remember { mutableStateOf(loadDebts(prefs)) }; var transfers by remember { mutableStateOf(loadTransfers(prefs)) }
    var accountName by remember { mutableStateOf("") }; var accountCurrency by remember { mutableStateOf("SAR") }; var opening by remember { mutableStateOf("0") }
    var debtPerson by remember { mutableStateOf("") }; var debtAmount by remember { mutableStateOf("") }; var debtCurrency by remember { mutableStateOf("SAR") }; var debtKind by remember { mutableStateOf("لي") }; var debtDue by remember { mutableStateOf("") }; var debtNote by remember { mutableStateOf("") }; var editingDebtId by remember { mutableStateOf<String?>(null) }
    var transferFrom by remember { mutableStateOf("") }; var transferTo by remember { mutableStateOf("") }; var transferAmount by remember { mutableStateOf("") }; var transferDate by remember { mutableStateOf(todayKey()) }; var editingTransferId by remember { mutableStateOf<String?>(null) }; var debtPayment by remember { mutableStateOf("") }; var financeMessage by remember { mutableStateOf("") }
    var editingAccountName by remember { mutableStateOf<String?>(null) }
    var value by remember { mutableStateOf("${"%.2f".format(rate)}") }; var amount by remember { mutableStateOf("100") }; var error by remember { mutableStateOf("") }; var fetching by remember { mutableStateOf(false) }; val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = onClose, containerColor = Panel, title = { Text("الحسابات والديون والعملات", color = White) }, text = { Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("الحسابات المالية", color = Blue, fontWeight = FontWeight.Bold)
        accounts.forEachIndexed { index, a ->
            val balance = accountBalance(prefs, a)
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    val hasEntries = loadEntries(prefs).any { it.accountName == a.name }
                    val hasTransfers = transfers.any { it.from == a.name || it.to == a.name }
                    if (hasEntries || hasTransfers) financeMessage = "لا يمكن حذف حساب مرتبط بحركات أو تحويلات؛ عدّل الحركات أولًا"
                    else { accounts = accounts.toMutableList().also { it.removeAt(index) }; saveFinanceAccounts(prefs, accounts); financeMessage = "تم حذف الحساب" }
                }) { Text("حذف") }
                TextButton(onClick = { editingAccountName = a.name; accountName = a.name; accountCurrency = a.currency; opening = a.openingBalance.toString() }) { Text("تعديل") }
                Spacer(Modifier.weight(1f))
                Text("${a.name} • رصيد حالي ${money(balance)} ${a.currency}", color = White)
            }
        }
        OutlinedTextField(accountName, { accountName = it }, label = { Text(if (editingAccountName == null) "اسم الحساب: نقدي / بنك / محفظة" else "تعديل اسم الحساب") }, singleLine = true)
        Row { FilterChip(accountCurrency == "SAR", { accountCurrency = "SAR" }, label = { Text("SAR") }); FilterChip(accountCurrency == "EGP", { accountCurrency = "EGP" }, label = { Text("EGP") }) }
        OutlinedTextField(opening, { opening = it }, label = { Text("الرصيد الافتتاحي") }, singleLine = true)
        Button(onClick = {
            val v = opening.toDoubleOrNull()
            val oldName = editingAccountName
            if (accountName.isNotBlank() && v != null && v >= 0 && accounts.none { it.name == accountName.trim() && it.name != oldName }) {
                if (oldName != null) {
                    val linked = loadEntries(prefs).any { it.accountName == oldName } || transfers.any { it.from == oldName || it.to == oldName }
                    if (linked && accounts.firstOrNull { it.name == oldName }?.currency != accountCurrency) {
                        financeMessage = "لا يمكن تغيير عملة حساب مرتبط بحركات؛ أنشئ حسابًا جديدًا بالعملة المطلوبة"
                    } else {
                    accounts = accounts.map { if (it.name == oldName) FinanceAccount(accountName.trim(), accountCurrency, v, it.id) else it }
                    val updatedEntries = loadEntries(prefs).map { if (it.accountName == oldName) it.copy(accountName = accountName.trim()) else it }
                    saveEntries(prefs, updatedEntries)
                    transfers = transfers.map { t -> t.copy(from = if (t.from == oldName) accountName.trim() else t.from, to = if (t.to == oldName) accountName.trim() else t.to) }
                    saveTransfers(prefs, transfers)
                    financeMessage = "تم تعديل الحساب وتحديث الحركات المرتبطة"
                    }
                } else {
                    accounts = accounts + FinanceAccount(accountName.trim(), accountCurrency, v)
                    financeMessage = "تم إضافة الحساب"
                }
                saveFinanceAccounts(prefs, accounts); accountName = ""; opening = "0"; editingAccountName = null
            } else financeMessage = "راجع اسم الحساب والرصيد وتأكد من عدم تكرار الاسم"
        }, modifier = Modifier.fillMaxWidth()) { Text(if (editingAccountName == null) "إضافة حساب" else "حفظ تعديل الحساب") }
        if (editingAccountName != null) TextButton(onClick = { editingAccountName = null; accountName = ""; opening = "0" }) { Text("إلغاء التعديل") }
        if (accounts.size >= 2) {
            Text("تحويل بين حسابين من نفس العملة", color = Blue, fontWeight = FontWeight.Bold)
            Row { accounts.forEach { a -> FilterChip(transferFrom == a.name, { transferFrom = a.name }, label = { Text("من ${a.name}") }) } }
            Row { accounts.forEach { a -> FilterChip(transferTo == a.name, { transferTo = a.name }, label = { Text("إلى ${a.name}") }) } }
            OutlinedTextField(transferAmount, { transferAmount = it }, label = { Text("مبلغ التحويل") }, singleLine = true)
            OutlinedTextField(transferDate, { transferDate = it }, label = { Text("تاريخ التحويل YYYY-MM-DD") }, singleLine = true)
            Button(onClick = {
                val v = transferAmount.toDoubleOrNull(); val from = accounts.firstOrNull { it.name == transferFrom }; val to = accounts.firstOrNull { it.name == transferTo }
                if (v != null && v > 0 && from != null && to != null && from.name != to.name && from.currency == to.currency && accountBalance(prefs, from) >= v) {
                    val oldId = editingTransferId
                    transfers = if (oldId == null) transfers + AccountTransfer(from.name, to.name, v, from.currency, transferDate.trim(), fromId=from.id, toId=to.id) else transfers.map { t -> if (t.id == oldId) t.copy(from=from.name,to=to.name,amount=v,currency=from.currency,date=transferDate.trim(),fromId=from.id,toId=to.id) else t }
                    saveTransfers(prefs, transfers)
                    transferAmount = ""; transferDate = todayKey(); editingTransferId = null; financeMessage = "تم حفظ التحويل دون احتسابه دخلًا أو مصروفًا"
                } else financeMessage = "راجع الحسابات والمبلغ والعملة والرصيد المتاح"
            }, modifier = Modifier.fillMaxWidth()) { Text(if (editingTransferId == null) "تنفيذ التحويل" else "حفظ تعديل التحويل") }
            if (editingTransferId != null) TextButton(onClick={ editingTransferId=null; transferAmount=""; transferDate=todayKey() }) { Text("إلغاء تعديل التحويل") }
            if (transfers.isNotEmpty()) {
                Text("سجل التحويلات", color = Blue, fontWeight = FontWeight.Bold)
                transfers.takeLast(20).reversed().forEach { t ->
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        TextButton(onClick={ transfers=transfers.filterNot { it.id==t.id }; saveTransfers(prefs,transfers); if(editingTransferId==t.id) editingTransferId=null }) { Text("حذف") }
                        TextButton(onClick={ editingTransferId=t.id; transferFrom=t.from; transferTo=t.to; transferAmount=t.amount.toString(); transferDate=t.date }) { Text("تعديل") }
                        Spacer(Modifier.weight(1f)); Text("${t.date} • ${t.from} ← ${t.to} • ${money(t.amount)} ${t.currency}", color=Muted, fontSize=10.sp)
                    }
                }
            }
        }
        Divider(color = Muted)
        Text("الديون والمستحقات", color = Blue, fontWeight = FontWeight.Bold)
        debts.forEachIndexed { index, d ->
            Column(verticalArrangement=Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { debts = debts.filterNot { it.id == d.id }; saveDebts(prefs, debts); saveDebtPayments(prefs, loadDebtPayments(prefs).filterNot { it.debtId == d.id }); if (editingDebtId == d.id) editingDebtId = null }) { Text("حذف") }
                    TextButton(onClick = { editingDebtId=d.id; debtPerson=d.person; debtAmount=d.amount.toString(); debtCurrency=d.currency; debtKind=d.kind; debtDue=d.due; debtNote=d.note }) { Text("تعديل") }
                    Spacer(Modifier.weight(1f)); Column(horizontalAlignment = Alignment.End) {
                        Text("${d.kind} • ${d.person} • أصل ${money(d.amount)} ${d.currency}", color = White)
                        Text("المسدد ${money(d.paid)} • المتبقي ${money((d.amount-d.paid).coerceAtLeast(0.0))} ${d.currency}", color = if (d.amount-d.paid <= 0.0001) Green else Muted, fontSize = 10.sp)
                        Text("استحقاق: ${d.due.ifBlank { "غير محدد" }} ${d.note}", color = Muted, fontSize = 10.sp)
                        loadDebtPayments(prefs).filter { it.debtId == d.id }.sortedByDescending { it.date }.take(8).forEach { payment -> Text("سداد ${money(payment.amount)} ${d.currency} • ${payment.date}", color=Green, fontSize=10.sp) }
                    }
                }
                if (d.amount-d.paid > 0.0001) Row(verticalAlignment=Alignment.CenterVertically) {
                    TextButton(onClick={ val payment=debtPayment.toDoubleOrNull(); if(payment!=null && payment>0 && payment <= (d.amount-d.paid+0.000001)){ debts=debts.toMutableList().also { it[index]=d.copy(paid=(d.paid+payment).coerceAtMost(d.amount)) }; saveDebts(prefs,debts); saveDebtPayments(prefs, loadDebtPayments(prefs) + DebtPayment(d.id,payment,todayKey())); debtPayment=""; financeMessage="تم تسجيل السداد وحفظه في سجل مستقل" } else financeMessage="أدخل مبلغًا صحيحًا لا يتجاوز المتبقي" }) { Text("تسجيل سداد") }
                    OutlinedTextField(debtPayment,{debtPayment=it},label={Text("مبلغ السداد")},singleLine=true,modifier=Modifier.weight(1f))
                }
            }
        }
        OutlinedTextField(debtPerson, { debtPerson = it }, label = { Text("اسم الشخص / الجهة") }, singleLine = true)
        OutlinedTextField(debtAmount, { debtAmount = it }, label = { Text("المبلغ") }, singleLine = true)
        Row { FilterChip(debtKind == "لي", { debtKind = "لي" }, label = { Text("مستحق لي") }); FilterChip(debtKind == "عليّ", { debtKind = "عليّ" }, label = { Text("دين عليّ") }); FilterChip(debtCurrency == "SAR", { debtCurrency = "SAR" }, label = { Text("SAR") }); FilterChip(debtCurrency == "EGP", { debtCurrency = "EGP" }, label = { Text("EGP") }) }
        OutlinedTextField(debtDue, { debtDue = it }, label = { Text("تاريخ الاستحقاق YYYY-MM-DD") }, singleLine = true)
        OutlinedTextField(debtNote, { debtNote = it }, label = { Text("ملاحظات") }, singleLine = true)
        Button(onClick = {
            val v = debtAmount.toDoubleOrNull()
            val old = debts.firstOrNull { it.id == editingDebtId }
            if (debtPerson.isNotBlank() && v != null && v > 0 && (old == null || v >= old.paid)) {
                val updated = DebtRecord(debtPerson.trim(), v, debtCurrency, debtKind, debtDue.trim(), debtNote.trim(), old?.paid ?: 0.0, old?.id ?: java.util.UUID.randomUUID().toString())
                debts = if (old == null) debts + updated else debts.map { if (it.id == old.id) updated else it }
                saveDebts(prefs, debts); debtPerson = ""; debtAmount = ""; debtDue = ""; debtNote = ""; editingDebtId=null
                financeMessage = "تم حفظ بيانات الدين مع الاحتفاظ بسجل السداد"
            } else financeMessage = "راجع البيانات؛ يجب ألا يقل أصل الدين عن المبلغ المسدد"
        }, modifier = Modifier.fillMaxWidth()) { Text(if(editingDebtId==null) "إضافة دين / مستحق" else "حفظ تعديل الدين") }
        if (editingDebtId != null) TextButton(onClick={ editingDebtId=null; debtPerson=""; debtAmount=""; debtDue=""; debtNote="" }) { Text("إلغاء تعديل الدين") }
        if (financeMessage.isNotBlank()) Text(financeMessage, color = Green)
        Divider(color = Muted)
        Text(rateText, color = Blue); Text("السعر محفوظ محليًا ويظل متاحًا دون إنترنت. المصدر المرجعي عند التحديث: Frankfurter.", color = Muted, fontSize = 11.sp)
        OutlinedTextField(value, { value = it }, label = { Text("كم جنيهًا مقابل 1 ريال؟") }, singleLine = true)
        OutlinedTextField(amount, { amount = it }, label = { Text("المبلغ بالريال للتحويل") }, singleLine = true)
        Text("الناتج: ${((amount.toDoubleOrNull() ?: 0.0) * rate).let { money(it) }} EGP", color = Green, fontWeight = FontWeight.Bold)
        if (error.isNotBlank()) Text(error, color = Color(0xFFFF718A), fontSize = 11.sp)
        OutlinedButton(onClick = { scope.launch { fetching = true; error = "جارٍ تحديث السعر..."; try { val fresh = withContext(Dispatchers.IO) { fetchSarEgpRate() }; onFetch(fresh); value = "${"%.4f".format(fresh)}"; error = "تم تحديث السعر" } catch (_: Exception) { error = "تعذر الاتصال بالمصدر. تم الاحتفاظ بآخر سعر محفوظ." }; fetching = false } }, enabled = !busy && !fetching, modifier = Modifier.fillMaxWidth()) { Text(if (busy || fetching) "جارٍ التحديث..." else "تحديث السعر من المصدر") }
    } }, confirmButton = { TextButton(onClick = { value.toDoubleOrNull()?.takeIf { it > 0 }?.let(onManual); onClose() }) { Text("حفظ السعر يدويًا") } }, dismissButton = { TextButton(onClick = onClose) { Text("إغلاق") } })
}

private fun fetchSarEgpRate(): Double {
    val connection = (URL("https://api.frankfurter.dev/v2/rate/SAR/EGP").openConnection() as HttpURLConnection)
    connection.connectTimeout = 10000; connection.readTimeout = 10000; connection.requestMethod = "GET"
    try { if (connection.responseCode !in 200..299) throw IllegalStateException("HTTP ${connection.responseCode}"); val body = connection.inputStream.bufferedReader().use { it.readText() }; val rate = JSONObject(body).getDouble("rate"); if (rate <= 0) throw IllegalStateException("Invalid rate"); return rate } finally { connection.disconnect() }
}

data class AccountTransfer(val from: String, val to: String, val amount: Double, val currency: String, val date: String, val id: String = java.util.UUID.randomUUID().toString(), val fromId: String = "", val toId: String = "")
private fun loadTransfers(p: android.content.SharedPreferences): List<AccountTransfer> = try { val a = JSONArray(p.getString("account_transfers_v1", "[]")); (0 until a.length()).map { val o=a.getJSONObject(it); AccountTransfer(o.getString("from"), o.getString("to"), o.getDouble("amount"), o.getString("currency"), o.optString("date"), o.optString("id").ifBlank { java.util.UUID.randomUUID().toString() }, o.optString("fromId", ""), o.optString("toId", "")) } } catch (_: Exception) { emptyList() }
private fun saveTransfers(p: android.content.SharedPreferences, list: List<AccountTransfer>) { val a=JSONArray(); list.forEach { a.put(JSONObject().put("from",it.from).put("to",it.to).put("amount",it.amount).put("currency",it.currency).put("date",it.date).put("id",it.id).put("fromId",it.fromId).put("toId",it.toId)) }; p.edit().putString("account_transfers_v1",a.toString()).apply() }
private fun accountBalance(p: android.content.SharedPreferences, account: FinanceAccount): Double {
    val tx = loadEntries(p).filter { (if (it.accountId.isNotBlank()) it.accountId == account.id else it.accountName == account.name) && it.currency == account.currency }
    val transactionNet = tx.sumOf { when(it.type) { "دخل", "تحويل وارد" -> it.amount; "مصروف", "تحويل صادر" -> -it.amount; else -> 0.0 } }
    val transfers = loadTransfers(p).filter { it.currency == account.currency }.sumOf { t -> when { t.fromId.isNotBlank() && t.fromId == account.id -> -t.amount; t.toId.isNotBlank() && t.toId == account.id -> t.amount; t.fromId.isBlank() && t.from == account.name -> -t.amount; t.toId.isBlank() && t.to == account.name -> t.amount; else -> 0.0 } }
    return account.openingBalance + transactionNet + transfers
}

private fun loadFinanceAccounts(p: android.content.SharedPreferences): List<FinanceAccount> = try { val a = JSONArray(p.getString("finance_accounts_v1", "[]")); (0 until a.length()).map { val o=a.getJSONObject(it); FinanceAccount(o.getString("name"), o.getString("currency"), o.optDouble("openingBalance",0.0), o.optString("id").ifBlank { java.util.UUID.randomUUID().toString() }) } } catch (_: Exception) { emptyList() }
private fun saveFinanceAccounts(p: android.content.SharedPreferences, list: List<FinanceAccount>) { val a=JSONArray(); list.forEach { a.put(JSONObject().put("name",it.name).put("currency",it.currency).put("openingBalance",it.openingBalance).put("id",it.id)) }; p.edit().putString("finance_accounts_v1",a.toString()).apply() }
private fun loadDebts(p: android.content.SharedPreferences): List<DebtRecord> = try { val a=JSONArray(p.getString("debts_v1", "[]")); (0 until a.length()).map { val o=a.getJSONObject(it); DebtRecord(o.getString("person"),o.getDouble("amount"),o.getString("currency"),o.getString("kind"),o.optString("due"),o.optString("note"),o.optDouble("paid",0.0),o.optString("id").ifBlank { java.util.UUID.randomUUID().toString() }) } } catch (_: Exception) { emptyList() }
private fun saveDebts(p: android.content.SharedPreferences, list: List<DebtRecord>) { val a=JSONArray(); list.forEach { a.put(JSONObject().put("person",it.person).put("amount",it.amount).put("currency",it.currency).put("kind",it.kind).put("due",it.due).put("note",it.note).put("paid",it.paid).put("id",it.id)) }; p.edit().putString("debts_v1",a.toString()).apply() }
private fun loadDebtPayments(p: android.content.SharedPreferences): List<DebtPayment> = runCatching { val a=JSONArray(p.getString("debt_payments_v1","[]")); (0 until a.length()).map { val o=a.getJSONObject(it); DebtPayment(o.optString("debtId"),o.optDouble("amount"),o.optString("date"),o.optString("note"),o.optString("id").ifBlank { java.util.UUID.randomUUID().toString() }) } }.getOrElse { emptyList() }
private fun saveDebtPayments(p: android.content.SharedPreferences, list: List<DebtPayment>) { val a=JSONArray(); list.forEach { a.put(JSONObject().put("debtId",it.debtId).put("amount",it.amount).put("date",it.date).put("note",it.note).put("id",it.id)) }; p.edit().putString("debt_payments_v1",a.toString()).apply() }


fun calculatePoints(p: android.content.SharedPreferences): Int {
    val daily = p.all.entries.filter { it.key.startsWith("habit_day_") || it.key.startsWith("worship_day_") }.sumOf { entry -> try { val o = JSONObject(entry.value as String); o.keys().asSequence().count { o.optJSONObject(it)?.optBoolean("done", false) == true } } catch (_: Exception) { 0 } }
    val challengeRewards = listOf(7, 30, 90).sumOf { days -> val runKeys = p.all.keys.filter { it.startsWith("challenge_reward_${days}_") && p.getBoolean(it, false) }; if (runKeys.isNotEmpty()) runKeys.size * days else if (p.getBoolean("challenge_reward_$days", false)) days else 0 }
    return daily + challengeRewards
}
private fun pointsInRange(p: android.content.SharedPreferences, start: LocalDate, end: LocalDate): Int {
    if (end.isBefore(start)) return 0
    var total = 0
    var day = start
    while (!day.isAfter(end)) {
        listOf("habit_day_$day", "worship_day_$day").forEach { key ->
            total += try { val o = JSONObject(p.getString(key, "{}") ?: "{}"); o.keys().asSequence().count { o.optJSONObject(it)?.optBoolean("done", false) == true } } catch (_: Exception) { 0 }
        }
        day = day.plusDays(1)
    }
    return total
}

private fun challengeDayQualified(p: android.content.SharedPreferences, date: LocalDate): Boolean {
    val schedules = runCatching { JSONObject(p.getString("habit_schedule_v17", "{}") ?: "{}") }.getOrElse { JSONObject() }
    val dayIndex = date.dayOfWeek.value % 7
    var active = 0
    var completed = 0
    fun countCategory(prefKey: String, prefix: String, label: String) {
        val list = runCatching { JSONArray(p.getString(prefKey, "[]") ?: "[]") }.getOrElse { JSONArray() }
        val daily = runCatching { JSONObject(p.getString("${prefix}_$date", "{}") ?: "{}") }.getOrElse { JSONObject() }
        for (i in 0 until list.length()) {
            val habit = list.optJSONObject(i) ?: continue
            val title = habit.optString("title")
            val habitId = habit.optString("id")
            val schedule = schedules.optJSONObject("$label: $habitId") ?: schedules.optJSONObject("$label: $title")
            val scheduledDays = schedule?.optString("days", "1111111") ?: "1111111"
            if (schedule?.optBoolean("paused", false) == true || scheduledDays.getOrNull(dayIndex) != '1') continue
            active++
            if ((daily.optJSONObject(habitId) ?: daily.optJSONObject(title))?.optBoolean("done", false) == true) completed++
        }
    }
    countCategory("habits", "habit_day", "عادة")
    countCategory("worship_habits", "worship_day", "عبادة")
    if (active == 0) return false
    val required = kotlin.math.ceil(active * 0.70).toInt().coerceAtLeast(1)
    return completed >= required
}

fun challengeDaysDone(p: android.content.SharedPreferences, target: Int): Int {
    val start = runCatching { LocalDate.parse(p.getString("challenge_start", todayKey()) ?: todayKey()) }.getOrNull() ?: return 0
    val elapsed = java.time.temporal.ChronoUnit.DAYS.between(start, LocalDate.now()).toInt() + 1
    if (elapsed <= 0) return 0
    return (0 until minOf(target, elapsed)).count { offset ->
        val date = start.plusDays(offset.toLong())
        challengeDayQualified(p, date)
    }
}

fun challengeCompleted(p: android.content.SharedPreferences, target: Int): Boolean {
    val start = runCatching { LocalDate.parse(p.getString("challenge_start", todayKey()) ?: todayKey()) }.getOrNull() ?: return false
    val elapsed = java.time.temporal.ChronoUnit.DAYS.between(start, LocalDate.now()).toInt() + 1
    if (elapsed < target) return false
    return (0 until target).all { offset ->
        val date = start.plusDays(offset.toLong())
        challengeDayQualified(p, date)
    }
}
private fun calculateStreak(p: android.content.SharedPreferences): Int { var count = 0; var day = LocalDate.now(); while (count < 366) { val keys = listOf("habit_day_${day}", "worship_day_${day}"); val active = keys.any { key -> try { val o = JSONObject(p.getString(key, "{}") ?: "{}"); o.keys().asSequence().any { o.optJSONObject(it)?.optBoolean("done", false) == true } } catch (_: Exception) { false } }; if (!active) break; count++; day = day.minusDays(1) }; return count }
data class MilitaryRank(val title: String, val minimumPoints: Int, val reward: String)
private val militaryRanks = listOf(
    MilitaryRank("مجند", 0, "بداية الانضباط"), MilitaryRank("جندي", 10, "شارة أولى"),
    MilitaryRank("جندي أول", 25, "شارة المثابرة"), MilitaryRank("عريف", 60, "وسام الالتزام"),
    MilitaryRank("رقيب", 120, "شارة المسؤولية"), MilitaryRank("رقيب أول", 200, "وسام التقدم"),
    MilitaryRank("مساعد", 350, "شارة القيادة"), MilitaryRank("ملازم", 500, "وسام القيادة"),
    MilitaryRank("ملازم أول", 700, "شارة التميز"), MilitaryRank("نقيب", 1000, "وسام التفوق"),
    MilitaryRank("رائد", 1500, "شارة الريادة"), MilitaryRank("مقدم", 2200, "وسام العزيمة"),
    MilitaryRank("عقيد", 3200, "شارة الاحتراف"), MilitaryRank("عميد", 4500, "وسام الانضباط"),
    MilitaryRank("لواء", 6000, "شارة النخبة"), MilitaryRank("فريق", 8000, "وسام الإنجاز"),
    MilitaryRank("فريق أول", 10000, "شارة القمة")
)
private fun rankFor(points: Int) = militaryRanks.lastOrNull { points >= it.minimumPoints }?.title ?: "مجند"
private fun nextRank(points: Int) = militaryRanks.firstOrNull { points < it.minimumPoints }
private fun rankProgress(points: Int): Float {
    val current = militaryRanks.lastOrNull { points >= it.minimumPoints } ?: militaryRanks.first()
    val next = nextRank(points) ?: return 1f
    return ((points-current.minimumPoints).toFloat()/(next.minimumPoints-current.minimumPoints)).coerceIn(0f,1f)
}

private fun visibleHabitIndices(p: android.content.SharedPreferences, list: List<Habit>, category: String): List<Int> {
    val schedules=runCatching { JSONObject(p.getString("habit_schedule_v17","{}")?:"{}") }.getOrElse { JSONObject() }
    val day=LocalDate.now().dayOfWeek.value % 7 // Sunday=0
    return list.indices.filter { i -> val o=schedules.optJSONObject("$category: ${list[i].id}") ?: schedules.optJSONObject("$category: ${list[i].title}") ?: return@filter true; !o.optBoolean("paused",false) && o.optString("days","1111111").getOrNull(day)=='1' }
}

private fun money(v: Double) = String.format(Locale.US, "%,.2f", v)
private fun loadEntries(p: android.content.SharedPreferences): List<Entry> = try { val a = JSONArray(p.getString("entries", "[]")); (0 until a.length()).map { val o = a.getJSONObject(it); Entry(o.getString("title"), o.getDouble("amount"), o.getString("currency"), o.getString("type"), o.getString("date"), o.optDouble("rateToEgp", 0.0), o.optString("accountName", ""), o.optString("id").ifBlank { java.util.UUID.randomUUID().toString() }, o.optString("accountId", "")) } } catch (_: Exception) { emptyList() }
private fun saveEntries(p: android.content.SharedPreferences, list: List<Entry>) { val a = JSONArray(); list.forEach { a.put(JSONObject().put("title", it.title).put("amount", it.amount).put("currency", it.currency).put("type", it.type).put("date", it.date).put("rateToEgp", it.rateToEgp).put("accountName", it.accountName).put("id", it.id).put("accountId", it.accountId)) }; p.edit().putString("entries", a.toString()).apply() }
private fun dayStorageKey(prefix: String) = "${prefix}_${todayKey()}"
private fun loadDailyHabitState(p: android.content.SharedPreferences, prefix: String, old: List<Habit>): List<Habit> {
    val raw = p.getString(dayStorageKey(prefix), null)
    if (raw == null) { val hasHistory = p.all.keys.any { it.startsWith("${prefix}_") }; val initial = if (hasHistory) old.map { it.copy(done = false, rating = 0) } else old; saveDailyHabitState(p, prefix, initial); return initial }
    return try { val o = JSONObject(raw); old.map { h -> val item = o.optJSONObject(h.id) ?: o.optJSONObject(h.title); if (item == null) h.copy(done = false, rating = 0) else h.copy(done = item.optBoolean("done", false), rating = item.optInt("rating", 0)) } }
    catch (_: Exception) { old.map { it.copy(done = false, rating = 0) } }
}
private fun saveDailyHabitState(p: android.content.SharedPreferences, prefix: String, list: List<Habit>) { val o = JSONObject(); list.forEach { o.put(it.id, JSONObject().put("title",it.title).put("done", it.done).put("rating", it.rating)) }; p.edit().putString(dayStorageKey(prefix), o.toString()).apply() }
fun loadHabits(p: android.content.SharedPreferences): List<Habit> = try { val a = JSONArray(p.getString("habits", "[]")); val old = (0 until a.length()).map { val o = a.getJSONObject(it); Habit(o.getString("title"), o.getBoolean("done"), o.optInt("rating", 0), o.optString("id").ifBlank { java.util.UUID.randomUUID().toString() }) }; loadDailyHabitState(p, "habit_day", old) } catch (_: Exception) { emptyList() }
private fun saveHabits(p: android.content.SharedPreferences, list: List<Habit>) { val a = JSONArray(); list.forEach { a.put(JSONObject().put("title", it.title).put("done", it.done).put("rating", it.rating).put("id",it.id)) }; p.edit().putString("habits", a.toString()).apply(); saveDailyHabitState(p, "habit_day", list) }
fun loadWorship(p: android.content.SharedPreferences): List<Habit> {
    if (!p.contains("worship_habits")) { val defaults = listOf("صلاة الفجر", "صلاة الظهر", "صلاة العصر", "صلاة المغرب", "صلاة العشاء", "أذكار الصباح", "أذكار المساء", "قراءة القرآن", "الورد اليومي").map { Habit(it, false) }; saveWorship(p, defaults); return defaults }
    return try { val a = JSONArray(p.getString("worship_habits", "[]")); val old = (0 until a.length()).map { val o = a.getJSONObject(it); Habit(o.getString("title"), o.getBoolean("done"), o.optInt("rating", 0), o.optString("id").ifBlank { java.util.UUID.randomUUID().toString() }) }; loadDailyHabitState(p, "worship_day", old) } catch (_: Exception) { emptyList() }
}
private fun saveWorship(p: android.content.SharedPreferences, list: List<Habit>) { val a = JSONArray(); list.forEach { a.put(JSONObject().put("title", it.title).put("done", it.done).put("rating", it.rating).put("id",it.id)) }; p.edit().putString("worship_habits", a.toString()).apply(); saveDailyHabitState(p, "worship_day", list) }
private fun migrateStableHabitIds(p: android.content.SharedPreferences) {
    fun migrate(prefKey: String, prefix: String) {
        val raw = p.getString(prefKey, "[]") ?: "[]"
        val arr = runCatching { JSONArray(raw) }.getOrElse { JSONArray() }
        val updated = JSONArray()
        val idsByTitle = linkedMapOf<String,String>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val id = item.optString("id").ifBlank { java.util.UUID.randomUUID().toString() }
            item.put("id", id); idsByTitle[item.optString("title")] = id; updated.put(item)
        }
        p.edit().putString(prefKey, updated.toString()).apply()
        val keys = p.all.keys.filter { it.startsWith("${prefix}_") }
        keys.forEach { key -> runCatching {
            val old = JSONObject(p.getString(key, "{}") ?: "{}")
            val migrated = JSONObject()
            old.keys().forEach { title -> val id = idsByTitle[title] ?: title; migrated.put(id, old.optJSONObject(title) ?: JSONObject()) }
            p.edit().putString(key, migrated.toString()).apply()
        } }
    }
    migrate("habits", "habit_day"); migrate("worship_habits", "worship_day")
    val schedules = runCatching { JSONObject(p.getString("habit_schedule_v17", "{}") ?: "{}") }.getOrElse { JSONObject() }
    listOf("عادة" to "habits", "عبادة" to "worship_habits").forEach { (label,key) ->
        val arr = runCatching { JSONArray(p.getString(key,"[]") ?: "[]") }.getOrElse { JSONArray() }
        for (i in 0 until arr.length()) { val h=arr.optJSONObject(i) ?: continue; val title=h.optString("title"); val id=h.optString("id"); val oldKey="$label: $title"; val newKey="$label: $id"; if (!schedules.has(newKey) && schedules.has(oldKey)) schedules.put(newKey, schedules.optJSONObject(oldKey)) }
    }
    p.edit().putString("habit_schedule_v17", schedules.toString()).apply()
}
private fun loadGoals(p: android.content.SharedPreferences): List<Goal> = try { val a = JSONArray(p.getString("goals", "[]")); (0 until a.length()).map { val o = a.getJSONObject(it); Goal(o.getString("title"), o.getDouble("current"), o.getDouble("target"), o.getString("currency")) } } catch (_: Exception) { emptyList() }
private fun saveGoals(p: android.content.SharedPreferences, list: List<Goal>) { val a = JSONArray(); list.forEach { a.put(JSONObject().put("title", it.title).put("current", it.current).put("target", it.target).put("currency", it.currency)) }; p.edit().putString("goals", a.toString()).apply() }

private fun loadTasks(p: android.content.SharedPreferences): List<TaskItem> = try { val a = JSONArray(p.getString("tasks_v1", "[]")); (0 until a.length()).map { val o = a.getJSONObject(it); TaskItem(o.getString("title"), o.optString("due", ""), o.optString("priority", "متوسطة"), o.optBoolean("done", false), o.optString("completedOn", "")) } } catch (_: Exception) { emptyList() }
private fun saveTasks(p: android.content.SharedPreferences, list: List<TaskItem>) { val a = JSONArray(); list.forEach { a.put(JSONObject().put("title", it.title).put("due", it.due).put("priority", it.priority).put("done", it.done).put("completedOn", it.completedOn)) }; p.edit().putString("tasks_v1", a.toString()).apply() }
private fun loadDailyNotes(p: android.content.SharedPreferences): List<DailyNote> = try { val a = JSONArray(p.getString("daily_notes_v1", "[]")); (0 until a.length()).map { val o = a.getJSONObject(it); DailyNote(o.getString("date"), o.optString("note", ""), o.optInt("rating", 5), o.optString("tomorrow", "")) }.sortedByDescending { it.date } } catch (_: Exception) { emptyList() }
private fun saveDailyNotes(p: android.content.SharedPreferences, list: List<DailyNote>) { val a = JSONArray(); list.forEach { a.put(JSONObject().put("date", it.date).put("note", it.note).put("rating", it.rating).put("tomorrow", it.tomorrow)) }; p.edit().putString("daily_notes_v1", a.toString()).apply() }
