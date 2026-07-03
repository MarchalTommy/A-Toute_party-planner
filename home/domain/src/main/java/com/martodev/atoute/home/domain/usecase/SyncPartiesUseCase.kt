package com.martodev.atoute.home.domain.usecase

import com.martodev.atoute.home.domain.repository.PartyRepository

/**
 * Cas d'utilisation pour synchroniser (pull) les parties depuis Firestore vers la base locale.
 *
 * Permet de récupérer les modifications faites par les autres participants (offline-first :
 * l'échec réseau est absorbé par le repository et n'interrompt pas l'appelant).
 */
class SyncPartiesUseCase(
    private val partyRepository: PartyRepository
) {
    /**
     * Déclenche la synchronisation descendante Firestore -> Room.
     */
    suspend operator fun invoke() {
        partyRepository.syncFromRemote()
    }
}
