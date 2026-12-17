package app.noticesync.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.noticesync.ProfileViewModel
import app.noticesync.data.Profile
import app.noticesync.data.ProfileResult

@Composable
fun OnboardingScreen(viewModel: ProfileViewModel, onComplete: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
        ProfileForm(null, viewModel, onComplete)
    }
}

@Composable
fun Choice(label: String, value: String, options: List<String>, select: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        GlassOutline(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text(label)
            Spacer(Modifier.weight(1f))
            Text("$value  ▾")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { item ->
                DropdownMenuItem(text = { Text(item) }, onClick = { select(item); open = false })
            }
        }
    }
}

@Composable
fun ProfileForm(profile: Profile?, viewModel: ProfileViewModel, cancel: () -> Unit) {
    val result by viewModel.result.observeAsState()
    var submitted by remember { mutableStateOf(false) }
    val values = remember {
        mutableStateListOf(profile?.fullName.orEmpty(), profile?.username.orEmpty(), profile?.college.orEmpty(),
            profile?.courseBranch.orEmpty(), profile?.labGroup.orEmpty(), profile?.rollNumber.orEmpty(),
            profile?.erpNumber.orEmpty())
    }
    var year by remember { mutableStateOf(profile?.batchYear ?: 2024) }
    var semester by remember { mutableStateOf(profile?.semester ?: 1) }
    var section by remember { mutableStateOf(profile?.section ?: "A") }
    val saving = submitted && result == null && values.take(4).none { it.isBlank() }
    var requested by remember { mutableStateOf(false) }
    LaunchedEffect(result) {
        if (requested && result is ProfileResult.Saved) cancel()
    }
    GlassCard {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (profile == null) "Complete your profile" else "Edit profile", style = MaterialTheme.typography.headlineSmall)
            listOf("Full name", "Username", "College", "Course / branch", "Lab group (optional)",
                "Roll number", "ERP number").forEachIndexed { i, label ->
                when (i) {
                    0 -> Text("Personal details", style = MaterialTheme.typography.titleMedium)
                    2 -> Text("Academic details", style = MaterialTheme.typography.titleMedium)
                    4 -> {
                        Choice("Batch year", "$year", (2020..2030).map { "$it" }) { year = it.toInt() }
                        Choice("Semester", "$semester", (1..10).map { "$it" }) { semester = it.toInt() }
                        Choice("Section", section, listOf("A","B","C","D")) { section = it }
                    }
                    5 -> Text("Optional IDs · Private", style = MaterialTheme.typography.titleMedium)
                }
                val message = when {
                    submitted && i < 4 && values[i].isBlank() -> "Enter $label"
                    requested && i == 1 -> (result as? ProfileResult.Conflict)?.message
                    else -> null
                }
                OutlinedTextField(values[i], { values[i] = it }, label = { Text(label) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, isError = message != null)
                if (message != null) Text(message, color = MaterialTheme.colorScheme.error)
            }
            if (requested) (result as? ProfileResult.Error)?.let { Text(it.message, color = MaterialTheme.colorScheme.error) }
            GlassButton(onClick = {
                submitted = true
                if (values.take(4).none { it.isBlank() }) {
                    requested = true
                    viewModel.saveProfile(values[0].trim(), values[1].trim(), values[2].trim(), values[3].trim(),
                        year, semester, section, values[4].ifBlank { null }, values[5].ifBlank { null }, values[6].ifBlank { null })
                }
            }, enabled = !(requested && saving), modifier = Modifier.fillMaxWidth()) {
                Text(if (requested && saving) "Saving…" else if (profile == null) "Save profile" else "Save changes")
            }
            GlassTextButton(onClick = cancel) { Text(if (profile == null) "I'll do this later" else "Cancel") }
        }
    }
}
