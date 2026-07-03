package com.martodev.atoute.core.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.martodev.atoute.core.data.entity.MessageEntity
import kotlinx.coroutines.flow.Flow

/**
 * DAO pour accéder aux entités Message dans la base de données.
 */
@Dao
interface MessageDao {

    /**
     * Récupère, en temps réel, les messages d'une soirée triés du plus ancien au plus récent.
     */
    @Query("SELECT * FROM messages WHERE partyId = :partyId ORDER BY timestamp ASC")
    fun getMessagesByPartyId(partyId: String): Flow<List<MessageEntity>>

    /**
     * Récupère les messages d'une soirée de manière synchrone (utilisé lors de la synchronisation).
     */
    @Query("SELECT * FROM messages WHERE partyId = :partyId ORDER BY timestamp ASC")
    suspend fun getMessagesByPartyIdSync(partyId: String): List<MessageEntity>

    /**
     * Récupère le dernier message d'une soirée, ou null si la discussion est vide.
     */
    @Query("SELECT * FROM messages WHERE partyId = :partyId ORDER BY timestamp DESC LIMIT 1")
    suspend fun getLastMessageForParty(partyId: String): MessageEntity?

    /**
     * Compte le nombre de messages d'une soirée.
     */
    @Query("SELECT COUNT(*) FROM messages WHERE partyId = :partyId")
    suspend fun getMessageCountForParty(partyId: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: MessageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessages(messages: List<MessageEntity>)

    @Query("DELETE FROM messages WHERE partyId = :partyId")
    suspend fun deleteMessagesByPartyId(partyId: String)
}
