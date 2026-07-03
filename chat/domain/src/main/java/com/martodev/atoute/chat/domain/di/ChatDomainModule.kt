package com.martodev.atoute.chat.domain.di

import com.martodev.atoute.chat.domain.usecase.GetConversationsUseCase
import com.martodev.atoute.chat.domain.usecase.GetMessagesUseCase
import com.martodev.atoute.chat.domain.usecase.SendMessageUseCase
import com.martodev.atoute.chat.domain.usecase.SyncMessagesUseCase
import org.koin.dsl.module

/**
 * Module Koin pour la couche domain du feature Chat.
 */
val chatDomainModule = module {

    // Use cases
    factory { GetConversationsUseCase(get()) }
    factory { GetMessagesUseCase(get()) }
    factory { SendMessageUseCase(get()) }
    factory { SyncMessagesUseCase(get()) }
}
