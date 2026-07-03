package com.martodev.atoute.chat.presentation

import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.martodev.atoute.chat.presentation.screen.ChatThreadScreen
import com.martodev.atoute.chat.presentation.screen.ConversationsScreen
import com.martodev.atoute.chat.presentation.viewmodel.ChatThreadViewModel
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * Écran racine du feature Chat, affiché dans l'onglet "Discussions".
 *
 * Gère sa propre navigation interne entre la liste des conversations et la discussion d'une
 * soirée, afin de rester autonome vis-à-vis du NavHost parent (comme les autres onglets).
 */
@Composable
fun ChatScreen() {
    val navController = rememberNavController()

    NavHost(
        navController = navController,
        startDestination = ChatEntry.Routes.CONVERSATIONS
    ) {
        // Liste des conversations
        composable(ChatEntry.Routes.CONVERSATIONS) {
            ConversationsScreen(
                viewModel = koinViewModel(),
                onConversationClick = { conversation ->
                    navController.navigate(
                        ChatEntry.Routes.thread(conversation.partyId, conversation.partyTitle)
                    )
                }
            )
        }

        // Discussion d'une soirée
        composable(
            route = ChatEntry.Routes.THREAD_ROUTE,
            arguments = listOf(
                navArgument(ChatEntry.Routes.ARG_PARTY_ID) {
                    type = NavType.StringType
                },
                navArgument(ChatEntry.Routes.ARG_TITLE) {
                    type = NavType.StringType
                    defaultValue = ""
                }
            )
        ) { backStackEntry ->
            val partyId = backStackEntry.arguments?.getString(ChatEntry.Routes.ARG_PARTY_ID).orEmpty()
            // Navigation décode déjà l'argument (encodé dans Routes.thread)
            val title = backStackEntry.arguments?.getString(ChatEntry.Routes.ARG_TITLE).orEmpty()

            if (partyId.isNotEmpty()) {
                ChatThreadScreen(
                    viewModel = koinViewModel<ChatThreadViewModel> { parametersOf(partyId) },
                    partyTitle = title,
                    onBackClick = { navController.popBackStack() }
                )
            }
        }
    }
}
