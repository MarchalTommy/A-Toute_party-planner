package com.martodev.atoute.chat.domain.usecase

import com.martodev.atoute.chat.domain.repository.ChatRepository

/**
 * Cas d'utilisation pour synchroniser (pull) les messages d'une soirée depuis Firestore.
 *
 * Offline-first : un échec réseau est absorbé par le repository et n'interrompt pas l'appelant.
 */
class SyncMessagesUseCase(
    private val chatRepository: ChatRepository
) {
    /**
     * Déclenche la synchronisation descendante des messages de la soirée [partyId].
     */
    suspend operator fun invoke(partyId: String) {
        chatRepository.syncMessages(partyId)
    }
}
