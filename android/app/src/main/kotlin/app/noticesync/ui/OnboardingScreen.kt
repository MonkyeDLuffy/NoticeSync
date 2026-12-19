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
import app.noticesync.data.AcademicGroup
import app.noticesync.data.GroupType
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
    var requested by remember { mutableStateOf(false) }
    var fullName by remember(profile?.id) { mutableStateOf(profile?.fullName.orEmpty()) }
    var username by remember(profile?.id) { mutableStateOf(profile?.username.orEmpty()) }
    var college by remember(profile?.id) { mutableStateOf(profile?.college.orEmpty()) }
    var courseBranch by remember(profile?.id) { mutableStateOf(profile?.courseBranch.orEmpty()) }
    var rollNumber by remember(profile?.id) { mutableStateOf(profile?.rollNumber.orEmpty()) }
    var erpNumber by remember(profile?.id) { mutableStateOf(profile?.erpNumber.orEmpty()) }
    var year by remember(profile?.id) { mutableStateOf(profile?.batchYear ?: 2024) }
    var semester by remember(profile?.id) { mutableStateOf(profile?.semester ?: 1) }
    var section by remember(profile?.id) { mutableStateOf(profile?.section.orEmpty()) }
    var sectionType by remember(profile?.id) {
        mutableStateOf(AcademicGroup.inferSectionType(profile?.section))
    }
    var groupType by remember(profile?.id) { mutableStateOf(profile?.groupType ?: GroupType.NONE) }
    var groupValue by remember(profile?.id) { mutableStateOf(profile?.groupValue.orEmpty()) }
    val legacyLabGroup = profile?.labGroup?.trim()?.takeIf { it.isNotEmpty() }
    val originalSection = profile?.section?.trim().orEmpty()
    val sectionUnchanged = section.trim() == originalSection
    // Preserve a previously saved legacy section label (e.g. "A-1") if the
    // user edits unrelated profile fields without changing the section itself.
    val legacySectionAllowed = sectionUnchanged && originalSection.isNotEmpty() &&
        AcademicGroup.normalizeValue(sectionType, section) == null
    val saving = requested && result == null
    LaunchedEffect(result) {
        if (requested && result is ProfileResult.Saved) cancel()
    }
    val sectionError = if (legacySectionAllowed) {
        null
    } else {
        AcademicGroup.sectionValidationError(sectionType, section)
    }
    val showSectionError = sectionError != null && (submitted || section.isNotBlank())
    val groupError = if (groupType != GroupType.NONE) {
        AcademicGroup.validationError(groupType, groupValue)
    } else {
        null
    }
    val showGroupError = groupError != null && (submitted || groupValue.isNotBlank())

    GlassCard {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (profile == null) "Complete your profile" else "Edit profile", style = MaterialTheme.typography.headlineSmall)
            Text("Personal details", style = MaterialTheme.typography.titleMedium)
            listOf(
                Triple("Full name", fullName) { v: String -> fullName = v },
                Triple("Username", username) { v: String -> username = v },
            ).forEach { (label, value, update) ->
                val message = when {
                    submitted && value.isBlank() -> "Enter $label"
                    label == "Username" && requested -> (result as? ProfileResult.Conflict)?.message
                    else -> null
                }
                OutlinedTextField(
                    value,
                    update,
                    label = { Text(label) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    isError = message != null,
                )
                if (message != null) Text(message, color = MaterialTheme.colorScheme.error)
            }

            Text("Academic details", style = MaterialTheme.typography.titleMedium)
            listOf(
                Triple("College", college) { v: String -> college = v },
                Triple("Course / branch", courseBranch) { v: String -> courseBranch = v },
            ).forEach { (label, value, update) ->
                val message = if (submitted && value.isBlank()) "Enter $label" else null
                OutlinedTextField(
                    value,
                    update,
                    label = { Text(label) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    isError = message != null,
                )
                if (message != null) Text(message, color = MaterialTheme.colorScheme.error)
            }
            Choice("Batch year", "$year", (2020..2030).map { "$it" }) { year = it.toInt() }
            Choice("Semester", "$semester", (1..10).map { "$it" }) { semester = it.toInt() }
            Choice(
                label = "Section format",
                value = sectionType.label,
                options = listOf(GroupType.ALPHABET.label, GroupType.NUMBER.label),
            ) { label ->
                sectionType = GroupType.entries.firstOrNull { it.label == label } ?: GroupType.ALPHABET
            }
            OutlinedTextField(
                value = section,
                onValueChange = { section = it },
                label = { Text("Section") },
                supportingText = {
                    Text(
                        when (sectionType) {
                            GroupType.NUMBER -> "Numbers only, e.g. 1, 2, 5"
                            else -> "Letters only, e.g. A, B, E"
                        },
                    )
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                isError = showSectionError,
            )
            if (showSectionError && sectionError != null) {
                Text(sectionError, color = MaterialTheme.colorScheme.error)
            }

            Choice(
                label = "Group (optional)",
                value = groupType.label,
                options = GroupType.entries.map { it.label },
            ) { label ->
                groupType = GroupType.entries.firstOrNull { it.label == label } ?: GroupType.NONE
                if (groupType == GroupType.NONE) groupValue = ""
            }
            if (groupType != GroupType.NONE) {
                OutlinedTextField(
                    value = groupValue,
                    onValueChange = { groupValue = it },
                    label = { Text("Group value") },
                    supportingText = {
                        Text(
                            when (groupType) {
                                GroupType.ALPHABET -> "Letters only, e.g. B, D, AA"
                                GroupType.NUMBER -> "Numbers only, e.g. 1, 2, 10"
                                GroupType.NONE -> ""
                            },
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    isError = showGroupError,
                )
                if (showGroupError && groupError != null) {
                    Text(groupError, color = MaterialTheme.colorScheme.error)
                }
            } else if (legacyLabGroup != null && profile?.groupType == GroupType.NONE) {
                Text(
                    "Saved legacy group: $legacyLabGroup. Choose Alphabet or Number to keep it as a typed group.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Text("Optional IDs · Private", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                rollNumber,
                { rollNumber = it },
                label = { Text("Roll number") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(
                erpNumber,
                { erpNumber = it },
                label = { Text("ERP number") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )

            if (requested) (result as? ProfileResult.Error)?.let { Text(it.message, color = MaterialTheme.colorScheme.error) }
            GlassButton(onClick = {
                submitted = true
                val requiredFilled = listOf(fullName, username, college, courseBranch, section).none { it.isBlank() }
                val normalizedSection = AcademicGroup.normalizeValue(sectionType, section)
                    ?: if (legacySectionAllowed) section.trim() else null
                if (requiredFilled && normalizedSection != null && groupError == null) {
                    requested = true
                    val normalizedGroup = if (groupType == GroupType.NONE) null else AcademicGroup.normalizeValue(groupType, groupValue)
                    val legacyToKeep = if (groupType == GroupType.NONE && profile?.groupType == GroupType.NONE) legacyLabGroup else null
                    viewModel.saveProfile(
                        fullName = fullName.trim(),
                        username = username.trim(),
                        college = college.trim(),
                        courseBranch = courseBranch.trim(),
                        batchYear = year,
                        semester = semester,
                        section = normalizedSection,
                        labGroup = legacyToKeep,
                        rollNumber = rollNumber.ifBlank { null },
                        erpNumber = erpNumber.ifBlank { null },
                        groupType = groupType,
                        groupValue = normalizedGroup,
                    )
                }
            }, enabled = !(requested && saving), modifier = Modifier.fillMaxWidth()) {
                Text(if (requested && saving) "Saving…" else if (profile == null) "Save profile" else "Save changes")
            }
            GlassTextButton(onClick = cancel) { Text(if (profile == null) "I'll do this later" else "Cancel") }
        }
    }
}
