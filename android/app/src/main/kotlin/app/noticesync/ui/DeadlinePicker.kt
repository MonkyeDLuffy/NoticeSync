package app.noticesync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.noticesync.NoticeDateHelper
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * A reusable date/time picker for notice deadlines.
 *
 * - Offers Today / Tomorrow / Pick a date (calendar grid), then a time selector.
 * - Shows a readable local date/time preview.
 * - Confirm converts the selected LOCAL time to ISO-8601 UTC internally; Cancel discards.
 * - Never silently guesses a time: a time must be explicitly picked.
 *
 * Entirely Compose-native: no Activity context or system dialogs required.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeadlinePicker(
    initialDeadlineIso: String?,
    onConfirm: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var open by remember { mutableStateOf(true) }
    var showCalendar by remember { mutableStateOf(false) }
    var dateTick by remember { mutableStateOf(0) }

    // Selected local date/time, always explicitly set; never guessed.
    val calendar = remember { Calendar.getInstance() }
    var hour by remember { mutableStateOf(calendar.get(Calendar.HOUR_OF_DAY)) }
    var minute by remember { mutableStateOf(calendar.get(Calendar.MINUTE)) }

    // Seed from the saved UTC value, converting into local calendar fields.
    androidx.compose.runtime.LaunchedEffect(initialDeadlineIso) {
        initialDeadlineIso?.let { iso ->
            NoticeDateHelper.parseIsoUtc(iso)?.let { date ->
                calendar.time = date
                hour = calendar.get(Calendar.HOUR_OF_DAY)
                minute = calendar.get(Calendar.MINUTE)
            }
        }
    }

    // Quick-set to today / tomorrow (keep the currently selected time).
    fun setToLocalDay(offsetDays: Int) {
        calendar.add(Calendar.DAY_OF_MONTH, offsetDays)
        dateTick++
    }

    // Apply the selected time before formatting so the preview always reflects
    // the currently selected local date/time.
    calendar.set(Calendar.HOUR_OF_DAY, hour)
    calendar.set(Calendar.MINUTE, minute)
    calendar.set(Calendar.SECOND, 0)
    calendar.set(Calendar.MILLISECOND, 0)
    val localPreview = if (dateTick >= 0) {
        NoticeDateHelper.formatLocal(calendar.time)
    } else {
        null
    }

    Dialog(
        onDismissRequest = { open = false; onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        if (!open) return@Dialog
        Surface(
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth().padding(20.dp),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Set deadline",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = "Choose a date, then a time. The deadline is stored in UTC " +
                        "but shown to you in local time.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // ---------- Date ----------
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = { setToLocalDay(0) },
                    ) {
                        Text(text = "Today")
                    }
                    TextButton(
                        onClick = { setToLocalDay(1) },
                    ) {
                        Text(text = "Tomorrow")
                    }
                    TextButton(
                        onClick = { showCalendar = true },
                    ) {
                        Text(text = "Pick a date")
                    }
                }

                if (showCalendar) {
                    CalendarPicker(
                        selected = calendar,
                        onDateSelected = { cal ->
                            calendar.time = cal.time
                            hour = cal.get(Calendar.HOUR_OF_DAY)
                            minute = cal.get(Calendar.MINUTE)
                            dateTick++
                            showCalendar = false
                        },
                        onClose = { showCalendar = false },
                    )
                }

                // ---------- Time ----------
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Time",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TimeSelector(
                        selectedHour = hour,
                        selectedMinute = minute,
                        onHourChange = { hour = it },
                        onMinuteChange = { minute = it },
                    )
                }
                // ---------- Preview ----------
                Text(
                    text = "Selected: ${localPreview ?: "not set yet"}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )

                // ---------- Actions ----------
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = { open = false; onDismiss() }) {
                        Text(text = "Cancel")
                    }
                    Button(
                        onClick = {
                            // Convert the selected LOCAL calendar to ISO-8601 UTC explicitly.
                            val isoUtc = SimpleDateFormat(
                                "yyyy-MM-dd'T'HH:mm:ss'Z'",
                                Locale.US,
                            ).apply {
                                timeZone = TimeZone.getTimeZone("UTC")
                            }.format(calendar.time)
                            open = false
                            onConfirm(isoUtc)
                        },
                        enabled = true,
                    ) {
                        Text(text = "Confirm")
                    }
                }
            }
        }
    }
}

