package com.martodev.atoute.chat.presentation.di

import com.martodev.atoute.chat.presentation.viewmodel.ChatThreadViewModel
import com.martodev.atoute.chat.presentation.viewmodel.ConversationsViewModel
import org.koin.androidx.viewmodel.dsl.viewModel
import org.koin.dsl.module

/**
 * Module Koin pour la couche présentation du feature Chat.
 */
val chatPresentationModule = module {

    // Liste des conversations
    viewModel { ConversationsViewModel(get()) }

    // Discussion d'une soirée (paramétrée par partyId, comme PartyDetailViewModel)
    viewModel { parameters ->
        ChatThreadViewModel(
            partyId = parameters.get(),
            getMessagesUseCase = get(),
            sendMessageUseCase = get(),
            syncMessagesUseCase = get(),
            getCurrentUserUseCase = get()
        )
    }
}
