package app.noticesync.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.noticesync.ProfileViewModel

@Composable
fun OnboardingScreen(
    viewModel: ProfileViewModel,
    onComplete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val fullName = remember { mutableStateOf("") }
    val username = remember { mutableStateOf("") }
    val college = remember { mutableStateOf("") }
    val courseBranch = remember { mutableStateOf("") }
    var batchYear by remember { mutableStateOf(2024) }
    var semester by remember { mutableStateOf(1) }
    var section by remember { mutableStateOf("A") }
    var batchYearExpanded by remember { mutableStateOf(false) }
    var semesterExpanded by remember { mutableStateOf(false) }
    var sectionExpanded by remember { mutableStateOf(false) }
    val labGroup = remember { mutableStateOf("") }
    val rollNumber = remember { mutableStateOf("") }
    val erpNumber = remember { mutableStateOf("") }
    val error = viewModel.result.observeAsState().value

    val years = (2020..2030).toList()
    val semesters = (1..10).toList()
    val sections = listOf("A", "B", "C", "D")

    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(0.92f).padding(8.dp),
        ) {
            androidx.compose.foundation.layout.Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "Complete your profile",
                    style = MaterialTheme.typography.headlineMedium,
                )

                Text(
                    text = "Personal details",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )

                TextField(
                    value = fullName.value,
                    onValueChange = { fullName.value = it },
                    label = { Text(text = "Full name") },
                    modifier = Modifier.fillMaxWidth(),
                )
                TextField(
                    value = username.value,
                    onValueChange = { username.value = it },
                    label = { Text(text = "@username (unique)") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(
                    text = "Academic details",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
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

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Batch year",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    TextButton(
                        onClick = { batchYearExpanded = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(text = batchYear.toString())
                    }
                    DropdownMenu(
                        expanded = batchYearExpanded,
                        onDismissRequest = { batchYearExpanded = false },
                    ) {
                        years.forEach { year ->
                            DropdownMenuItem(
                                onClick = { batchYear = year; batchYearExpanded = false },
                                text = { Text(text = year.toString()) },
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Semester",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    TextButton(
                        onClick = { semesterExpanded = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(text = semester.toString())
                    }
                    DropdownMenu(
                        expanded = semesterExpanded,
                        onDismissRequest = { semesterExpanded = false },
                    ) {
                        semesters.forEach { sem ->
                            DropdownMenuItem(
                                onClick = { semester = sem; semesterExpanded = false },
                                text = { Text(text = sem.toString()) },
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Section",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    TextButton(
                        onClick = { sectionExpanded = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(text = section)
                    }
                    DropdownMenu(
                        expanded = sectionExpanded,
                        onDismissRequest = { sectionExpanded = false },
                    ) {
                        sections.forEach { sec ->
                            DropdownMenuItem(
                                onClick = { section = sec; sectionExpanded = false },
                                text = { Text(text = sec) },
                            )
                        }
                    }
                }

                TextField(
                    value = labGroup.value,
                    onValueChange = { labGroup.value = it },
                    label = { Text(text = "Lab group (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(
                    text = "Optional IDs",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                )
                Text(
                    text = "Roll number and ERP number are private and only shown to you.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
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

                if (error is app.noticesync.data.ProfileResult.Conflict) {
                    Text(
                        text = error.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else if (error is app.noticesync.data.ProfileResult.Error) {
                    Text(
                        text = error.message,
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
                            batchYear = batchYear,
                            semester = semester,
                            section = section,
                            labGroup = labGroup.value.takeIf { it.isNotBlank() },
                            rollNumber = rollNumber.value.takeIf { it.isNotBlank() },
                            erpNumber = erpNumber.value.takeIf { it.isNotBlank() },
                        )
                    },
                    enabled = fullName.value.isNotBlank() &&
                        username.value.isNotBlank() &&
                        college.value.isNotBlank() &&
                        courseBranch.value.isNotBlank() &&
                        section.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text = "Save profile")
                }

                TextButton(onClick = onComplete) {
                    Text(text = "I'll do this later")
                }
            }
        }
    }
}