/** A minimal Compose time selector (hour / minute) so no system dialog is needed. */
@Composable
private fun TimeSelector(
    selectedHour: Int,
    selectedMinute: Int,
    onHourChange: (Int) -> Unit,
    onMinuteChange: (Int) -> Unit,
) {
    var hour by remember { mutableStateOf(selectedHour) }
    var minute by remember { mutableStateOf(selectedMinute) }
    androidx.compose.runtime.LaunchedEffect(selectedHour) { hour = selectedHour }
    androidx.compose.runtime.LaunchedEffect(selectedMinute) { minute = selectedMinute }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { onHourChange((hour - 1).coerceIn(0, 23)) }) {
                Text(text = "-")
            }
            Text(
                text = "%02d".format(Locale.US, hour),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.width(40.dp),
            )
            TextButton(onClick = { onHourChange((hour + 1).coerceIn(0, 23)) }) {
                Text(text = "+")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { onMinuteChange((minute - 1).coerceIn(0, 59)) }) {
                Text(text = "-")
            }
            Text(
                text = "%02d".format(Locale.US, minute),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.width(40.dp),
            )
            TextButton(onClick = { onMinuteChange((minute + 1).coerceIn(0, 59)) }) {
                Text(text = "+")
            }
        }
    }
}

/** Pure Compose calendar date picker: month/year navigation + day grid, tap to select. */
@Composable
private fun CalendarPicker(
    selected: Calendar,
    onDateSelected: (Calendar) -> Unit,
    onClose: () -> Unit,
) {
    val cal = remember(selected) { Calendar.getInstance().apply { time = selected.time } }
    val monthYear = remember(cal) {
        "${cal.getDisplayName(Calendar.MONTH, Calendar.LONG, Locale.getDefault())} ${cal.get(Calendar.YEAR)}"
    }

    // Precompute the day cells: null for padding, day-of-month otherwise.
    val cells = remember(cal) {
        val first = Calendar.getInstance().apply {
            clear()
            set(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), 1)
        }
        val startOffset = (first.get(Calendar.DAY_OF_WEEK) - Calendar.MONDAY + 7) % 7
        val days = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        val total = startOffset + days
        val rows = (total + 6) / 7
        val cells = mutableListOf<Int?>()
        repeat(rows * 7) { i ->
            cells += if (i in startOffset until startOffset + days) i - startOffset + 1 else null
        }
        cells
    }
    val rows = cells.size / 7

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = monthYear,
                style = MaterialTheme.typography.bodyLarge,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { cal.add(Calendar.MONTH, -1) }) {
                    Text(text = "<")
                }
                TextButton(onClick = { cal.add(Calendar.MONTH, 1) }) {
                    Text(text = ">")
                }
            }
        }
        // Weekday header
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            listOf("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su").forEach { day ->
                Text(
                    text = day,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.width(34.dp),
                )
            }
        }
        // Day grid
        repeat(rows) { r ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                repeat(7) { c ->
                    val i = r * 7 + c
                    val d = cells[i]
                    if (d == null) {
                        Text(text = "")
                    } else {
                        val selected =
                            cal.get(Calendar.DAY_OF_MONTH) == d
                        TextButton(
                            onClick = {
                                cal.set(Calendar.DAY_OF_MONTH, d)
                                onDateSelected(cal)
                            },
                            modifier = Modifier.width(34.dp),
                        ) {
                            Text(
                                text = d.toString(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Shows a readable local deadline with Change and Remove actions. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeadlineDisplay(
    currentIso: String?,
    onChange: (String?) -> Unit,
) {
    var pickerOpen by remember { mutableStateOf(false) }
    val local = currentIso?.let { NoticeDateHelper.formatIsoToLocal(it) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (local != null) "Deadline: $local" else "Deadline: not set",
                style = MaterialTheme.typography.bodyMedium,
                color = if (local != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (currentIso != null) {
                TextButton(
                    onClick = { onChange(null) },
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(text = "Remove")
                    }
                }
            }
            Button(
                onClick = { pickerOpen = true },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(text = "Change")
                }
            }
        }
    }

    if (pickerOpen) {
        DeadlinePicker(
            initialDeadlineIso = currentIso,
            onConfirm = { newIso ->
                onChange(newIso)
                pickerOpen = false
            },
            onDismiss = { pickerOpen = false },
        )
    }
}
