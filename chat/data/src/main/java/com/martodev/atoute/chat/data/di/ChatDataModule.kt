package com.martodev.atoute.chat.data.di

import com.martodev.atoute.chat.data.repository.ChatRepositoryImpl
import com.martodev.atoute.chat.domain.repository.ChatRepository
import org.koin.dsl.module

/**
 * Module Koin pour la couche data du feature Chat.
 *
 * Le repository s'appuie sur les DAOs et le repository Firestore fournis par core:data
 * (databaseModule / networkModule), résolus ici via get().
 */
val chatDataModule = module {
    single<ChatRepository> { ChatRepositoryImpl(get(), get(), get()) }
}
