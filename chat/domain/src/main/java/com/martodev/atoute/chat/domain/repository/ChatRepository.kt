package com.martodev.atoute.chat.domain.repository

import com.martodev.atoute.chat.domain.model.Conversation
import com.martodev.atoute.chat.domain.model.Message
import kotlinx.coroutines.flow.Flow

/**
 * Interface du repository pour les discussions dans la couche domaine.
 *
 * Offline-first : les lectures proviennent de la base locale (Flow), les écritures sont
 * persistées localement puis poussées vers Firestore.
 */
interface ChatRepository {

    /**
     * Récupère la liste des conversations (une par soirée) triées par activité récente.
     */
    fun getConversations(): Flow<List<Conversation>>

    /**
     * Récupère, en temps réel via la base locale, les messages d'une soirée triés par ordre
     * chronologique.
     *
     * @param partyId Identifiant de la soirée
     */
    fun getMessages(partyId: String): Flow<List<Message>>

    /**
     * Envoie un message : persistance locale immédiate puis synchronisation vers Firestore.
     *
     * @param message Le message à envoyer
     */
    suspend fun sendMessage(message: Message)

    /**
     * Synchronise (pull) les messages d'une soirée depuis Firestore vers la base locale.
     *
     * @param partyId Identifiant de la soirée
     */
    suspend fun syncMessages(partyId: String)
}
