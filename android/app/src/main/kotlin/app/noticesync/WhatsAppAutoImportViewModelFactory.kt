package app.noticesync

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import app.noticesync.data.SessionStore
import app.noticesync.data.WhatsAppRepository

class WhatsAppAutoImportViewModelFactory(
    private val application: Application,
    private val repository: WhatsAppRepository,
    private val sessionStore: SessionStore,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(WhatsAppAutoImportViewModel::class.java)) {
            return WhatsAppAutoImportViewModel(
                application = application,
                repository = repository,
                sessionStore = sessionStore,
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: $modelClass")
    }
}
