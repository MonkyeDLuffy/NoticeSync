package app.noticesync

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import app.noticesync.data.OcrRepository
import app.noticesync.data.PdfRepository
import app.noticesync.data.PersonalNoticeRepository
import app.noticesync.data.ReminderRepository
import app.noticesync.data.SessionStore
import app.noticesync.data.TextContentRepository
import app.noticesync.data.WhatsAppRepository

class PersonalInboxViewModelFactory(
    private val application: Application,
    private val pdfRepository: PdfRepository,
    private val ocrRepository: OcrRepository,
    private val textRepository: TextContentRepository,
    private val personalNoticeRepository: PersonalNoticeRepository,
    private val reminderRepository: ReminderRepository,
    private val whatsAppRepository: WhatsAppRepository,
    private val sessionStore: SessionStore,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(PersonalInboxViewModel::class.java)) {
            return PersonalInboxViewModel(
                application = application,
                pdfRepository = pdfRepository,
                ocrRepository = ocrRepository,
                textRepository = textRepository,
                personalNoticeRepository = personalNoticeRepository,
                reminderRepository = reminderRepository,
                whatsAppRepository = whatsAppRepository,
                sessionStore = sessionStore,
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class: $modelClass")
    }
}
