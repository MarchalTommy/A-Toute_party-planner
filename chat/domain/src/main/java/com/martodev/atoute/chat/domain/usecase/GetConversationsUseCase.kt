package com.martodev.atoute.chat.domain.usecase

import com.martodev.atoute.chat.domain.model.Conversation
import com.martodev.atoute.chat.domain.repository.ChatRepository
import kotlinx.coroutines.flow.Flow

/**
 * Cas d'utilisation pour récupérer la liste des conversations (une par soirée).
 */
class GetConversationsUseCase(
    private val chatRepository: ChatRepository
) {
    /**
     * Récupère les conversations sous forme de Flow.
     */
    operator fun invoke(): Flow<List<Conversation>> {
        return chatRepository.getConversations()
    }
}
