package com.martodev.atoute.core.data.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.TypeConverters
import com.martodev.atoute.core.data.util.DateConverters
import java.time.LocalDateTime

/**
 * Entité Room représentant un message de discussion rattaché à une soirée (Party).
 *
 * Les messages sont supprimés automatiquement (CASCADE) lorsque la soirée parente est supprimée.
 */
@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = PartyEntity::class,
            parentColumns = ["id"],
            childColumns = ["partyId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index("partyId")
    ]
)
@TypeConverters(DateConverters::class)
data class MessageEntity(
    @PrimaryKey
    val id: String,
    val partyId: String,
    val authorId: String,
    val authorName: String,
    val content: String,
    val timestamp: LocalDateTime
)
