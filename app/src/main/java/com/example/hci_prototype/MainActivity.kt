package com.example.hci_prototype // <-- ENSURE THIS MATCHES YOUR PACKAGE

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.CalendarContract
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

// --- PREMIUM BRAND COLORS ---
val NavyBg = Color(0xFF06090F)
val PurpleMain = Color(0xFF7C4DFF)
val PurpleGlow = Color(0xFFE040FB)
val CardBg = Color(0xFF131720)

// --- LOCAL NOTIFICATION SYSTEM ---
object NotificationEngine {
    private const val CHANNEL_ID = "habitflow_execution_channel"

    fun initializeChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Habit Execution Protocol", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "System alerts for HabitFlow routine execution."
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    fun dispatchConfirmation(context: Context, habitName: String, time: String, clashWarning: String) {
        val content = if (clashWarning.isNotEmpty()) "Scheduled for $time. $clashWarning" else "Execution parameters set for $time."
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Routine Forged: $habitName")
            .setContentText(content)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)

        val manager = NotificationManagerCompat.from(context)
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            manager.notify(habitName.hashCode(), builder.build())
        }
    }
}

// --- UPGRADED DATA MODEL ---
data class Habit(
    val id: String = java.util.UUID.randomUUID().toString(),
    val name: String,
    val completedDates: MutableSet<String> = mutableSetOf(),
    val time: String = "08:00",
    val durationMin: Int = 30,
    val targetDays: Int = 30,
    val calendarEventId: Long? = null
) {
    val isCompletedToday: Boolean
        get() = completedDates.contains(LocalDate.now().toString())

    val currentStreak: Int
        get() {
            var count = 0
            var date = LocalDate.now()
            if (!completedDates.contains(date.toString())) date = date.minusDays(1)
            while (completedDates.contains(date.toString())) {
                count++
                date = date.minusDays(1)
            }
            return count
        }
}

// --- PERSISTENCE LAYER ---
object HabitStorage {
    private const val PREFS_NAME = "HabitFlowPrefs"
    private const val HABITS_KEY = "saved_habits_v5"

    fun saveHabits(context: Context, habits: List<Habit>) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val csvString = habits.joinToString(";") {
            val datesStr = it.completedDates.joinToString("|")
            val eventIdStr = it.calendarEventId?.toString() ?: ""
            "${it.id},${it.name},${it.time},${it.durationMin},${it.targetDays},$datesStr,$eventIdStr"
        }
        prefs.edit().putString(HABITS_KEY, csvString).apply()
    }

    fun loadHabits(context: Context): MutableList<Habit> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val csvString = prefs.getString(HABITS_KEY, "") ?: ""
        if (csvString.isEmpty()) return mutableListOf()

        return csvString.split(";").mapNotNull { row ->
            val cols = row.split(",")
            if (cols.size == 7) {
                val dates = if (cols[5].isNotEmpty()) cols[5].split("|").toMutableSet() else mutableSetOf()
                val eventId = if (cols[6].isNotEmpty()) cols[6].toLongOrNull() else null
                Habit(id = cols[0], name = cols[1], completedDates = dates, time = cols[2], durationMin = cols[3].toIntOrNull() ?: 30, targetDays = cols[4].toIntOrNull() ?: 30, calendarEventId = eventId)
            } else null
        }.toMutableList()
    }
}

