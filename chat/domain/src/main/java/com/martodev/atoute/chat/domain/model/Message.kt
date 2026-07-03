package com.martodev.atoute.chat.domain.model

import java.time.LocalDateTime

/**
 * Représente un message de discussion rattaché à une soirée (party).
 *
 * @property id Identifiant unique du message
 * @property partyId Identifiant de la soirée à laquelle appartient la discussion
 * @property authorId Identifiant de l'utilisateur ayant écrit le message
 * @property authorName Nom d'affichage de l'auteur (dénormalisé pour l'affichage hors-ligne)
 * @property content Contenu textuel du message
 * @property timestamp Date et heure d'envoi du message
 */
data class Message(
    val id: String,
    val partyId: String,
    val authorId: String,
    val authorName: String,
    val content: String,
    val timestamp: LocalDateTime
)
