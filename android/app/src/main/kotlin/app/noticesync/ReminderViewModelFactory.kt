package app.noticesync

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import app.noticesync.data.ReminderRepository
import app.noticesync.data.SessionStore

class ReminderViewModelFactory(
    private val application: Application,
    private val reminderRepository: ReminderRepository,
    private val sessionStore: SessionStore,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(ReminderViewModel::class.java)) {
            return ReminderViewModel(
                application = application,
                reminderRepository = reminderRepository,
                sessionStore = sessionStore,
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: $modelClass")
    }
}
