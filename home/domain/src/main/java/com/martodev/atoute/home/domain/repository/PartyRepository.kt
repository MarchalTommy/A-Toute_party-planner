package com.martodev.atoute.home.domain.repository

import com.martodev.atoute.home.domain.model.Party
import kotlinx.coroutines.flow.Flow

/**
 * Interface du repository pour les Party dans la couche domaine
 */
interface PartyRepository {
    
    /**
     * Récupère toutes les parties
     */
    fun getAllParties(): Flow<List<Party>>
    
    /**
     * Récupère les parties auxquelles l'utilisateur a accès
     * (celles qu'il a créées et celles où il est participant)
     */
    fun getAccessibleParties(userId: String): Flow<List<Party>>
    
    /**
     * Récupère une party par son ID
     */
    fun getPartyById(partyId: String): Flow<Party?>
    
    /**
     * Récupère une party par son ID de manière synchrone
     */
    suspend fun getPartyByIdSync(partyId: String): Party?
    
    /**
     * Ajoute ou met à jour une party
     */
    suspend fun saveParty(party: Party)
    
    /**
     * Ajoute ou met à jour plusieurs parties
     */
    suspend fun saveParties(parties: List<Party>)
    
    /**
     * Supprime une party
     */
    suspend fun deleteParty(partyId: String)

    /**
     * Récupère (pull) les parties de l'utilisateur depuis Firestore et fusionne
     * les changements distants (autres participants) dans la base locale Room.
     *
     * Opération ponctuelle et offline-first : en cas d'échec réseau, la base locale
     * reste la source de vérité et l'appel se termine silencieusement.
     */
    suspend fun syncFromRemote()
    
    /**
     * Calcule et met à jour le nombre de tâches complétées pour une party
     */
    suspend fun updatePartyTodoCounters(partyId: String)
    
    /**
     * Ajoute un utilisateur comme participant à une party
     *
     * @param partyId ID de la party
     * @param userId ID de l'utilisateur
     * @param name Nom d'affichage du participant
     */
    suspend fun addParticipant(partyId: String, userId: String, name: String)
} 