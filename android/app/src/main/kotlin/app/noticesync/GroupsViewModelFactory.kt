package app.noticesync

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import app.noticesync.data.GroupsRepository
import app.noticesync.data.OcrRepository
import app.noticesync.data.PdfRepository
import app.noticesync.data.SessionStore
import app.noticesync.data.TextContentRepository

class GroupsViewModelFactory(
    private val application: Application,
    private val groupsRepository: GroupsRepository,
    private val pdfRepository: PdfRepository,
    private val ocrRepository: OcrRepository,
    private val textRepository: TextContentRepository,
    private val sessionStore: SessionStore,
    private val noticeSyncer: GroupNoticeSyncer,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(GroupsViewModel::class.java)) {
            return GroupsViewModel(
                application = application,
                groupsRepository = groupsRepository,
                pdfRepository = pdfRepository,
                ocrRepository = ocrRepository,
                textRepository = textRepository,
                sessionStore = sessionStore,
                noticeSyncer = noticeSyncer,
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: $modelClass")
    }
}
