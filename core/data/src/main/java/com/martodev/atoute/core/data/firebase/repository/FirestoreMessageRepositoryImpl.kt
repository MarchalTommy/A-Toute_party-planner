package com.martodev.atoute.core.data.firebase.repository

import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.martodev.atoute.core.data.firebase.model.FirestoreMessage
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Implémentation de FirestoreMessageRepository.
 * @property firestore Instance de FirebaseFirestore
 */
class FirestoreMessageRepositoryImpl(
    firestore: FirebaseFirestore
) : FirestoreRepositoryImpl<FirestoreMessage>(firestore, FirestoreMessage.COLLECTION_NAME),
    FirestoreMessageRepository {

    override fun documentToModel(document: DocumentSnapshot): FirestoreMessage? {
        if (!document.exists()) return null

        return FirestoreMessage(
            id = document.id,
            event = document.getString(FirestoreMessage.FIELD_EVENT) ?: "",
            author_id = document.getString(FirestoreMessage.FIELD_AUTHOR_ID) ?: "",
            author_name = document.getString(FirestoreMessage.FIELD_AUTHOR_NAME) ?: "",
            content = document.getString(FirestoreMessage.FIELD_CONTENT) ?: "",
            timestamp = document.getTimestamp(FirestoreMessage.FIELD_TIMESTAMP)
        )
    }

    override fun modelToMap(model: FirestoreMessage): Map<String, Any?> {
        return mapOf(
            FirestoreMessage.FIELD_EVENT to model.event,
            FirestoreMessage.FIELD_AUTHOR_ID to model.author_id,
            FirestoreMessage.FIELD_AUTHOR_NAME to model.author_name,
            FirestoreMessage.FIELD_CONTENT to model.content,
            FirestoreMessage.FIELD_TIMESTAMP to (model.timestamp ?: Timestamp.now())
        )
    }

    override fun getModelId(model: FirestoreMessage): String {
        return model.id
    }

    override fun getMessagesByEventId(eventId: String): Flow<List<FirestoreMessage>> = callbackFlow {
        val listenerRegistration = getCollectionReference()
            .whereEqualTo(FirestoreMessage.FIELD_EVENT, eventId)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    close(error)
                    return@addSnapshotListener
                }

                val messages = snapshot?.documents?.mapNotNull { documentToModel(it) } ?: emptyList()
                trySend(messages)
            }

        awaitClose { listenerRegistration.remove() }
    }
}
