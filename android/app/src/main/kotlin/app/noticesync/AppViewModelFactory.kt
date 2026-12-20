package app.noticesync

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import app.noticesync.data.AppUpdateRepository
import app.noticesync.data.AuthRepository
import app.noticesync.data.ProfileRepository
import app.noticesync.data.SessionStore

/**
 * Factory for the ViewModels that require dependencies (repositories +
 * session store). Without this, `viewModel()` would try a no-arg constructor
 * and crash with `NoSuchMethodException` (the same class of bug fixed in
 * Phase 0).
 */
class AppViewModelFactory(
    private val application: Application,
    private val authRepository: AuthRepository,
    private val profileRepository: ProfileRepository,
    private val sessionStore: SessionStore,
    private val pushTokenManager: PushTokenManager,
    private val appUpdateRepository: AppUpdateRepository,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return when {
            modelClass.isAssignableFrom(AuthViewModel::class.java) ->
                AuthViewModel(application, authRepository, sessionStore, pushTokenManager) as T
            modelClass.isAssignableFrom(ProfileViewModel::class.java) ->
                ProfileViewModel(application, profileRepository, sessionStore) as T
            modelClass.isAssignableFrom(AppUpdateViewModel::class.java) ->
                AppUpdateViewModel(application, appUpdateRepository) as T
            else -> throw IllegalArgumentException("Unknown ViewModel class: $modelClass")
        }
    }
}
