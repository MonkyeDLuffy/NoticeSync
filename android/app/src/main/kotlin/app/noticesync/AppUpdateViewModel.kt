package app.noticesync

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.noticesync.data.AppUpdateManager
import app.noticesync.data.AppUpdateRepository
import app.noticesync.data.AppUpdateState
import app.noticesync.data.SharedPreferencesUpdateCheckStore
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** App-wide update check state; not tied to the signed-in account. */
class AppUpdateViewModel(
    application: Application,
    repository: AppUpdateRepository,
    installedVersionCode: Int = BuildConfig.VERSION_CODE,
) : AndroidViewModel(application) {

    private val manager = AppUpdateManager(
        installedVersionCode = installedVersionCode,
        fetchRelease = repository::fetchLatestRelease,
        store = SharedPreferencesUpdateCheckStore(application),
    )

    val state: StateFlow<AppUpdateState> = manager.state

    /** Called on app open/resume; the manager throttles repeated checks. */
    fun checkOnOpenOrResume() {
        viewModelScope.launch { manager.checkAutomatically() }
    }

    /** Called from Settings → Check for updates; bypasses the throttle. */
    fun checkForUpdates() {
        viewModelScope.launch { manager.checkManually() }
    }

    fun dismissUpdateDialog() {
        manager.dismissUpdateDialog()
    }
}
