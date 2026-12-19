package app.noticesync.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.School
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.noticesync.AuthViewModel
import app.noticesync.ProfileViewModel
import app.noticesync.data.AcademicGroup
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
    val back = { if (editing) editing = false else onBack() }
    androidx.activity.compose.BackHandler { back() }
    Column(modifier = modifier) {
        TopAppBar(
                colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
            title = { Text(text = "Profile") },
            navigationIcon = {
                GlassIcon(onClick = back) {
                    androidx.compose.material3.Icon(
                        imageVector = Icons.Default.ArrowBack,
                        contentDescription = "Back",
                    )
                }
            },
            actions = {
                if (!editing) GlassTextButton(onClick = { editing = true }) { Text("Edit profile") }
            },
        )
        Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp, 10.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            if (editing) {
                ProfileForm(profile, viewModel) { editing = false }
            } else {
                val initials = profile.fullName.trim().split(' ').filter { it.isNotBlank() }
                    .take(2).joinToString("") { it.take(1).uppercase() }
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(92.dp).background(Brush.linearGradient(
                        listOf(Color(0xffc5fbff), Color(0xff28d7e9), Color(0xff008ba8))), CircleShape),
                        contentAlignment = Alignment.Center) {
                        Text(initials, fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Ink)
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(profile.fullName, style = MaterialTheme.typography.headlineMedium)
                    Text("@${profile.username}", color = CyanInk)
                }
                val clipboard = LocalClipboardManager.current
                var nidCopied by remember(profile.nid) { mutableStateOf(false) }
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(18.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Notice ID (NID)", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                profile.nid.ifBlank { "Not assigned yet" },
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (profile.nid.isNotBlank()) {
                                GlassTextButton(onClick = {
                                    clipboard.setText(AnnotatedString(profile.nid))
                                    nidCopied = true
                                }) { Text(if (nidCopied) "Copied" else "Copy") }
                            }
                        }
                        Text("Share this ID so a group admin can add you. It never changes.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                ProfileSection("Academic details", false, listOf(
                    "College" to profile.college, "Course" to profile.courseBranch,
                    "Batch" to profile.batchYear.toString(), "Semester" to profile.semester.toString(),
                    "Section" to AcademicGroup.sectionDisplayLabel(profile.section),
                    "Group" to AcademicGroup.displayLabel(profile.groupType, profile.groupValue, profile.labGroup),
                    "Role" to profile.role
                ))
                ProfileSection("Private IDs", true, listOf(
                    "Roll number" to profile.rollNumber, "ERP number" to profile.erpNumber
                ))
                GlassOutline(onClick = authViewModel::logout, modifier = Modifier.fillMaxWidth()) {
                    Text("Sign out")
                }
            }
        }
    }
}

@Composable
private fun ProfileSection(title: String, privateIds: Boolean, rows: List<Pair<String, String?>>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(if (privateIds) Icons.Default.Lock else Icons.Default.School, null, tint = CyanInk)
            Text(title, style = MaterialTheme.typography.titleMedium)
        }
        GlassCard(Modifier.fillMaxWidth()) {
            rows.forEachIndexed { index, (label, value) ->
                if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = Color(0xffe8f1f3))
                Row(Modifier.fillMaxWidth().padding(18.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(value?.takeIf { it.isNotBlank() } ?: "Not set", Modifier.weight(1.35f),
                        textAlign = androidx.compose.ui.text.style.TextAlign.End, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}
