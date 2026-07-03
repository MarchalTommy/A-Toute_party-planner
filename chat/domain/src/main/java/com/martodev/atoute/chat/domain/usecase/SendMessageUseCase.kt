package com.martodev.atoute.chat.domain.usecase

import com.martodev.atoute.chat.domain.model.Message
import com.martodev.atoute.chat.domain.repository.ChatRepository
import java.time.LocalDateTime
import java.util.UUID

/**
 * Cas d'utilisation pour envoyer un message dans la discussion d'une soirée.
 *
 * Génère l'identifiant et l'horodatage du message, ignore les contenus vides et délègue la
 * persistance au repository.
 */
class SendMessageUseCase(
    private val chatRepository: ChatRepository
) {
    /**
     * Envoie un message.
     *
     * @param partyId Identifiant de la soirée
     * @param authorId Identifiant de l'auteur
     * @param authorName Nom d'affichage de l'auteur
     * @param content Contenu du message (les espaces superflus sont supprimés)
     * @return true si le message a été envoyé, false si le contenu était vide
     */
    suspend operator fun invoke(
        partyId: String,
        authorId: String,
        authorName: String,
        content: String
    ): Boolean {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) {
            return false
        }

        val message = Message(
            id = UUID.randomUUID().toString(),
            partyId = partyId,
            authorId = authorId,
            authorName = authorName,
            content = trimmed,
            timestamp = LocalDateTime.now()
        )

        chatRepository.sendMessage(message)
        return true
    }
}
