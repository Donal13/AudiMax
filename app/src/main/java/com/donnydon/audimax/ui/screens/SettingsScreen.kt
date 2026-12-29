package com.donnydon.audimax.ui.screens

import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.donnydon.audimax.BuildConfig
import com.donnydon.audimax.data.db.FileEntity
import com.donnydon.audimax.data.db.FolderEntity
import com.donnydon.audimax.data.settings.ThemeMode
import com.donnydon.audimax.ui.Format
import com.donnydon.audimax.ui.LocalContainer
import com.donnydon.audimax.ui.LocalSnackbar
import com.donnydon.audimax.ui.components.ActionRow
import com.donnydon.audimax.ui.components.ChoiceRow
import com.donnydon.audimax.ui.components.ConfirmDialog
import com.donnydon.audimax.ui.components.SectionTitle
import com.donnydon.audimax.ui.components.SwitchRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

@UnstableApi
@Composable
fun SettingsScreen() {
    val container = LocalContainer.current
    val context = LocalContext.current
    val s by container.settings.settings.collectAsStateWithLifecycle()
    fun save(block: suspend com.donnydon.audimax.data.settings.SettingsRepository.() -> Unit) {
        container.scope.launch { container.settings.block() }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Settings") })
        Column(Modifier.verticalScroll(rememberScrollState())) {
            LibrarySettings()
            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            SectionTitle("Listening")
            val seconds = listOf(5, 10, 15, 20, 30, 45, 60, 90)
            ChoiceRow("Skip back", s.skipBackSec, seconds, { "$it seconds" }) { save { setSkipBack(it) } }
            ChoiceRow("Skip forward", s.skipForwardSec, seconds, { "$it seconds" }) { save { setSkipForward(it) } }
            ChoiceRow(
                "Speed for new books", s.defaultSpeed, (listOf(0.75f, 0.9f, 1f, 1.1f, 1.2f, 1.25f, 1.5f, 1.75f, 2f) + s.defaultSpeed).distinct().sorted(),
                Format::speed,
            ) { save { setDefaultSpeed(it) } }
            SwitchRow("Step back when resuming", "2 to 30 seconds, further after longer breaks", s.autoRewind) { save { setAutoRewind(it) } }
            SwitchRow("Skip silence", "Shortens long pauses", s.skipSilence) { save { setSkipSilence(it) } }
            SwitchRow("Volume boost", "For quiet recordings", s.volumeBoost) { save { setVolumeBoost(it) } }
            SwitchRow(
                "Headset buttons change chapter", "Next and previous on your headset move by chapter instead of skipping seconds",
                s.headsetChapters,
            ) { save { setHeadsetChapters(it) } }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            SectionTitle("Sleep timer")
            ChoiceRow("Usual length", s.sleepMinutes, (listOf(5, 10, 15, 20, 30, 45, 60, 90) + s.sleepMinutes).distinct().sorted(), { "$it minutes" }) {
                save { setSleepMinutes(it) }
            }
            SwitchRow("Shake to snooze", "Restarts the timer, even up to two minutes after it stopped the book", s.sleepShake) { save { setSleepShake(it) } }
            ChoiceRow("Step back when it stops", s.sleepRewindSec, listOf(0, 15, 30, 60, 120, 300), {
                if (it == 0) "Don't step back" else if (it < 60) "$it seconds" else Format.count(it / 60, "minute")
            }) { save { setSleepRewind(it) } }
            SwitchRow("Start by itself at night", "When you start listening within the hours below", s.autoSleep) { save { setAutoSleep(it) } }
            if (s.autoSleep) {
                TimeRow("From", s.autoSleepFrom) { save { setAutoSleepHours(it, s.autoSleepTo) } }
                TimeRow("Until", s.autoSleepTo) { save { setAutoSleepHours(s.autoSleepFrom, it) } }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            SectionTitle("Look")
            ChoiceRow("Theme", s.themeMode, ThemeMode.entries, {
                when (it) {
                    ThemeMode.SYSTEM -> "Same as phone"
                    ThemeMode.LIGHT -> "Light"
                    ThemeMode.DARK -> "Dark"
                }
            }) { save { setThemeMode(it) } }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SwitchRow("Colours from your wallpaper", "Instead of AudiMax's own", s.dynamicColor) { save { setDynamicColor(it) } }
            }
            ChoiceRow("Widget background", s.widgetOpacity, listOf(100, 85, 70, 50, 30, 0), {
                when (it) {
                    100 -> "Solid"
                    0 -> "Clear"
                    else -> "$it% solid"
                }
            }) { save { setWidgetOpacity(it) } }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            BackupSettings()
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionTitle("About")
            ActionRow("AudiMax ${BuildConfig.VERSION_NAME}", "No accounts, ads or tracking. AudiMax has no internet access at all.")
            ActionRow("FFmpeg", "Formats Android can't play are decoded by FFmpeg (ffmpeg.org), used under the LGPL 2.1 or later.")
        }
    }
}

