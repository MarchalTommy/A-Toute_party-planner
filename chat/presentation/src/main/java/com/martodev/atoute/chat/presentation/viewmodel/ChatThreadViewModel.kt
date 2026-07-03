package com.martodev.atoute.chat.presentation.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.martodev.atoute.authentication.domain.usecase.GetCurrentUserUseCase
import com.martodev.atoute.chat.domain.model.Message
import com.martodev.atoute.chat.domain.usecase.GetMessagesUseCase
import com.martodev.atoute.chat.domain.usecase.SendMessageUseCase
import com.martodev.atoute.chat.domain.usecase.SyncMessagesUseCase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * ViewModel de la discussion (thread) d'une soirée donnée.
 *
 * @property partyId Identifiant de la soirée dont on affiche la discussion
 */
class ChatThreadViewModel(
    private val partyId: String,
    private val getMessagesUseCase: GetMessagesUseCase,
    private val sendMessageUseCase: SendMessageUseCase,
    private val syncMessagesUseCase: SyncMessagesUseCase,
    private val getCurrentUserUseCase: GetCurrentUserUseCase
) : ViewModel() {

    private val _uiState = MutableStateFlow(ChatThreadUiState())
    val uiState: StateFlow<ChatThreadUiState> = _uiState.asStateFlow()

    // Identité de l'auteur des messages envoyés
    private var currentUserId: String? = null
    private var currentUserName: String = "Moi"

    init {
        observeCurrentUser()
        loadMessages()
        refreshFromRemote()
    }

    private fun observeCurrentUser() {
        viewModelScope.launch {
            getCurrentUserUseCase().collectLatest { user ->
                currentUserId = user?.id
                currentUserName = user?.username ?: "Moi"
                _uiState.update { it.copy(currentUserId = user?.id) }
            }
        }
    }

    private fun loadMessages() {
        viewModelScope.launch {
            try {
                getMessagesUseCase(partyId).collectLatest { messages ->
                    _uiState.update { it.copy(isLoading = false, messages = messages) }
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isLoading = false, error = e.message) }
            }
        }
    }

    /**
     * Synchronise (pull) les messages distants dans la base locale. Offline-first : silencieux
     * en cas d'échec réseau.
     */
    fun refreshFromRemote() {
        viewModelScope.launch {
            try {
                syncMessagesUseCase(partyId)
            } catch (e: Exception) {
                Log.e("ChatThreadViewModel", "Erreur de synchronisation des messages: ${e.message}")
            }
        }
    }

    /**
     * Met à jour le texte en cours de saisie.
     */
    fun onInputChange(text: String) {
        _uiState.update { it.copy(inputText = text) }
    }

    /**
     * Envoie le message actuellement saisi, puis vide le champ de saisie.
     */
    fun sendMessage() {
        val content = _uiState.value.inputText
        val authorId = currentUserId
        if (authorId == null || content.isBlank()) {
            return
        }

        viewModelScope.launch {
            try {
                val sent = sendMessageUseCase(
                    partyId = partyId,
                    authorId = authorId,
                    authorName = currentUserName,
                    content = content
                )
                if (sent) {
                    _uiState.update { it.copy(inputText = "") }
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(error = "Erreur lors de l'envoi: ${e.message}") }
            }
        }
    }
}

/**
 * État de l'UI pour la discussion d'une soirée.
 */
data class ChatThreadUiState(
    val isLoading: Boolean = true,
    val messages: List<Message> = emptyList(),
    val inputText: String = "",
    val currentUserId: String? = null,
    val error: String? = null
)
