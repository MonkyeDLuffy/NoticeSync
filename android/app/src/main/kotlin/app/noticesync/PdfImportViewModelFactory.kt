package app.noticesync

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import app.noticesync.data.PublishTarget
import app.noticesync.data.PdfRepository
import app.noticesync.data.NoticeRepository
import app.noticesync.data.SessionStore

class PdfImportViewModelFactory(
    private val application: Application,
    private val pdfRepository: PdfRepository,
    private val noticeRepository: NoticeRepository,
    private val sessionStore: SessionStore,
    private val publishTargets: List<PublishTarget>,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(PdfImportViewModel::class.java)) {
            return PdfImportViewModel(
                application = application,
                pdfRepository = pdfRepository,
                noticeRepository = noticeRepository,
                sessionStore = sessionStore,
                initialPublishTargets = publishTargets,
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: $modelClass")
    }
}
