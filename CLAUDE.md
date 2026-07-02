# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

"A Toute" — an Android party-planner app (Kotlin, Jetpack Compose, Material 3). Users create parties, share them via QR code, and collaborate on todo/shopping lists. Offline-first with Firebase sync. Code comments and KDoc are written in French; keep that convention when editing existing files.

## Build & Test Commands

Requires JDK 17. A `google-services.json` must exist in `app/` (it is gitignored) — builds fail without it.

```bash
./gradlew assembleDebug                  # build debug APK
./gradlew installDebug                   # build + install on connected device
./gradlew test                           # all unit tests
./gradlew :home:domain:test              # unit tests for one module
./gradlew :home:domain:test --tests "com.martodev.atoute.home.domain.usecase.GetPriorityTodosUseCaseTest"   # single test class
./gradlew connectedAndroidTest           # instrumented tests (needs device/emulator)
./gradlew lint
```

Dependencies are declared in the version catalog `gradle/libs.versions.toml`.

## Architecture

Multi-module Clean Architecture. Every feature is split into three Gradle modules: `<feature>:domain` (models, repository interfaces, use cases — no Android UI deps), `<feature>:data` (repository implementations), `<feature>:presentation` (Compose screens + ViewModels).

**Active features:** `home`, `party`, `authentication`. The `chat`, `todoList`, `profile`, and `notifications` module trees exist but are empty skeletons (only example tests) and are not registered in the app.

### core:data — shared persistence and sync

- `ATouteDatabase` (Room) with all entities and DAOs lives in `core:data`, shared by every feature. Room schemas are exported to `<module>/schemas` via KSP.
- `firebase/` contains the Firestore layer: `FirestoreEventRepository`, `FirestoreTodoRepository`, `FirestoreToBuyRepository`, `FirestoreUserRepository`, plus `FirestoreSyncManager` (`firebase/sync/`), which reconciles Room ↔ Firestore (pull per event, push local changes).
- The data flow is offline-first: feature repositories (e.g. `home/data/.../PartyRepositoryImpl`) take DAOs plus the `FirestoreSyncManager`; reads come from Room as `Flow`s, writes go to Room and are synced to Firestore.
- `DatabaseInitializer` seeds the database at app startup (called from `ATouteApplication`).

Other core modules: `core:utils` (QR code payload encoding + validation utils), `core:domain` (`CoreUser`), `core:presentation` and `core:network` are currently empty.

### Cross-feature reuse: party adapts home

`party:domain` declares its own `PartyRepository`/`TodoRepository`/`ToBuyRepository` interfaces and models, but `party:data` does not reimplement persistence — it wraps the `home:domain` repositories with adapter classes (`TodoRepositoryAdapter`, `ToBuyRepositoryAdapter`, `PartyRepositoryImpl`) that map between the two features' domain models. Changes to home's repository contracts ripple into these adapters.

### Dependency injection (Koin)

Each feature layer exposes a Koin module (e.g. `homeDataModule`, `partyDomainModule`, `authPresentationModule`); `core:data` provides `networkModule` and `databaseModule`. All are assembled in `ATouteApplication.onCreate` (`app/src/main/java/com/martodev/atoute/ATouteApplication.kt`) — a new module/feature must be registered there to be visible.

### Navigation

- `MainActivity` owns the root `NavHost` with three areas: `auth_graph`, `main_screen`, and the party-detail screen. Start destination depends on `GetCurrentUserUseCase` (Firebase Auth session).
- Feature presentation modules expose an `*Entry` object (`AuthEntry`, `PartyEntry`, `HomeEntry`) containing route constants and `NavGraphBuilder` extension functions — this is the only navigation surface a feature exports.
- `MainScreen` (in `app`) hosts a nested `NavHost` behind the bottom bar with Home / Chats (placeholder) / Profile tabs.

### Authentication

Firebase Auth via `FirebaseAuthDataSource` (anonymous users and email accounts), with user preferences persisted in a DataStore (`UserPreferencesDataStore`). Premium status gates limits enforced by use cases like `CheckPartyLimitUseCase` and `CheckPriorityTodoLimitUseCase`.

### QR code party sharing

Parties are shared/joined via QR codes: encoding in `core:utils` `QrCodeUtils`, generation dialog in `party:presentation` (`QrCodeShareDialog`), scanning in `home:presentation/camera/` (CameraX + ML Kit, with a ZXing fallback).
