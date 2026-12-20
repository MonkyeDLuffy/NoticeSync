package app.noticesync

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import app.noticesync.data.GroupType
import app.noticesync.data.Profile
import app.noticesync.data.ProfileRequest
import app.noticesync.data.ProfileRepository
import app.noticesync.data.ProfileResult
import app.noticesync.data.SessionStore
import kotlinx.coroutines.launch

sealed class ProfileUiState {
    object Loading : ProfileUiState()
    object Onboarding : ProfileUiState()
    data class Loaded(val profile: Profile) : ProfileUiState()
    data class Error(val message: String) : ProfileUiState()
}

class ProfileViewModel(
    application: Application,
    private val profileRepository: ProfileRepository,
    private val sessionStore: SessionStore,
) : AndroidViewModel(application) {

    private val _ui = MutableLiveData<ProfileUiState>(ProfileUiState.Loading)
    val ui: LiveData<ProfileUiState> = _ui

    private val _result = MutableLiveData<ProfileResult?>()
    val result: LiveData<ProfileResult?> = _result

    /** Clears cached profile state on sign-out so the next account never sees it. */
    fun reset() {
        _ui.value = ProfileUiState.Loading
        _result.value = null
    }

    fun loadProfile() {
        val token = sessionStore.accessToken ?: return
        val userId = sessionStore.userId
        viewModelScope.launch {
            _ui.value = ProfileUiState.Loading
            val outcome = profileRepository.getProfile(token)
            // Drop a late response from a previous account/session.
            if (sessionStore.accessToken != token || sessionStore.userId != userId) return@launch
            _result.value = outcome
            when (outcome) {
                is ProfileResult.Found -> {
                    val profile = outcome.profile
                    _ui.value = if (outcome.onboardingRequired || profile == null) {
                        ProfileUiState.Onboarding
                    } else {
                        ProfileUiState.Loaded(profile)
                    }
                }
                is ProfileResult.Error -> {
                    _ui.value = ProfileUiState.Error(outcome.message)
                }
                is ProfileResult.Unauthorized -> {
                    _ui.value = ProfileUiState.Error("unauthenticated")
                }
                else -> _ui.value = ProfileUiState.Error("unexpected response")
            }
        }
    }

    fun saveProfile(
        fullName: String,
        username: String,
        college: String,
        courseBranch: String,
        batchYear: Int,
        semester: Int,
        section: String,
        labGroup: String?,
        rollNumber: String?,
        erpNumber: String?,
        groupType: GroupType = GroupType.NONE,
        groupValue: String? = null,
    ) {
        val token = sessionStore.accessToken ?: return
        val userId = sessionStore.userId
        _result.value = null
        viewModelScope.launch {
            val outcome = profileRepository.saveProfile(
                token,
                ProfileRequest(
                    fullName = fullName,
                    username = username,
                    college = college,
                    courseBranch = courseBranch,
                    batchYear = batchYear,
                    semester = semester,
                    section = section,
                    labGroup = labGroup,
                    rollNumber = rollNumber,
                    erpNumber = erpNumber,
                    groupType = groupType,
                    groupValue = groupValue,
                ),
            )
            // Drop a late response from a previous account/session.
            if (sessionStore.accessToken != token || sessionStore.userId != userId) return@launch
            _result.value = outcome
            when (outcome) {
                is ProfileResult.Saved -> {
                    _ui.value = outcome.profile?.let { ProfileUiState.Loaded(it) }
                        ?: ProfileUiState.Error("Profile missing from save response")
                }
                is ProfileResult.Conflict, is ProfileResult.Error -> Unit
                is ProfileResult.Unauthorized,
                is ProfileResult.Found -> {
                    _ui.value = ProfileUiState.Error("unexpected response")
                }
                else -> _ui.value = ProfileUiState.Error("unexpected response")
            }
        }
    }
}
