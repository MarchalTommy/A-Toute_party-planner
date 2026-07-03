package com.martodev.atoute.chat.domain.usecase

import com.martodev.atoute.chat.domain.model.Message
import com.martodev.atoute.chat.domain.repository.ChatRepository
import kotlinx.coroutines.flow.Flow

/**
 * Cas d'utilisation pour récupérer les messages d'une soirée.
 */
class GetMessagesUseCase(
    private val chatRepository: ChatRepository
) {
    /**
     * Récupère les messages de la soirée [partyId] sous forme de Flow.
     */
    operator fun invoke(partyId: String): Flow<List<Message>> {
        return chatRepository.getMessages(partyId)
    }
}