// --- CALENDAR API (FIXED: DURATION + 15 MIN REMINDER) ---
fun insertCalendarEvent(context: Context, title: String, hour: Int, minute: Int, durationMinutes: Int): Pair<Long?, String> {
    if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) != PackageManager.PERMISSION_GRANTED) return Pair(null, "")

    val resolver = context.contentResolver
    var calendarId: Long = -1

    val projection = arrayOf(CalendarContract.Calendars._ID)
    val selection = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?"
    val selectionArgs = arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString())
    val cursor = resolver.query(CalendarContract.Calendars.CONTENT_URI, projection, selection, selectionArgs, null)

    cursor?.use { if (it.moveToFirst()) calendarId = it.getLong(0) }
    if (calendarId == -1L) {
        Toast.makeText(context, "No writable calendar found.", Toast.LENGTH_LONG).show()
        return Pair(null, "")
    }

    val now = LocalDateTime.now()
    var eventTime = now.withHour(hour).withMinute(minute).withSecond(0)
    if (eventTime.isBefore(now)) eventTime = eventTime.plusDays(1)

    val startMillis = eventTime.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    // CLASH DETECTION
    var clashWarning = ""
    val endMillis = startMillis + (durationMinutes * 60 * 1000L)
    val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
    ContentUris.appendId(builder, startMillis)
    ContentUris.appendId(builder, endMillis)
    val clashCursor = resolver.query(builder.build(), arrayOf(CalendarContract.Instances.EVENT_ID), null, null, null)
    if (clashCursor != null && clashCursor.count > 0) clashWarning = "⚠️ Time clash with an existing event!"
    clashCursor?.close()

    // THE FIX: RFC2445 Duration Format instead of DTEND
    val values = ContentValues().apply {
        put(CalendarContract.Events.DTSTART, startMillis)
        put(CalendarContract.Events.DURATION, "PT${durationMinutes}M") // "PT30M" = Period Time 30 Minutes
        put(CalendarContract.Events.TITLE, "HabitFlow: $title")
        put(CalendarContract.Events.DESCRIPTION, "Protected time block.")
        put(CalendarContract.Events.CALENDAR_ID, calendarId)
        put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
        put(CalendarContract.Events.RRULE, "FREQ=DAILY")
    }

    var newEventId: Long? = null
    try {
        val uri = resolver.insert(CalendarContract.Events.CONTENT_URI, values)
        newEventId = uri?.lastPathSegment?.toLongOrNull()

        // --- NEW: INJECT THE 15-MINUTE REMINDER ALARM ---
        if (newEventId != null) {
            val reminderValues = ContentValues().apply {
                put(CalendarContract.Reminders.MINUTES, 15) // 15 minutes before DTSTART
                put(CalendarContract.Reminders.EVENT_ID, newEventId)
                put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
            }
            resolver.insert(CalendarContract.Reminders.CONTENT_URI, reminderValues)
        }

        val toastMsg = if (clashWarning.isNotEmpty()) "Event set, but overlaps existing schedule!" else "Calendar Sync & Alarms Active!"
        Toast.makeText(context, toastMsg, Toast.LENGTH_LONG).show()
    } catch (e: SecurityException) { }

    return Pair(newEventId, clashWarning)
}

fun deleteCalendarEvent(context: Context, eventId: Long) {
    if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED) {
        try {
            val deleteUri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
            val rowsDeleted = context.contentResolver.delete(deleteUri, null, null)
            if (rowsDeleted > 0) Toast.makeText(context, "Calendar Sync: Event Cleared", Toast.LENGTH_SHORT).show()
        } catch (e: SecurityException) { }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NotificationEngine.initializeChannel(this)
        setContent { MaterialTheme { MainAppScaffold() } }
    }
}

@Composable
fun MainAppScaffold() {
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }
    val myHabits = remember { mutableStateListOf<Habit>() }

    LaunchedEffect(Unit) {
        myHabits.addAll(HabitStorage.loadHabits(context))
    }

    Scaffold(
        bottomBar = {
            NavigationBar(containerColor = Color(0xFF0B0F17)) {
                NavigationBarItem(selected = selectedTab == 0, onClick = { selectedTab = 0 }, icon = { Icon(Icons.Default.Home, null) }, label = { Text("Flow") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = PurpleMain, unselectedIconColor = Color.Gray, indicatorColor = Color.Transparent))
                NavigationBarItem(selected = selectedTab == 1, onClick = { selectedTab = 1 }, icon = { Icon(Icons.Default.Add, null) }, label = { Text("Forge") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = PurpleMain, unselectedIconColor = Color.Gray, indicatorColor = Color.Transparent))
                NavigationBarItem(selected = selectedTab == 2, onClick = { selectedTab = 2 }, icon = { Icon(Icons.Default.DateRange, null) }, label = { Text("Insights") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = PurpleMain, unselectedIconColor = Color.Gray, indicatorColor = Color.Transparent))
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize().background(NavyBg)) {
            Crossfade(targetState = selectedTab, label = "tab_fade") { tab ->
                when (tab) {
                    0 -> FlowScreen(myHabits)
                    1 -> ForgeScreen(myHabits) { selectedTab = 0 }
                    2 -> InsightsScreen(myHabits)
                }
            }
        }
    }
}

