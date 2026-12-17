package app.noticesync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.noticesync.R
import app.noticesync.HealthStatus
import app.noticesync.NoticeSyncViewModel

@Composable
fun NoticeSyncScreen(
    viewModel: NoticeSyncViewModel,
    modifier: Modifier = Modifier,
) {
    val status = viewModel.status.collectAsState().value

    Column(
        modifier = modifier.padding(16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(0.85f),
        ) {
            androidx.compose.foundation.layout.Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "NoticeSync",
                    style = MaterialTheme.typography.headlineMedium,
                )

                when (status) {
                    is HealthStatus.Checking -> {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                        Text(text = stringResource(R.string.checking))
                    }
                    is HealthStatus.Connected -> {
                        Text(
                            text = stringResource(R.string.connected),
                            style = MaterialTheme.typography.titleLarge,
                            color = Color(0xFF00C853),
                        )
                    }
                    is HealthStatus.CouldNotConnect -> {
                        Text(
                            text = stringResource(R.string.couldnt_connect),
                            style = MaterialTheme.typography.titleLarge,
                            color = Color(0xFFFF3B30),
                        )
                        TextButton(
                            onClick = { viewModel.retry() },
                            modifier = Modifier.padding(top = 8.dp),
                        ) {
                            Text(text = stringResource(R.string.retry))
                        }
                    }
                }
            }
        }
    }
}
