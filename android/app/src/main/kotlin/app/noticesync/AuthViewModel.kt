package app.noticesync

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import app.noticesync.data.AuthRepository
import app.noticesync.data.AuthResult
import app.noticesync.data.SessionStore
import kotlinx.coroutines.launch

/**
 * Holds the authentication state and drives signup / login / logout.
 *
 * State:
 *   - AuthState.Checking    — session restore in progress on launch
 *   - AuthState.Authenticated — a valid session exists
 *   - AuthState.Unauthenticated — no valid session (show login/signup)
 */
sealed class AuthState {
    object Checking : AuthState()
    object Authenticated : AuthState()
    object Unauthenticated : AuthState()
}

class AuthViewModel(
    application: Application,
    private val authRepository: AuthRepository,
    private val sessionStore: SessionStore,
    private val pushTokenManager: PushTokenManager,
) : AndroidViewModel(application) {

    private val _state = MutableLiveData<AuthState>(AuthState.Checking)
    val state: LiveData<AuthState> = _state

    private val _result = MutableLiveData<AuthResult?>()
    val result: LiveData<AuthResult?> = _result

    private val _busy = MutableLiveData(false)
    val busy: LiveData<Boolean> = _busy

    private val _error = MutableLiveData<String?>()
    val error: LiveData<String?> = _error

    /** Called on launch to restore the session from private app storage. */
    fun restoreSession() {
        viewModelScope.launch {
            if (sessionStore.hasValidSession) {
                _state.value = AuthState.Authenticated
                pushTokenManager.registerCurrent()
            } else {
                _state.value = AuthState.Unauthenticated
            }
        }
    }

    fun signup(email: String, password: String) {
        _error.value = null
        if (_busy.value == true) return
        _busy.value = true
        _result.value = null
        viewModelScope.launch {
            val outcome = authRepository.signup(email, password)
            _busy.value = false
            _result.value = outcome
            when (outcome) {
                is AuthResult.Authenticated -> {
                    sessionStore.saveSession(
                        accessToken = outcome.accessToken,
                        refreshToken = outcome.refreshToken,
                        userId = outcome.userId,
                        userEmail = outcome.userEmail,
                        expiresInSeconds = outcome.expiresInSeconds,
                    )
                    _state.value = AuthState.Authenticated
                    pushTokenManager.registerCurrent()
                }
                is AuthResult.SignUpComplete -> {
                    _state.value = AuthState.Unauthenticated
                }
                is AuthResult.Error -> {
                    _error.value = outcome.message
                    _state.value = AuthState.Unauthenticated
                }
            }
        }
    }

    fun login(email: String, password: String) {
        _error.value = null
        if (_busy.value == true) return
        _busy.value = true
        _result.value = null
        viewModelScope.launch {
            val outcome = authRepository.login(email, password)
            _busy.value = false
            _result.value = outcome
            when (outcome) {
                is AuthResult.Authenticated -> {
                    sessionStore.saveSession(
                        accessToken = outcome.accessToken,
                        refreshToken = outcome.refreshToken,
                        userId = outcome.userId,
                        userEmail = outcome.userEmail,
                        expiresInSeconds = outcome.expiresInSeconds,
                    )
                    _state.value = AuthState.Authenticated
                    pushTokenManager.registerCurrent()
                }
                is AuthResult.Error -> {
                    _error.value = outcome.message
                    _state.value = AuthState.Unauthenticated
                }
                is AuthResult.SignUpComplete -> {
                    _state.value = AuthState.Unauthenticated
                }
                else -> {
                    _state.value = AuthState.Unauthenticated
                }
            }
        }
    }

    fun logout() {
        // Clear any posted notice/reminder alerts immediately on sign-out.
        LocalNotifications.cancelAll(getApplication())
        val accessToken = sessionStore.accessToken ?: ""
        viewModelScope.launch {
            // Unregister the device token while the session is still valid.
            pushTokenManager.unregisterCurrent()
            authRepository.logout(accessToken)
            sessionStore.clearSession()
            LocalNotifications.cancelAll(getApplication())
            _state.value = AuthState.Unauthenticated
            _result.value = null
            _error.value = null
        }
    }
}
