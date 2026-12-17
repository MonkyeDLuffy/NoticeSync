package app.noticesync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import app.noticesync.data.HealthRepository

/**
 * Factory that builds [NoticeSyncViewModel] with its existing dependencies.
 *
 * Without a factory, Compose's `viewModel()` calls the no-arg constructor,
 * which does not exist (the ViewModel requires a `HealthRepository`), causing
 * a `NoSuchMethodException: NoticeSyncViewModel.<init> []` at launch.
 */
class NoticeSyncViewModelFactory(
    private val healthRepository: HealthRepository,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(NoticeSyncViewModel::class.java)) {
            return NoticeSyncViewModel(healthRepository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: $modelClass")
    }
}
