package com.martodev.atoute.chat.data.repository

import com.google.firebase.Timestamp
import com.martodev.atoute.chat.domain.model.Conversation
import com.martodev.atoute.chat.domain.model.Message
import com.martodev.atoute.chat.domain.repository.ChatRepository
import com.martodev.atoute.core.data.dao.MessageDao
import com.martodev.atoute.core.data.dao.PartyDao
import com.martodev.atoute.core.data.entity.MessageEntity
import com.martodev.atoute.core.data.firebase.model.FirestoreMessage
import com.martodev.atoute.core.data.firebase.repository.FirestoreMessageRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Implémentation offline-first de [ChatRepository].
 *
 * Les lectures proviennent de Room (source de vérité) ; les écritures sont persistées localement
 * puis poussées vers Firestore. Les échecs réseau sont absorbés pour ne pas bloquer l'utilisateur.
 */
class ChatRepositoryImpl(
    private val messageDao: MessageDao,
    private val partyDao: PartyDao,
    private val firestoreMessageRepository: FirestoreMessageRepository
) : ChatRepository {

    override fun getConversations(): Flow<List<Conversation>> {
        return partyDao.getAllParties().map { parties ->
            parties
                .map { party ->
                    val lastMessage = messageDao.getLastMessageForParty(party.id)
                    val count = messageDao.getMessageCountForParty(party.id)
                    Conversation(
                        partyId = party.id,
                        partyTitle = party.title,
                        color = party.color,
                        lastMessage = lastMessage?.content,
                        lastMessageAuthor = lastMessage?.authorName,
                        lastMessageTime = lastMessage?.timestamp,
                        messageCount = count
                    )
                }
                // Conversations actives d'abord ; celles sans message (date nulle) en dernier
                .sortedWith(
                    compareByDescending { it.lastMessageTime ?: LocalDateTime.MIN }
                )
        }
    }

    override fun getMessages(partyId: String): Flow<List<Message>> {
        return messageDao.getMessagesByPartyId(partyId).map { entities ->
            entities.map { it.toDomainModel() }
        }
    }

    override suspend fun sendMessage(message: Message) {
        // 1. Persistance locale immédiate (l'UI se met à jour via le Flow Room)
        messageDao.insertMessage(message.toEntity())

        // 2. Envoi vers Firestore ; en cas d'échec réseau, Room reste la source de vérité
        try {
            firestoreMessageRepository.saveDocument(message.toFirestore())
        } catch (e: Exception) {
            // Offline-first : l'échec d'envoi est silencieux, le message reste local
        }
    }

    override suspend fun syncMessages(partyId: String) {
        try {
            // getMessagesByEventId expose un listener temps réel : first() prend l'instantané courant
            val firestoreMessages = firestoreMessageRepository.getMessagesByEventId(partyId)
                .catch { emit(emptyList()) }
                .first()

            val localIds = messageDao.getMessagesByPartyIdSync(partyId).map { it.id }.toSet()

            // Les messages sont immuables : on n'insère que ceux absents localement
            val newMessages = firestoreMessages
                .filter { it.id.isNotBlank() && it.id !in localIds }
                .map { it.toEntity(partyId) }

            if (newMessages.isNotEmpty()) {
                messageDao.insertMessages(newMessages)
            }
        } catch (e: Exception) {
            // Offline-first : un échec de synchronisation ne doit pas interrompre l'appelant
        }
    }

    // region Mappers

    private fun MessageEntity.toDomainModel(): Message {
        return Message(
            id = id,
            partyId = partyId,
            authorId = authorId,
            authorName = authorName,
            content = content,
            timestamp = timestamp
        )
    }

    private fun Message.toEntity(): MessageEntity {
        return MessageEntity(
            id = id,
            partyId = partyId,
            authorId = authorId,
            authorName = authorName,
            content = content,
            timestamp = timestamp
        )
    }

    private fun Message.toFirestore(): FirestoreMessage {
        val zoned = timestamp.atZone(ZoneId.systemDefault())
        return FirestoreMessage(
            id = id,
            event = partyId,
            author_id = authorId,
            author_name = authorName,
            content = content,
            timestamp = Timestamp(zoned.toEpochSecond(), zoned.nano)
        )
    }

    private fun FirestoreMessage.toEntity(partyId: String): MessageEntity {
        val localDateTime = timestamp?.let {
            LocalDateTime.ofInstant(
                Instant.ofEpochMilli(it.seconds * 1000 + it.nanoseconds / 1000000),
                ZoneId.systemDefault()
            )
        } ?: LocalDateTime.now()

        return MessageEntity(
            id = id,
            partyId = partyId,
            authorId = author_id,
            authorName = author_name,
            content = content,
            timestamp = localDateTime
        )
    }

    // endregion
}
