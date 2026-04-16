HabitFlow
A high-performance, native Android habit-tracking application built with Jetpack Compose. habitflow focuses on reducing cognitive load through a "Focus Mode" UI and providing tactile rewards through hardware-integrated haptic feedback.

Core Architecture
Stateless Time-Series Logging
Unlike standard habit trackers that store a simple integer for streaks, habitflow utilizes a deterministic time-series data model. Each habit maintains a Set of ISO-8601 date strings.

Deterministic Validation: Streaks are calculated dynamically at runtime by counting consecutive dates backward from the current system clock.

Zero-Process Resets: By relying on chronological set-membership checks, the application requires no background cron jobs or WorkManager instances to reset daily states.

Native Ecosystem Integration
habitflow interfaces directly with the Android CalendarProvider API to ensure personal routines are represented within the user's primary temporal schedule.

Silent Event Injection: Asynchronous ContentResolver operations perform silent database inserts for recurring daily events.

Clash Detection: Queries the CalendarContract.Instances table to detect overlapping events during the "Forge" phase.

Deletion Sync: Captures and stores unique Event ID receipts, allowing the application to purge native calendar blocks when a habit is deleted.

Native Reminders: Injects CalendarContract.Reminders to utilize the OS-level alarm system for 15-minute push notifications.

Key Features
Haptic Orb Interaction: Implements a stateful PointerInput handler requiring a 1.2-second sustained press. Ramping vibrations are executed via the Vibrator API's createOneShot and createWaveform methods.

Focus Mode UI: A minimalist dashboard that isolates a single habit context to minimize "checklist anxiety" and cognitive load.

Chronological Activity Map: A 4x7 grid matrix (28-day heatmap) that parses the time-series completion set to visualize consistency and identify gaps in habit execution.

Persistence: Lightweight local I/O using SharedPreferences with custom CSV serialization for habit objects and log sets.

Tech Stack
Language: Kotlin

UI Framework: Jetpack Compose (Material 3)

Graphics: Compose Canvas (Dynamic SVG-style rendering)

Concurrencies: Kotlin Coroutines

Build System: Gradle (Kotlin DSL)

Minimum SDK: API 26 (Android 8.0)

Permissions
The application requires the following manifest declarations to interface with the Android ecosystem:

XML
<uses-permission android:name="android.permission.VIBRATE" />
<uses-permission android:name="android.permission.READ_CALENDAR" />
<uses-permission android:name="android.permission.WRITE_CALENDAR" />
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
Installation
Clone the repository.

Open the project in Android Studio (Jellyfish or later).

Ensure the minSdk is set to 26 in build.gradle.kts.

Sync Gradle and deploy to a physical device to experience full haptic waveform integration.

Usage
Forge: Define a habit, its start time, and duration. Enable "Auto-Schedule" to sync with your system calendar.

Flow: Use the Orb on the main dashboard to log your daily routine. Hold until the double-thump haptic confirms the database transaction.

Insights: Monitor long-term consistency through the activity map and track progress toward your target goals.
