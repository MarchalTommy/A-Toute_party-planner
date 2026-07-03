package com.martodev.atoute.core.data.firebase.model

import com.google.firebase.Timestamp

/**
 * Modèle représentant un message de discussion dans Firestore.
 *
 * @property id Identifiant du document
 * @property event Référence à l'événement (party) auquel appartient le message
 * @property author_id Identifiant de l'auteur (UID Firebase)
 * @property author_name Nom d'affichage de l'auteur
 * @property content Contenu textuel du message
 * @property timestamp Horodatage Firebase de l'envoi, converti en LocalDateTime lors de la sync
 */
data class FirestoreMessage(
    val id: String = "",
    val event: String = "",
    val author_id: String = "",
    val author_name: String = "",
    val content: String = "",
    val timestamp: Timestamp? = null
) {
    companion object {
        const val COLLECTION_NAME = "messages"
        const val FIELD_ID = "id"
        const val FIELD_EVENT = "event"
        const val FIELD_AUTHOR_ID = "author_id"
        const val FIELD_AUTHOR_NAME = "author_name"
        const val FIELD_CONTENT = "content"
        const val FIELD_TIMESTAMP = "timestamp"
    }
}
