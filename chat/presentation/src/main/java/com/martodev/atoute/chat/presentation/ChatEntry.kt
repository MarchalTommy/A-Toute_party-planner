package com.martodev.atoute.chat.presentation

import android.net.Uri
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable

/**
 * Point d'entrée du module Chat, exposant l'écran de discussions et ses routes.
 *
 * Suit la convention `*Entry` de l'application : seule surface de navigation exportée par le
 * feature.
 */
object ChatEntry {

    /**
     * Noms des routes pour la navigation.
     */
    object Routes {
        /** Route de l'onglet "Discussions" dans la barre de navigation principale. */
        const val CHAT = "chats"

        /** Route interne : liste des conversations. */
        const val CONVERSATIONS = "chat_conversations"

        const val ARG_PARTY_ID = "partyId"
        const val ARG_TITLE = "title"

        /** Route interne : discussion d'une soirée. */
        const val THREAD = "chat_thread"
        const val THREAD_ROUTE = "$THREAD/{$ARG_PARTY_ID}?$ARG_TITLE={$ARG_TITLE}"

        /**
         * Construit la route de discussion pour une soirée donnée (titre encodé pour l'URL).
         */
        fun thread(partyId: String, title: String): String {
            return "$THREAD/$partyId?$ARG_TITLE=${Uri.encode(title)}"
        }
    }

    /**
     * Ajoute l'écran de discussions (onglet) au graphe de navigation fourni.
     */
    fun NavGraphBuilder.chatScreen() {
        composable(Routes.CHAT) {
            ChatScreen()
        }
    }
}
