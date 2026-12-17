package app.noticesync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.ui.Modifier
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.noticesync.AuthViewModel
import app.noticesync.ProfileViewModel
import app.noticesync.data.Profile

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    profile: Profile,
    viewModel: ProfileViewModel,
    authViewModel: AuthViewModel,
    onBack: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var editing by remember { mutableStateOf(false) }
    val fullName = remember { mutableStateOf(profile.fullName) }
    val username = remember { mutableStateOf(profile.username) }
    val college = remember { mutableStateOf(profile.college) }
    val courseBranch = remember { mutableStateOf(profile.courseBranch) }
    val batchYear = remember { mutableStateOf(profile.batchYear) }
    val semester = remember { mutableStateOf(profile.semester) }
    val section = remember { mutableStateOf(profile.section) }
    val labGroup = remember { mutableStateOf(profile.labGroup.orEmpty()) }
    val rollNumber = remember { mutableStateOf(profile.rollNumber.orEmpty()) }
    val erpNumber = remember { mutableStateOf(profile.erpNumber.orEmpty()) }

    /** Resets all edit fields back to the saved profile values. */
    fun resetToSaved() {
        fullName.value = profile.fullName
        username.value = profile.username
        college.value = profile.college
        courseBranch.value = profile.courseBranch
        batchYear.value = profile.batchYear
        semester.value = profile.semester
        section.value = profile.section
        labGroup.value = profile.labGroup.orEmpty()
        rollNumber.value = profile.rollNumber.orEmpty()
        erpNumber.value = profile.erpNumber.orEmpty()
    }

    val result = viewModel.result.observeAsState().value

    Column(modifier = modifier) {
        TopAppBar(
            title = { Text(text = "Profile") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    androidx.compose.material3.Icon(
                        imageVector = Icons.Default.ArrowBack,
                        contentDescription = "Back",
                    )
                }
            },
            actions = {
                TextButton(onClick = { authViewModel.logout() }) {
                    Text(text = "Sign out")
                }
            },
        )

        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(0.92f),
            ) {
                androidx.compose.foundation.layout.Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = profile.fullName,
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    Text(
                        text = "@${profile.username}",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )

                    Text(
                        text = "Academic details",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "${profile.college} • ${profile.courseBranch}",
                    )
                    Text(
                        text = "Batch ${profile.batchYear} • Semester ${profile.semester} • Section ${profile.section}",
                    )
                    profile.labGroup?.let {
                        Text(text = "Lab group: $it")
                    }

                    Text(
                        text = "Optional IDs (private)",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    profile.rollNumber?.let {
                        Text(text = "Roll number: $it")
                    } ?: Text(
                        text = "Roll number: not set",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    profile.erpNumber?.let {
                        Text(text = "ERP number: $it")
                    } ?: Text(
                        text = "ERP number: not set",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Text(
                        text = "Role: ${profile.role}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            if (!editing) {
                Button(
                    onClick = { editing = true },
                    modifier = Modifier.fillMaxWidth(0.92f),
                ) {
                    Text(text = "Edit profile")
                }
            }

            if (editing) {
                androidx.compose.foundation.layout.Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    TextField(
                        value = fullName.value,
                        onValueChange = { fullName.value = it },
                        label = { Text(text = "Full name") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextField(
                        value = username.value,
                        onValueChange = { username.value = it },
                        label = { Text(text = "@username") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextField(
                        value = college.value,
                        onValueChange = { college.value = it },
                        label = { Text(text = "College") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextField(
                        value = courseBranch.value,
                        onValueChange = { courseBranch.value = it },
                        label = { Text(text = "Course / branch") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextField(
                        value = batchYear.value.toString(),
                        onValueChange = {
                            try { batchYear.value = it.toInt() } catch (_: Exception) {}
                        },
                        label = { Text(text = "Batch year") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextField(
                        value = semester.value.toString(),
                        onValueChange = {
                            try { semester.value = it.toInt() } catch (_: Exception) {}
                        },
                        label = { Text(text = "Semester") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextField(
                        value = section.value,
                        onValueChange = { section.value = it },
                        label = { Text(text = "Section") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextField(
                        value = labGroup.value,
                        onValueChange = { labGroup.value = it },
                        label = { Text(text = "Lab group (optional, private)") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextField(
                        value = rollNumber.value,
                        onValueChange = { rollNumber.value = it },
                        label = { Text(text = "Roll number (optional, private)") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextField(
                        value = erpNumber.value,
                        onValueChange = { erpNumber.value = it },
                        label = { Text(text = "ERP number (optional, private)") },
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (result is app.noticesync.data.ProfileResult.Conflict) {
                        Text(
                            text = result.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else if (result is app.noticesync.data.ProfileResult.Error) {
                        Text(
                            text = result.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    Button(
                        onClick = {
                            viewModel.saveProfile(
                                fullName = fullName.value,
                                username = username.value,
                                college = college.value,
                                courseBranch = courseBranch.value,
                                batchYear = batchYear.value,
                                semester = semester.value,
                                section = section.value,
                                labGroup = labGroup.value.takeIf { it.isNotBlank() },
                                rollNumber = rollNumber.value.takeIf { it.isNotBlank() },
                                erpNumber = erpNumber.value.takeIf { it.isNotBlank() },
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(text = "Save changes")
                    }
                    Button(
                        onClick = {
                            resetToSaved()
                            editing = false
                        },
                        colors = ButtonDefaults.textButtonColors(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(text = "Cancel")
                    }
                }
            }
        }
    }
}
