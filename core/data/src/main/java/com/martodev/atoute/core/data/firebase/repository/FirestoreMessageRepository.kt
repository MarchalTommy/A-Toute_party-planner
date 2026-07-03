package com.martodev.atoute.core.data.firebase.repository

import com.martodev.atoute.core.data.firebase.model.FirestoreMessage
import kotlinx.coroutines.flow.Flow

/**
 * Interface pour les opérations Firestore liées aux messages de discussion.
 */
interface FirestoreMessageRepository : FirestoreRepository<FirestoreMessage> {
    /**
     * Récupère, en temps réel, tous les messages d'un événement.
     *
     * Les messages ne sont pas triés côté Firestore (pour éviter un index composite) ;
     * le tri chronologique est effectué localement.
     *
     * @param eventId ID de l'événement (party)
     * @return Flow contenant la liste des messages de l'événement
     */
    fun getMessagesByEventId(eventId: String): Flow<List<FirestoreMessage>>
}