@UnstableApi
@Composable
private fun LibrarySettings() {
    val container = LocalContainer.current
    val folders by remember { container.db.folders().observe() }.collectAsStateWithLifecycle(emptyList())
    val hidden by remember { container.db.books().observeHiddenCount() }.collectAsStateWithLifecycle(0)
    val unplayable by remember { container.db.files().observeUnplayableCount() }.collectAsStateWithLifecycle(0)
    val scan by container.library.scanner.state.collectAsStateWithLifecycle()
    var removing by remember { mutableStateOf<FolderEntity?>(null) }
    var showUnplayable by remember { mutableStateOf(false) }
    val pickFolder = rememberFolderPicker()
    val places by container.library.savedPlaces.collectAsStateWithLifecycle()
    val takePlaces = rememberTakePlaces()

    SectionTitle("Library folders")
    folders.forEach { f ->
        ActionRow(
            f.name, if (f.name in scan.unreachable) "Can't be read at the moment" else "",
            trailing = { IconButton({ removing = f }) { Icon(Icons.Filled.Delete, "Remove ${f.name}") } },
        )
    }
    ActionRow("Add folder", onClick = pickFolder)
    if (folders.isNotEmpty()) {
        ActionRow(
            "Look for new books", if (scan.running) (if (scan.total > 0) "Reading ${scan.done} of ${scan.total} files" else "Looking…") else "Also happens when you open the app",
            onClick = { container.library.rescan() },
        )
    }
    if (places.isNotEmpty()) {
        ActionRow(
            "Use your places from Smart AudioBook Player", "For ${Format.count(places.size, "book")} you haven't listened to here",
            onClick = takePlaces,
        )
    }
    if (unplayable > 0) {
        ActionRow("Files that couldn't be read", Format.count(unplayable, "file"), onClick = { showUnplayable = true })
    }
    if (hidden > 0) {
        ActionRow("Bring back removed books", Format.count(hidden, "book"), onClick = { container.scope.launch { container.db.books().unhideAll() } })
    }

    removing?.let { f ->
        ConfirmDialog(
            "Remove \"${f.name}\"?",
            "Its books leave your library, along with your place, bookmarks and history in them. The files stay on the phone.\n\n" +
                "To keep a copy of your progress, save a backup first.",
            "Remove", { removing = null },
        ) {
            container.nowPlaying.state.value.book?.takeIf { it.book.key.startsWith("${f.id}:") }?.let { container.player.closeBook(it.id) }
            container.scope.launch { container.library.removeFolder(f) }
        }
    }
    if (showUnplayable) UnplayableDialog { showUnplayable = false }
}

@UnstableApi
@Composable
private fun UnplayableDialog(onDismiss: () -> Unit) {
    val container = LocalContainer.current
    val files by remember { container.db.files().observeUnplayable() }.collectAsStateWithLifecycle(emptyList<FileEntity>())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Files that couldn't be read") },
        text = {
            LazyColumn {
                items(files, key = { it.uri }) { f ->
                    Column(Modifier.padding(vertical = 6.dp)) {
                        Text(f.path, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            if (f.drm) "Copy-protected, so only the shop's own app can play it" else "Damaged, or no audio in it",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Close") } },
    )
}

@Composable
private fun TimeRow(title: String, minutes: Int, onChange: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ActionRow(title, Format.timeOfDay(minutes)) { open = true }
    if (!open) return
    val state = rememberTimePickerState(minutes / 60, minutes % 60, android.text.format.DateFormat.is24HourFormat(LocalContext.current))
    AlertDialog(
        onDismissRequest = { open = false },
        text = { TimePicker(state) },
        confirmButton = {
            TextButton({
                open = false
                onChange(state.hour * 60 + state.minute)
            }) { Text("Set") }
        },
        dismissButton = { TextButton({ open = false }) { Text("Cancel") } },
    )
}

@UnstableApi
@Composable
private fun BackupSettings() {
    val container = LocalContainer.current
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it) }
        message = null
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            message = runCatching {
                val text = container.backup.export()
                withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) } }
            }.fold({ "Backup saved" }, { "The backup couldn't be saved" })
        }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            message = runCatching {
                val text = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)!!.use { String(it.readBytes()) } }
                container.backup.restore(text)
            }.fold(
                { r ->
                    "Restored ${Format.count(r.books, "book")} and ${Format.count(r.bookmarks, "bookmark")}" +
                        if (r.unmatched > 0) ". ${Format.count(r.unmatched, "book")} in the backup aren't in your library." else ""
                },
                { "That isn't an AudiMax backup" },
            )
        }
    }
    SectionTitle("Backup")
    ActionRow("Save a backup", "Your place in every book, bookmarks, shelves and edited details, in one file") {
        export.launch("AudiMax backup ${LocalDate.now()}.json")
    }
    ActionRow("Restore a backup", "Adds to what's here. Add your library folders first.") { restore.launch(arrayOf("application/json", "application/octet-stream", "text/*")) }
}
