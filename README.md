# A-Toute

**A-Toute** is an Android party-planner app. Users create parties ("soirées"), invite others by sharing a QR code, and collaborate in real time on shared todo lists and shopping ("to buy") lists. It is offline-first: everything works on-device and syncs to the cloud when a connection is available.

> The codebase, comments, and in-app strings are in **French**. This README is in English for a developer audience; keep the French convention when editing existing code and UI text.

---

## Features

- **Parties** — create and manage events, each with its own color and details.
- **Collaborative todo lists** — shared tasks per party, with a priority flag and completion tracking.
- **Shopping lists ("to buy")** — items to bring/buy per party, with priority and status.
- **QR code sharing** — generate a QR code to invite people to a party; join by scanning (CameraX + ML Kit, with a ZXing fallback).
- **Authentication** — Firebase Auth, supporting both anonymous users and email accounts, with per-user preferences.
- **Premium tier** — a premium flag gates limits such as the number of parties and the number of priority todos.
- **Offline-first sync** — local Room database is the source of truth; changes reconcile with Firestore.

---

## Tech Stack

| Area | Choice |
|------|--------|
| Language | Kotlin 2.1.10 |
| UI | Jetpack Compose, Material 3 |
| Architecture | Multi-module Clean Architecture (domain / data / presentation) |
| DI | Koin |
| Local persistence | Room |
| Backend / sync | Firebase (Firestore + Auth) |
| Navigation | Navigation Compose |
| QR / camera | CameraX, ML Kit Barcode, ZXing (fallback) |
| Preferences | Jetpack DataStore |
| Build | Gradle (Kotlin DSL) + version catalog (`gradle/libs.versions.toml`) |

**Requirements:** JDK 17 · `minSdk` 26 · `targetSdk`/`compileSdk` 35.

---

## Architecture

The app follows Clean Architecture split across Gradle modules. Each **feature** is three modules:

- `:<feature>:domain` — models, repository interfaces, use cases (pure Kotlin, no Android UI dependencies)
- `:<feature>:data` — repository implementations
- `:<feature>:presentation` — Compose screens and ViewModels

**Active features:** `home`, `party`, `authentication`.
**Skeleton features (module trees exist but are empty stubs, not wired into the app):** `chat`, `todoList`, `profile`, `notifications`.

### Shared core

- **`:core:data`** — holds the shared Room database (`ATouteDatabase`, all entities + DAOs) used by every feature, plus the Firebase layer (`FirestoreEventRepository`, `FirestoreTodoRepository`, `FirestoreToBuyRepository`, `FirestoreUserRepository`) and `FirestoreSyncManager`, which reconciles Room ↔ Firestore. `DatabaseInitializer` seeds the database on startup.
- **`:core:utils`** — QR-code payload encoding + validation helpers.
- **`:core:domain`** — shared domain models (`CoreUser`).
- **`:core:presentation`, `:core:network`** — currently empty placeholders.

### Notable patterns

- **`party` adapts `home`.** `:party:data` does not reimplement persistence; it wraps the `:home:domain` repositories with adapter classes that map between the two features' domain models. Changes to home's repository contracts ripple into these adapters.
- **DI assembly.** Each layer exposes a Koin module (e.g. `homeDataModule`, `partyDomainModule`). All modules are registered in `ATouteApplication.onCreate`; a new feature must be added there to be visible.
- **Navigation.** `MainActivity` owns the root `NavHost` (`auth_graph` → `main_screen` → party detail). Each feature presentation module exposes an `*Entry` object (`AuthEntry`, `PartyEntry`, `HomeEntry`) with route constants and `NavGraphBuilder` extensions — the only navigation surface a feature exports. `MainScreen` hosts a nested `NavHost` behind the bottom bar (Home / Chats / Profile).

---

## Getting Started

### Prerequisites

- JDK 17
- Android Studio (latest stable) or the Android SDK with `compileSdk` 35
- A Firebase project

