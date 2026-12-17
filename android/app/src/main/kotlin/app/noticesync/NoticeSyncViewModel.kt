package app.noticesync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.noticesync.data.HealthRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.updateAndGet

sealed class HealthStatus {
    object Checking : HealthStatus()
    object Connected : HealthStatus()
    object CouldNotConnect : HealthStatus()
}

class NoticeSyncViewModel(private val healthRepository: HealthRepository) : ViewModel() {

    private val _status = MutableStateFlow<HealthStatus>(HealthStatus.Checking)

    init {
        checkHealth()
    }
    val status: StateFlow<HealthStatus> = _status.stateIn(
        scope = viewModelScope,
        started = kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5000),
        initialValue = HealthStatus.Checking,
    )

    fun checkHealth() {
        viewModelScope.launch {
            _status.value = HealthStatus.Checking
            val result = healthRepository.checkHealth()
            _status.value = if (result) HealthStatus.Connected else HealthStatus.CouldNotConnect
        }
    }

    fun retry() {
        checkHealth()
    }
}
