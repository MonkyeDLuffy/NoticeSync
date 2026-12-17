package app.noticesync.ui

import android.app.DatePickerDialog
import android.text.format.DateFormat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.noticesync.NoticeDateHelper
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun DeadlineDisplay(currentIso: String?, onChange: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Text(NoticeDateHelper.formatIsoToLocal(currentIso)?.let { "Due · $it" } ?: "No deadline",
            style = MaterialTheme.typography.titleMedium)
        Row {
            GlassTextButton(onClick = { open = true }) {
                Text(if (currentIso == null) "Set deadline" else "Change")
            }
            if (currentIso != null) GlassTextButton(onClick = { onChange(null) }) { Text("Remove") }
        }
    }
    if (open) Dialog(onDismissRequest = { open = false }) {
        val context = LocalContext.current
        var selected by remember {
            mutableStateOf(Calendar.getInstance().apply {
                NoticeDateHelper.parseIsoUtc(currentIso)?.let { time = it }
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            })
        }
        fun update(change: Calendar.() -> Unit) {
            selected = (selected.clone() as Calendar).apply(change)
        }
        fun quickDay(days: Int) {
            val day = Calendar.getInstance().apply { add(Calendar.DATE, days) }
            update { set(day[Calendar.YEAR], day[Calendar.MONTH], day[Calendar.DATE]) }
        }
        var picker by remember { mutableStateOf<android.app.Dialog?>(null) }
        DisposableEffect(Unit) { onDispose { picker?.dismiss() } }
        DialogCard {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Set deadline", style = MaterialTheme.typography.headlineSmall)
                Text(NoticeDateHelper.formatLocal(selected.time).orEmpty(), color = MaterialTheme.colorScheme.primary)
                Row {
                    GlassTextButton(onClick = { quickDay(0) }) { Text("Today") }
                    GlassTextButton(onClick = { quickDay(1) }) { Text("Tomorrow") }
                }
                GlassOutline(onClick = {
                    picker = DatePickerDialog(context, { _, y, m, d -> update { set(y, m, d) } },
                        selected[Calendar.YEAR], selected[Calendar.MONTH], selected[Calendar.DATE]).also { it.show() }
                }, modifier = Modifier.fillMaxWidth()) { Text("Pick a date") }
                TimeWheel(selected[Calendar.HOUR_OF_DAY], selected[Calendar.MINUTE],
                    DateFormat.is24HourFormat(context)) { h, m ->
                    update { set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m) }
                }
                GlassButton(onClick = {
                    val utc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
                    utc.timeZone = TimeZone.getTimeZone("UTC")
                    onChange(utc.format(selected.time))
                    open = false
                }, modifier = Modifier.fillMaxWidth()) { Text("Set deadline") }
                GlassTextButton(onClick = { open = false }) { Text("Cancel") }
            }
        }
    }
}
