package com.martodev.atoute.core.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.martodev.atoute.core.data.dao.MessageDao
import com.martodev.atoute.core.data.dao.ParticipantDao
import com.martodev.atoute.core.data.dao.PartyDao
import com.martodev.atoute.core.data.dao.ToBuyDao
import com.martodev.atoute.core.data.dao.TodoDao
import com.martodev.atoute.core.data.dao.UserDao
import com.martodev.atoute.core.data.entity.MessageEntity
import com.martodev.atoute.core.data.entity.ParticipantEntity
import com.martodev.atoute.core.data.entity.PartyEntity
import com.martodev.atoute.core.data.entity.ToBuyEntity
import com.martodev.atoute.core.data.entity.TodoEntity
import com.martodev.atoute.core.data.entity.UserEntity
import com.martodev.atoute.core.data.util.DateConverters

/**
 * Base de données Room pour l'application A-Toute
 */
@Database(
    entities = [
        PartyEntity::class,
        ParticipantEntity::class,
        TodoEntity::class,
        ToBuyEntity::class,
        UserEntity::class,
        MessageEntity::class
    ],
    version = 4,
    exportSchema = true
)
@TypeConverters(DateConverters::class)
abstract class ATouteDatabase : RoomDatabase() {

    abstract fun partyDao(): PartyDao
    abstract fun todoDao(): TodoDao
    abstract fun toBuyDao(): ToBuyDao
    abstract fun participantDao(): ParticipantDao
    abstract fun userDao(): UserDao
    abstract fun messageDao(): MessageDao
    
    companion object {
        private const val DATABASE_NAME = "atoute_db"
        
        /**
         * Migration de la version 1 à 2 :
         * Ajout des colonnes todoCount et completedTodoCount à la table parties
         */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Ajouter les colonnes todoCount et completedTodoCount à la table parties
                database.execSQL("ALTER TABLE parties ADD COLUMN todoCount INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE parties ADD COLUMN completedTodoCount INTEGER NOT NULL DEFAULT 0")
            }
        }
        
        /**
         * Migration de la version 2 à 3 :
         * Ajout de la table users pour intégrer les utilisateurs
         */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // Création de la table users
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS users (
                        id TEXT NOT NULL PRIMARY KEY,
                        username TEXT NOT NULL,
                        email TEXT,
                        isPremium INTEGER NOT NULL,
                        drinksAlcohol INTEGER NOT NULL,
                        isHalal INTEGER NOT NULL,
                        isVegetarian INTEGER NOT NULL,
                        isVegan INTEGER NOT NULL,
                        allergies TEXT NOT NULL
                    )
                    """
                )
            }
        }
        
        /**
         * Migration de la version 3 à 4 :
         * Ajout de la table messages pour la fonctionnalité de discussions (chat).
         *
         * Le schéma reproduit exactement celui généré par Room pour MessageEntity
         * (clé étrangère vers parties avec suppression en cascade + index sur partyId).
         */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `messages` (
                        `id` TEXT NOT NULL,
                        `partyId` TEXT NOT NULL,
                        `authorId` TEXT NOT NULL,
                        `authorName` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `timestamp` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`partyId`) REFERENCES `parties`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_messages_partyId` ON `messages` (`partyId`)"
                )
            }
        }

        @Volatile
        private var instance: ATouteDatabase? = null
        
        fun getInstance(context: Context): ATouteDatabase {
            return instance ?: synchronized(this) {
                instance ?: buildDatabase(context).also { instance = it }
            }
        }
        
        private fun buildDatabase(context: Context): ATouteDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                ATouteDatabase::class.java,
                DATABASE_NAME
            )
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
            .build()
        }
    }
} 