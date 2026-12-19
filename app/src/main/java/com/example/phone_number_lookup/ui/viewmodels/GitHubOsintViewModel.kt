package com.example.phone_number_lookup.ui.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.phone_number_lookup.GitHubCommitMatch
import com.example.phone_number_lookup.GitHubOsint
import com.example.phone_number_lookup.GitHubRepoResult
import com.example.phone_number_lookup.GitHubUserResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class GitHubOsintUiState(
    val query: String = "",
    val users: List<GitHubUserResult> = emptyList(),
    val repos: List<GitHubRepoResult> = emptyList(),
    val commits: List<GitHubCommitMatch> = emptyList(),
    val profile: GitHubUserResult? = null,
    val isScanning: Boolean = false,
    val scanStartedAt: Long = 0L,
    val expectedDurationMs: Long = 0L,
    val error: String? = null,
)

class GitHubOsintViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(GitHubOsintUiState())
    val uiState: StateFlow<GitHubOsintUiState> = _uiState.asStateFlow()

    private val scans = ScanCoordinator(viewModelScope)

    fun onQueryChanged(query: String) {
        _uiState.update { it.copy(query = query) }
    }

    fun searchUsers() {
        val q = _uiState.value.query.trim()
        if (q.isBlank()) return

        _uiState.update {
            it.copy(
                isScanning = true,
                scanStartedAt = System.currentTimeMillis(),
                expectedDurationMs = 5_000L,
                error = null,
                profile = null,
                users = emptyList(),
                repos = emptyList(),
                commits = emptyList(),
            )
        }

        val token = scans.supersede()
        scans.start(token) { active ->
            val result = GitHubOsint.searchUsers(q)
            if (scans.isCurrent(active)) {
                _uiState.update {
                    it.copy(
                        users = result,
                        isScanning = false,
                        error = if (result.isEmpty()) "No GitHub users matched. GitHub's public search also rate-limits (~10 searches/min), so an empty list can mean either." else null,
                    )
                }
            }
        }
    }

    fun searchRepos() {
        val q = _uiState.value.query.trim()
        if (q.isBlank()) return

        _uiState.update {
            it.copy(
                isScanning = true,
                scanStartedAt = System.currentTimeMillis(),
                expectedDurationMs = 5_000L,
                error = null,
                profile = null,
                users = emptyList(),
                repos = emptyList(),
                commits = emptyList(),
            )
        }

        val token = scans.supersede()
        scans.start(token) { active ->
            val result = GitHubOsint.searchRepos(q)
            if (scans.isCurrent(active)) {
                _uiState.update {
                    it.copy(
                        repos = result,
                        isScanning = false,
                        error = if (result.isEmpty()) "No GitHub repositories matched. GitHub's public search also rate-limits (~10 searches/min), so an empty list can mean either." else null,
                    )
                }
            }
        }
    }

    fun searchCommits() {
        val q = _uiState.value.query.trim()
        if (q.isBlank()) return

        _uiState.update {
            it.copy(
                isScanning = true,
                scanStartedAt = System.currentTimeMillis(),
                expectedDurationMs = 5_000L,
                error = null,
                profile = null,
                users = emptyList(),
                repos = emptyList(),
                commits = emptyList(),
            )
        }

        val token = scans.supersede()
        scans.start(token) { active ->
            val result = GitHubOsint.searchCommits(q)
            if (scans.isCurrent(active)) {
                _uiState.update {
                    it.copy(
                        commits = result,
                        isScanning = false,
                        error = if (result.isEmpty()) "No GitHub commits matched. GitHub's public search also rate-limits (~10 searches/min), so an empty list can mean either." else null,
                    )
                }
            }
        }
    }

    fun loadProfile(user: GitHubUserResult) {
        _uiState.update {
            it.copy(
                error = null,
                isScanning = true,
                scanStartedAt = System.currentTimeMillis(),
                expectedDurationMs = 12_000L,
            )
        }
        val token = scans.supersede()
        scans.start(token) { active ->
            val profile = GitHubOsint.getUser(user.login) ?: user
            if (scans.isCurrent(active)) {
                _uiState.update { it.copy(profile = profile, isScanning = false) }
            }
        }
    }

    fun clear() {
        scans.cancelAll()
        _uiState.value = GitHubOsintUiState()
    }
}