### Setup

1. Clone the repository.
2. Create a Firebase project and add an Android app with the package name `com.martodev.atoute`.
3. Download the generated **`google-services.json`** and place it in **`app/`**. This file is gitignored and the build **will fail without it**.
4. Enable **Firestore** and **Firebase Authentication** (anonymous + email/password) in the Firebase console.
5. Let Android Studio sync Gradle, then build/run.

### Common commands

```bash
./gradlew assembleDebug                 # build debug APK
./gradlew installDebug                  # build + install on a connected device
./gradlew test                          # all unit tests
./gradlew :home:domain:test             # unit tests for a single module
./gradlew connectedAndroidTest          # instrumented tests (needs a device/emulator)
./gradlew lint                          # Android lint
```

Run a single test class:

```bash
./gradlew :home:domain:test --tests "com.martodev.atoute.home.domain.usecase.GetPriorityTodosUseCaseTest"
```

---

## Testing

Unit tests exist for the **domain** and **data** layers of `authentication`, `home`, and `party` (use cases, repositories, and adapters). Some `androidTest` suites (Room DAOs, DataStore) are real; the per-module `ExampleUnitTest` / `ExampleInstrumentedTest` files are default scaffolding placeholders. The **presentation** layer (ViewModels, Compose UI) is largely untested.

---

## Project Status & Roadmap

This is a **work in progress**, not yet production-ready. The core flow (auth → create/join party → collaborate on lists) works, but several features are stubbed and important release-hardening steps are outstanding.

### Missing / incomplete features

- [ ] **Chat / Discussions** — the bottom-bar "Discussions" tab is a placeholder ("Écran de discussions à implémenter"); the `:chat` module tree is an empty skeleton.
- [ ] **Dedicated Profile feature** — the Profile tab currently reuses `authentication`'s `UserPreferencesScreen`; the `:profile` module tree is an empty skeleton.
- [ ] **Notifications** — the `:notifications` module tree is an empty skeleton (no push/local notifications, no FCM wiring).
- [ ] **Standalone Todo list feature** — the `:todoList` module tree is empty (todos currently live inside `home`/`party`).
- [ ] Wire the empty skeleton modules into `settings.gradle.kts`/`ATouteApplication` once implemented, or remove them to reduce noise.

### Before production

- [ ] **Remove/gate mock seed data** — `DatabaseInitializer` populates the DB with mock data on startup; this must be disabled for release builds.
- [ ] **Enable release shrinking/obfuscation** — every module's `release` build type has `isMinifyEnabled = false`; enable R8/ProGuard and verify the `proguard-rules.pro` keep rules.
- [ ] **Add release signing config** — no release `signingConfig` is defined; create a keystore and configure signing (kept out of version control).
- [ ] **Bump version metadata** — `versionCode`/`versionName` are still `1` / `"1.0"`.
- [ ] **Crash reporting** — Crashlytics is present in the version catalog but not applied/initialized; wire it up (or drop the dependency).
- [ ] **Firestore Security Rules** — define and commit production security rules; do not ship in test/open mode.
- [ ] **Clean up the manifest** — the `INTERNET` permission is declared twice in `app/src/main/AndroidManifest.xml`.
- [ ] **Presentation-layer tests** — add coverage for ViewModels and key Compose screens.
- [ ] **CI** — no continuous integration is configured; add a pipeline to run `test` + `lint` (and ideally `assembleDebug`) on push/PR.
- [ ] **Internationalization** — UI strings are French-only; add locale support if targeting non-French markets.
- [ ] **Store readiness** — app icon/branding review, privacy policy, Play Store listing assets, and a data-safety declaration (camera + account data).
- [ ] **Accessibility & QA pass** — content descriptions, dynamic font sizes, and manual QA on the camera/QR and sync flows across devices.

---

## License

No license file is currently present in the repository.
