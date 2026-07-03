package com.martodev.atoute.chat.domain.model

import java.time.LocalDateTime

/**
 * Représente une conversation, c'est-à-dire la discussion associée à une soirée (party).
 *
 * Une conversation existe pour chaque soirée accessible à l'utilisateur ; elle sert d'aperçu
 * dans la liste des discussions.
 *
 * @property partyId Identifiant de la soirée
 * @property partyTitle Titre de la soirée, utilisé comme nom de la conversation
 * @property color Couleur d'accent de la soirée (optionnelle)
 * @property lastMessage Contenu du dernier message échangé, ou null si la discussion est vide
 * @property lastMessageAuthor Nom de l'auteur du dernier message, ou null
 * @property lastMessageTime Horodatage du dernier message, ou null
 * @property messageCount Nombre total de messages dans la conversation
 */
data class Conversation(
    val partyId: String,
    val partyTitle: String,
    val color: Long? = null,
    val lastMessage: String? = null,
    val lastMessageAuthor: String? = null,
    val lastMessageTime: LocalDateTime? = null,
    val messageCount: Int = 0
)
