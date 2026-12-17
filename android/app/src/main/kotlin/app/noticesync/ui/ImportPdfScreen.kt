package app.noticesync.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.noticesync.NoticeDateHelper
import app.noticesync.PdfImportStatus
import app.noticesync.PdfImportViewModel
import app.noticesync.data.PublishTarget

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportPdfScreen(
    viewModel: PdfImportViewModel,
    onBack: () -> Unit,
    onChoosePdf: () -> Unit,
    onPublishComplete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val status by viewModel.status.collectAsState()
    val fileName by viewModel.fileName.collectAsState()
    val extraction by viewModel.extraction.collectAsState()
    val title by viewModel.draftTitle.collectAsState()
    val body by viewModel.draftBody.collectAsState()
    val deadline by viewModel.draftDeadline.collectAsState()
    val targets by viewModel.publishTargets.collectAsState()
    val draftClassId by viewModel.draftClassId.collectAsState()
    val draftSectionId by viewModel.draftSectionId.collectAsState()
    val draftAudience by viewModel.draftAudience.collectAsState()
    val reviewFlags by viewModel.reviewFlags.collectAsState()
    val canPublish by viewModel.canPublish.collectAsState()
    val publishState by viewModel.publish.collectAsState()

    var targetExpanded by remember { mutableStateOf(false) }
    var audienceExpanded by remember { mutableStateOf(false) }

    BackHandler(onBack = onBack)

    val targetLabel = { target: PublishTarget ->
        if (target.sectionId.isNullOrBlank()) {
            "${target.classId} (all sections)"
        } else {
            "${target.classId} / ${target.sectionId}"
        }
    }
    val selectedTargetLabel = targets.firstOrNull {
        it.classId == draftClassId && (it.sectionId ?: "") == (draftSectionId ?: "")
    }?.let(targetLabel)
    val classTargets = targets.filter { it.sectionId.isNullOrBlank() }
    val sectionTargets = targets.filter { !it.sectionId.isNullOrBlank() }

    val deadlineLocal = NoticeDateHelper.formatIsoToLocal(
        NoticeDateHelper.normalizeToIsoUtc(deadline),
    )

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(text = "Import PDF") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(imageVector = Icons.Default.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(onClick = onChoosePdf) {
                        Text(text = "Choose file")
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(16.dp)
                .fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Source: ${fileName ?: "PDF"}",
                style = MaterialTheme.typography.titleMedium,
            )
            extraction?.pageCount?.takeIf { it > 0 }?.let { pages ->
                Text(
                    text = "$pages page${if (pages == 1) "" else "s"} · text extracted on-device",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            when (val current = status) {
                is PdfImportStatus.Idle -> {
                    Text(
                        text = "Choose a selectable-text PDF to start a draft.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button(onClick = onChoosePdf) {
                        Text(text = "Choose PDF")
                    }
                }

                is PdfImportStatus.Extracting -> {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Reading PDF on device…",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }

                is PdfImportStatus.Failed -> {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Could not import this PDF",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                            Text(text = current.message, style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = onChoosePdf) {
                                Text(text = "Choose another PDF")
                            }
                        }
                    }
                }

                is PdfImportStatus.ImageOnly -> {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "OCR needed",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                            Text(
                                text = "This PDF appears to be image-only (scanned or a screenshot). " +
                                    "No selectable text could be extracted on-device, so no draft was prefilled. " +
                                    "Scanned PDFs and screenshots are the next Phase 3 checkpoint.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            TextButton(onClick = onChoosePdf) {
                                Text(text = "Choose another PDF")
                            }
                        }
                    }
                }

                is PdfImportStatus.Ready -> {
                    extraction?.text?.let { text ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "Extracted text",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = text.take(2000),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                if (text.length > 2000) {
                                    Text(
                                        text = "… (${text.length - 2000} more characters)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    if (reviewFlags.isNotEmpty()) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "Review needed",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                                reviewFlags.forEach { flag ->
                                    Text(
                                        text = "• $flag",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }
                    }

                    TextField(
                        value = title,
                        onValueChange = viewModel::updateTitle,
                        label = { Text(text = "Title") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextField(
                        value = body,
                        onValueChange = viewModel::updateBody,
                        label = { Text(text = "Body") },
                        minLines = 5,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextField(
                        value = deadline,
                        onValueChange = viewModel::updateDeadline,
                        label = { Text(text = "Deadline (optional)") },
                        supportingText = {
                            Text(
                                text = when {
                                    deadline.isBlank() -> "No deadline. You can add YYYY-MM-DD HH:MM or ISO-8601 UTC."
                                    deadlineLocal != null -> "Displays as $deadlineLocal on this device."
                                    else -> "Not a valid date/time yet."
                                },
                            )
                        },
                        isError = deadline.isNotBlank() && deadlineLocal == null,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Text(
                        text = "Publish to (permitted targets from the Worker)",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { targetExpanded = true },
                            enabled = targets.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(text = selectedTargetLabel ?: "Choose a permitted target")
                        }
                        DropdownMenu(
                            expanded = targetExpanded,
                            onDismissRequest = { targetExpanded = false },
                        ) {
                            targets.forEach { target ->
                                DropdownMenuItem(
                                    onClick = {
                                        viewModel.selectTarget(target)
                                        targetExpanded = false
                                    },
                                    text = { Text(text = targetLabel(target)) },
                                )
                            }
                        }
                    }

                    Text(
                        text = "Audience",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { audienceExpanded = true },
                            enabled = targets.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(text = "Audience: $draftAudience")
                        }
                        DropdownMenu(
                            expanded = audienceExpanded,
                            onDismissRequest = { audienceExpanded = false },
                        ) {
                            if (classTargets.isNotEmpty()) {
                                DropdownMenuItem(
                                    onClick = {
                                        viewModel.selectAudience("class")
                                        audienceExpanded = false
                                    },
                                    text = { Text(text = "class") },
                                )
                            }
                            if (sectionTargets.isNotEmpty()) {
                                DropdownMenuItem(
                                    onClick = {
                                        viewModel.selectAudience("section")
                                        audienceExpanded = false
                                    },
                                    text = { Text(text = "section") },
                                )
                            }
                        }
                    }

                    if (publishState is PdfImportViewModel.ImportPublishState.Failure) {
                        Text(
                            text = (publishState as PdfImportViewModel.ImportPublishState.Failure).message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = onBack) {
                            Text(text = "Cancel")
                        }
                        Button(
                            onClick = viewModel::publishDraft,
                            enabled = canPublish,
                        ) {
                            if (publishState is PdfImportViewModel.ImportPublishState.Saving) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Text(text = "Publish notice")
                            }
                        }
                    }

                    val success = publishState as? PdfImportViewModel.ImportPublishState.Success
                    if (success != null) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "Published",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = success.notice.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Button(onClick = onPublishComplete) {
                                    Text(text = "Back to notices")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