// --- SCREEN 1: FLOW ---
@Composable
fun FlowScreen(habits: MutableList<Habit>) {
    val context = LocalContext.current
    val vibrator = remember { context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator }

    var expanded by remember { mutableStateOf(false) }
    var selectedIndex by remember { mutableIntStateOf(0) }
    val activeHabit = if (habits.isNotEmpty() && selectedIndex < habits.size) habits[selectedIndex] else null

    var isHolding by remember { mutableStateOf(false) }
    var rawProgress by remember { mutableStateOf(0f) }

    val animatedProgress by animateFloatAsState(
        targetValue = rawProgress,
        animationSpec = if (isHolding) tween(0) else tween(500, easing = FastOutSlowInEasing),
        label = "progress_drain"
    )

    Column(modifier = Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("HabitFlow", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
            Badge(containerColor = Color(0xFF1E88E5)) { Text("Focus Mode", color = Color.White, modifier = Modifier.padding(4.dp)) }
        }

        if (activeHabit == null) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                Icon(Icons.Default.Build, contentDescription = null, tint = Color.DarkGray, modifier = Modifier.size(64.dp))
                Spacer(modifier = Modifier.height(16.dp))
                Text("Your flow is empty.\nEnter the Forge to begin.", color = Color.Gray, fontSize = 16.sp)
            }
        } else {
            Box(modifier = Modifier.fillMaxWidth().wrapContentSize(Alignment.Center)) {
                Card(colors = CardDefaults.cardColors(containerColor = CardBg), shape = RoundedCornerShape(16.dp), modifier = Modifier.padding(top = 16.dp)) {
                    Row(modifier = Modifier.clickable { expanded = true }.padding(horizontal = 24.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(text = activeHabit.name, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.width(12.dp))
                        Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = PurpleMain)
                    }
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, modifier = Modifier.background(CardBg)) {
                    habits.forEachIndexed { index, habit ->
                        DropdownMenuItem(
                            text = { Text(text = if (habit.isCompletedToday) "✅ ${habit.name}" else habit.name, color = Color.White) },
                            onClick = { selectedIndex = index; expanded = false; rawProgress = 0f }
                        )
                    }
                }
            }

            Box(contentAlignment = Alignment.Center, modifier = Modifier.weight(1f)) {
                val pulseScale by rememberInfiniteTransition(label="").animateFloat(initialValue = 1f, targetValue = 1.08f, animationSpec = infiniteRepeatable(tween(1500), RepeatMode.Reverse), label="")

                Canvas(modifier = Modifier.size(300.dp)) {
                    val radius = size.minDimension / 2
                    val currentProgress = if (activeHabit.isCompletedToday) 1f else animatedProgress

                    if (!activeHabit.isCompletedToday) {
                        drawCircle(brush = Brush.radialGradient(listOf(PurpleGlow.copy(alpha = 0.2f + (currentProgress * 0.4f)), Color.Transparent)), radius = radius * (pulseScale + (currentProgress * 0.5f)))
                    }
                    drawCircle(color = if (activeHabit.isCompletedToday) PurpleMain else Color(0xFF221533), radius = radius * 0.55f)
                    if (!activeHabit.isCompletedToday) {
                        drawArc(color = PurpleGlow, startAngle = -90f, sweepAngle = 360f * currentProgress, useCenter = false, style = Stroke(width = 24f, cap = StrokeCap.Round))
                    }
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (activeHabit.isCompletedToday) {
                        Icon(Icons.Default.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(54.dp))
                    } else {
                        Text("STREAK", color = Color.Gray, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text("${activeHabit.currentStreak}", color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxWidth().height(70.dp).background(if (activeHabit.isCompletedToday) Color(0xFF1E3A2F) else PurpleMain, RoundedCornerShape(35.dp))
                    .pointerInput(activeHabit.isCompletedToday) {
                        if (activeHabit.isCompletedToday) return@pointerInput

                        detectTapGestures(
                            onPress = {
                                isHolding = true
                                val startTime = System.currentTimeMillis()
                                while (isHolding && rawProgress < 1f) {
                                    val elapsed = System.currentTimeMillis() - startTime
                                    rawProgress = (elapsed / 1200f).coerceIn(0f, 1f)
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && elapsed % 100 < 20) {
                                        val amp = (rawProgress * 255).toInt().coerceIn(10, 255)
                                        vibrator.vibrate(VibrationEffect.createOneShot(15, amp))
                                    }
                                    delay(16)
                                }
                                if (rawProgress >= 1f) {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                        val waveform = VibrationEffect.createWaveform(longArrayOf(0, 100, 50, 250), intArrayOf(0, 255, 0, 255), -1)
                                        vibrator.vibrate(waveform)
                                    }
                                    val index = habits.indexOf(activeHabit)
                                    if(index != -1) {
                                        activeHabit.completedDates.add(LocalDate.now().toString())
                                        habits[index] = activeHabit
                                        HabitStorage.saveHabits(context, habits)
                                    }
                                }
                                isHolding = false
                                if (!activeHabit.isCompletedToday) rawProgress = 0f
                            }
                        )
                    }
            ) {
                Text(if (activeHabit.isCompletedToday) "Flow State Reached 🔥" else "Hold to Materialize", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
        }
    }
}

// --- SCREEN 2: FORGE ---
@Composable
fun ForgeScreen(habits: MutableList<Habit>, onHabitForged: () -> Unit) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current

    var habitName by remember { mutableStateOf("") }
    var timeInput by remember { mutableStateOf("08:00") }
    var durationInput by remember { mutableStateOf("30") }
    var targetDaysInput by remember { mutableStateOf("30") }
    var syncEnabled by remember { mutableStateOf(true) }

    val executeForgeLogic = {
        val parts = timeInput.split(":")
        val hour = parts.getOrNull(0)?.toIntOrNull() ?: 8
        val minute = parts.getOrNull(1)?.toIntOrNull() ?: 0
        val duration = durationInput.toIntOrNull() ?: 30
        val target = targetDaysInput.toIntOrNull() ?: 30

        var clashWarning = ""
        var eventId: Long? = null

        if (syncEnabled && ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED) {
            val result = insertCalendarEvent(context, habitName, hour, minute, duration)
            eventId = result.first
            clashWarning = result.second
        }

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            NotificationEngine.dispatchConfirmation(context, habitName, timeInput, clashWarning)
        }

        habits.add(Habit(name = habitName, time = timeInput, durationMin = duration, targetDays = target, calendarEventId = eventId))
        HabitStorage.saveHabits(context, habits)

        onHabitForged()
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        executeForgeLogic()
    }

    Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
        Text("The Forge", color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold)
        Text("Blueprint your new routine.", color = Color.Gray, fontSize = 16.sp)
        Spacer(modifier = Modifier.height(30.dp))

        OutlinedTextField(
            value = habitName, onValueChange = { habitName = it },
            label = { Text("Task Definition") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = PurpleMain, unfocusedBorderColor = Color.DarkGray, focusedTextColor = Color.White, unfocusedTextColor = Color.White)
        )
        Spacer(modifier = Modifier.height(16.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = timeInput, onValueChange = { timeInput = it },
                label = { Text("Start (HH:MM)") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.weight(1f),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = PurpleMain, unfocusedBorderColor = Color.DarkGray, focusedTextColor = Color.White, unfocusedTextColor = Color.White)
            )
            OutlinedTextField(
                value = durationInput, onValueChange = { durationInput = it },
                label = { Text("Mins") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                modifier = Modifier.weight(1f),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = PurpleMain, unfocusedBorderColor = Color.DarkGray, focusedTextColor = Color.White, unfocusedTextColor = Color.White)
            )
            OutlinedTextField(
                value = targetDaysInput, onValueChange = { targetDaysInput = it },
                label = { Text("Target Days") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                modifier = Modifier.weight(1f),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = PurpleMain, unfocusedBorderColor = Color.DarkGray, focusedTextColor = Color.White, unfocusedTextColor = Color.White)
            )
        }
        Spacer(modifier = Modifier.height(24.dp))

        Card(colors = CardDefaults.cardColors(containerColor = CardBg), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Row(modifier = Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.DateRange, contentDescription = null, tint = PurpleMain, modifier = Modifier.size(28.dp))
                Spacer(modifier = Modifier.width(16.dp))
                Column {
                    Text("Auto-Schedule & Alarm", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("Daily block with 15min alerts", color = Color.Gray, fontSize = 12.sp)
                }
                Spacer(modifier = Modifier.weight(1f))
                Switch(checked = syncEnabled, onCheckedChange = { syncEnabled = it }, colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = PurpleMain))
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        Button(
            onClick = {
                focusManager.clearFocus()
                if (habitName.isNotBlank()) {
                    val hasCalPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
                    val hasNotifPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU

                    if (hasCalPerm && hasNotifPerm) {
                        executeForgeLogic()
                    } else {
                        permissionLauncher.launch(
                            arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR, Manifest.permission.POST_NOTIFICATIONS)
                        )
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().height(60.dp),
            colors = ButtonDefaults.buttonColors(containerColor = PurpleMain),
            shape = RoundedCornerShape(16.dp),
            enabled = habitName.isNotBlank()
        ) {
            Text("Initialize Habit", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
    }
}

// --- SCREEN 3: INSIGHTS ---
@Composable
fun InsightsScreen(habits: MutableList<Habit>) {
    val context = LocalContext.current
    var habitToDelete by remember { mutableStateOf<Habit?>(null) }
    val sortedHabits = habits.sortedByDescending { it.currentStreak }
    val today = LocalDate.now()

    if (habitToDelete != null) {
        AlertDialog(
            onDismissRequest = { habitToDelete = null },
            title = { Text("Execute Deletion?", color = Color.White, fontWeight = FontWeight.Bold) },
            text = { Text("Permanently drop '${habitToDelete?.name}' and its scheduled events?", color = Color.LightGray) },
            containerColor = CardBg,
            confirmButton = {
                TextButton(onClick = {
                    habitToDelete?.calendarEventId?.let { eventId ->
                        deleteCalendarEvent(context, eventId)
                    }

                    habits.remove(habitToDelete)
                    HabitStorage.saveHabits(context, habits)
                    habitToDelete = null
                }) { Text("Delete", color = Color(0xFFFF5252), fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { habitToDelete = null }) { Text("Cancel", color = Color.Gray) }
            }
        )
    }

    Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
        Text("Data Architecture", color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold)
        Spacer(modifier = Modifier.height(24.dp))

        if (sortedHabits.isEmpty()) {
            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Default.DateRange, contentDescription = null, tint = Color.DarkGray, modifier = Modifier.size(64.dp))
                Spacer(modifier = Modifier.height(16.dp))
                Text("Database empty. Awaiting inputs.", color = Color.Gray, fontSize = 16.sp)
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
                items(sortedHabits) { habit ->
                    Card(colors = CardDefaults.cardColors(containerColor = CardBg), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                        Column(modifier = Modifier.padding(20.dp)) {
                            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(habit.name, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                                    Text("${habit.currentStreak} / ${habit.targetDays} 🔥", color = PurpleGlow, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
                                }
                                IconButton(onClick = { habitToDelete = habit }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete Object", tint = Color.Gray)
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (row in 0 until 4) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                        for (col in 0 until 7) {
                                            val daysAgo = 27 - ((row * 7) + col)
                                            val checkDate = today.minusDays(daysAgo.toLong())
                                            val isCompleted = habit.completedDates.contains(checkDate.toString())

                                            Box(modifier = Modifier.aspectRatio(1f).weight(1f).background(
                                                color = if (isCompleted) PurpleMain else Color(0xFF1E232E),
                                                shape = RoundedCornerShape(4.dp)
                                            ))
                                        }
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(text = "Last 28 Days Activity Map", color = Color.Gray, fontSize = 10.sp)
                        }
                    }
                }
            }
        }
    }
}