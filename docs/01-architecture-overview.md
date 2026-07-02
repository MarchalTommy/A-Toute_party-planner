# Architecture Overview

"A Toute" is an Android party-planner app (Kotlin, Jetpack Compose, Material 3) that lets users
create parties, share them via QR code, and collaborate on shared todo/shopping lists. It is
offline-first: Room is the local source of truth and syncs with Firebase (Firestore + Auth) when
a connection is available.

This document covers the app shell (`app/` module), the Gradle module map, the build setup, and
the two cross-cutting conventions every feature follows: navigation via `*Entry` objects and
dependency injection via Koin.

---

## 1. The `app` module

The `app` module is intentionally thin: it owns process startup, the root navigation graph, the
bottom-bar host screen, and the Material 3 theme. All actual feature logic lives in the
feature/core modules described in section 2.

### 1.1 `ATouteApplication.kt` — Koin startup

Source: `app/src/main/java/com/martodev/atoute/ATouteApplication.kt`

`ATouteApplication` is the `Application` subclass. In `onCreate()` it calls `startKoin { ... }`
with `androidLogger(Level.ERROR)`, `androidContext(this)`, and a single `modules(listOf(...))`
call. The modules are listed in this exact order:

1. `networkModule` — Firestore/Firebase Auth instances, `Firestore*Repository` implementations, `FirestoreSyncManager` (all from `core:data`)
2. `databaseModule` — Room database + DAOs (`core:data`)
3. `homeDataModule` — Home feature, data layer
4. `homeDomainModule` — Home feature, domain layer
5. `homePresentationModule` — Home feature, presentation layer
6. `partyDomainModule` — Party feature, domain layer
7. `partyDataModule` — Party feature, data layer
8. `partyPresentationModule` — Party feature, presentation layer
9. `authDomainModule` — Authentication feature, domain layer
10. `authenticationDataModule` — Authentication feature, data layer
11. `authPresentationModule` — Authentication feature, presentation layer

Note the ordering nuance: for `home` the modules are listed data → domain → presentation, while
for `party` and `authentication` they are listed domain → data → presentation. Koin resolves
dependencies lazily via its DSL (`single`/`factory`/`viewModel` blocks capture `get()` calls that
aren't evaluated until first injection), so the *declaration* order across modules does not
matter for correctness — but a new module **must** be added to this list to be visible anywhere
in the app, since this is the only place `startKoin` is called.

After Koin starts, `ATouteApplication` eagerly injects `DatabaseInitializer` (via
`KoinJavaComponent.inject`, to avoid a circular dependency at construction time) and calls
`initDatabase()`, which runs `databaseInitializer.initializeDatabaseIfNeeded(applicationScope)` on
an `IO`-dispatched `CoroutineScope(SupervisorJob() + Dispatchers.IO)`. This seeds the database
with mock data on first run (see `core:data`'s `DatabaseInitializer`).

### 1.2 `MainActivity.kt` — root NavHost

Source: `app/src/main/java/com/martodev/atoute/MainActivity.kt`

`MainActivity` is a `ComponentActivity` that injects `GetCurrentUserUseCase` (from
`authentication:domain`, via `by inject()`) and sets Compose content wrapped in `ATouteTheme` and
a full-size `Surface`.

**Start destination selection:** the current user is collected as Compose state —
`val currentUser by getCurrentUserUseCase().collectAsState(initial = null)` — and the
`NavHost`'s `startDestination` is chosen synchronously from that:

```kotlin
val startDestination = if (currentUser != null) "main_screen" else "auth_graph"
```

This reflects the live Firebase Auth session (anonymous or email account) rather than a static
flag; `GetCurrentUserUseCase` wraps Firebase Auth's current-user state as a `Flow`.

The root `NavHost` declares three destinations/graphs:

| Route | Kind | Contents |
|---|---|---|
| `auth_graph` | nested `navigation()` graph, start = `AuthEntry.Routes.AUTH` | `AuthEntry.authScreens(...)` — on success, navigates to `main_screen` with `popUpTo("auth_graph") { inclusive = true }` |
| `main_screen` | `composable` | Hosts `MainScreen` (the bottom-bar shell, see 1.3). Passes `onNavigateToPartyDetail` (navigates to `PartyEntry.Routes.partyDetail(partyId)`) and `onNavigateToAuth` (navigates back to `auth_graph`, popping `main_screen` inclusively — used for logout) |
| Party detail | `composable`, added via `PartyEntry.partyDetailScreen(...)` | Full-screen party detail, outside the bottom-bar shell. `onBackClick` pops the back stack |

The party-detail screen is deliberately *not* nested inside `MainScreen`'s inner `NavHost` — it's
added directly to the root `NavHost`, so it appears without the bottom navigation bar.

### 1.3 `MainScreen.kt` — bottom-bar nested NavHost

Source: `app/src/main/java/com/martodev/atoute/MainScreen.kt`

`MainScreen` is a `@Composable` taking `onNavigateToPartyDetail: (String) -> Unit` and
`onNavigateToAuth: () -> Unit`. It renders a `Scaffold` with a `bottomBar = { BottomNav(...) }`
and a second, independent `rememberNavController()` driving a nested `NavHost` in the content
slot (`startDestination = Screen.Home.route`).

Three tabs, defined by a sealed class `Screen(route, titleResId, icon)`:

| Tab | Route | Screen shown | Status |
|---|---|---|---|
| `Screen.Home` | `"home"` | `HomeScreen` (from `home:presentation`), `onPartyClick = onNavigateToPartyDetail` | Active |
| `Screen.Chats` | `"chats"` | `ChatPlaceholderScreen()` — local composable showing `"Écran de discussions à implémenter"` | Placeholder — the `chat` module is an empty skeleton (see 2.3) |
| `Screen.Profile` | `"profile"` | `UserPreferencesScreen` (from `authentication:presentation`), `showBackButton = false` | Active, but reuses the Authentication feature's screen — there is no dedicated `profile` feature wired in |

`BottomNav` builds a `NavigationBar` with one `NavigationBarItem` per tab, using standard
back-stack-safe navigation options (`popUpTo(graph.findStartDestination().id) { saveState = true }`,
`launchSingleTop = true`, `restoreState = true`).

### 1.4 `ui/theme/` — Material 3 theme

Directory: `app/src/main/java/com/martodev/atoute/ui/theme/`

- **`Color.kt`** — six raw color constants: `Purple80`/`PurpleGrey80`/`Pink80` (dark scheme) and
  `Purple40`/`PurpleGrey40`/`Pink40` (light scheme). This is the unmodified Compose Material 3
  project template palette — no custom brand colors have been introduced yet.
- **`Theme.kt`** — defines `DarkColorScheme`/`LightColorScheme` (each only overrides `primary`,
  `secondary`, `tertiary`; all other roles use Material 3 defaults) and the `ATouteTheme`
  composable. `ATouteTheme(darkTheme = isSystemInDarkTheme(), dynamicColor = true, content)`
  prefers **dynamic color** (Material You) on API 31+ (`Build.VERSION_CODES.S`), falling back to
  the static `DarkColorScheme`/`LightColorScheme` on older devices or when disabled. Wraps
  `content` in `MaterialTheme(colorScheme, typography = Typography, content)`.
- **`Type.kt`** — a `Typography()` object that only overrides `bodyLarge` (16sp/24sp line
  height/0.5sp letter spacing, default font family/weight); all other type roles fall back to
  Material 3 defaults. Also unmodified from the project template.

---

## 2. Module map (`settings.gradle.kts`)

Source: `settings.gradle.kts`. Root project name: `"A Toute"`.

### 2.1 Full module list

```
:app
:core                    :core:data   :core:domain   :core:presentation   :core:utils   :core:network
:home                     :home:data    :home:domain    :home:presentation
:party                    :party:data   :party:domain   :party:presentation
:authentication           :authentication:data  :authentication:domain  :authentication:presentation
:chat                     :chat:data    :chat:domain    :chat:presentation
:todoList                 :todoList:data :todoList:domain :todoList:presentation
:profile                  :profile:data :profile:domain :profile:presentation
:notifications            :notifications:data :notifications:domain :notifications:presentation
```

### 2.2 The three-layer feature pattern

Every feature (active or skeleton) is split into three Gradle modules with a strict dependency
direction — `presentation` and `data` both depend on `domain`, never the reverse:

| Layer | Contains | Android UI deps? |
|---|---|---|
| `<feature>:domain` | Domain models, repository *interfaces*, use cases | No — pure Kotlin |
| `<feature>:data` | Repository *implementations*, data sources | Yes (Room/DataStore/Firebase clients) |
| `<feature>:presentation` | Compose screens, ViewModels, the `*Entry` nav surface | Yes (Compose) |

Inter-module dependencies observed in each feature's `build.gradle.kts`:

| Module | Depends on (`project(...)`) |
|---|---|
| `home:domain` | `authentication:domain` |
| `home:data` | `home:domain`, `core:data` |
| `home:presentation` | `home:domain` |
| `party:domain` | `authentication:domain` |
| `party:data` | `party:domain`, `core:data`, `home:domain` (wraps Home's repositories — see 2.5) |
| `party:presentation` | `party:domain`, `core:utils` |
| `authentication:domain` | `core:domain` |
| `authentication:data` | `authentication:domain`, `core:domain`, `core:data` |
| `authentication:presentation` | `authentication:domain` |
| `core:data` | `core:domain` |

### 2.3 Active features vs. empty skeletons

**Active** (registered in `settings.gradle.kts`, have real source, and are wired into
`ATouteApplication`'s Koin `modules(...)` list and/or the navigation graphs):

- `home` — party list, priority todos, "to buy" shopping list (36 main `.kt` files)
- `party` — party detail screen, todo/to-buy management for a single party (28 main `.kt` files)
- `authentication` — Firebase Auth (anonymous + email), user preferences, premium status (26 main `.kt` files)

**Empty skeletons** — the module trees exist (`build.gradle.kts`, manifest, `.gitignore`,
`proguard-rules.pro`) and are declared in `settings.gradle.kts`, but each contains **zero**
`src/main` Kotlin files (only default-template `ExampleUnitTest.kt` /
`ExampleInstrumentedTest.kt` stubs) and none of their modules are added to
`ATouteApplication`'s Koin setup or to any `NavHost`:

- `chat` (`chat:data`, `chat:domain`, `chat:presentation`) — the "Discussions" bottom-bar tab is
  currently a hardcoded placeholder composable (`ChatPlaceholderScreen`) in `app`, not backed by
  this module.
- `todoList` (`todoList:data`, `todoList:domain`, `todoList:presentation`) — todos currently live
  inside `home` and `party` instead.
- `profile` (`profile:data`, `profile:domain`, `profile:presentation`) — the "Profile" bottom-bar
  tab currently reuses `authentication:presentation`'s `UserPreferencesScreen` instead.
- `notifications` (`notifications:data`, `notifications:domain`, `notifications:presentation`) —
  no push/local notification wiring exists anywhere in the app yet.

### 2.4 Shared `core` modules

- **`core:data`** — `ATouteDatabase` (Room), all entities/DAOs, exported schemas
  (`<module>/schemas`, via KSP). Also owns the Firestore layer under `firebase/`:
  `FirestoreEventRepository`, `FirestoreTodoRepository`, `FirestoreToBuyRepository`,
  `FirestoreUserRepository`, and `FirestoreSyncManager` (`firebase/sync/`) which reconciles
  Room ↔ Firestore. `DatabaseInitializer` seeds mock data at startup.
- **`core:domain`** — one shared model, `CoreUser` (`core/domain/src/main/java/com/martodev/atoute/core/domain/model/CoreUser.kt`). No other production code.
- **`core:utils`** — `QrCodeUtils` (QR payload encoding) and `ValidationUtils`, both plain Kotlin utilities used by `party:presentation` and `home:presentation`'s camera/QR flows.
- **`core:presentation`, `core:network`** — declared in `settings.gradle.kts` and have module scaffolding, but contain no production source files (empty placeholders), same as the feature skeletons above.

### 2.5 Cross-feature reuse: `party` adapts `home`

`party:domain` declares its *own* `PartyRepository`/`TodoRepository`/`ToBuyRepository`
interfaces and models — but `party:data` does not reimplement persistence for todos/to-buys.
Instead, `party/data/src/main/java/com/martodev/atoute/party/data/di/PartyDataModule.kt` binds
`TodoRepository`/`ToBuyRepository` to `TodoRepositoryAdapter`/`ToBuyRepositoryAdapter`, which wrap
the corresponding `home:domain` repositories and map between the two features' domain models. Only
`PartyRepository` gets a direct `PartyRepositoryImpl` (talking straight to the shared DAOs +
`FirestoreSyncManager`). This means changes to `home`'s repository contracts ripple into these
adapters.

---

## 3. Build setup

### 3.1 Requirements

- **JDK 17** (`sourceCompatibility`/`targetCompatibility` = `JavaVersion.VERSION_17`, Kotlin `jvmTarget = "17"`, set in `app/build.gradle.kts`)
- **`minSdk` 26**, **`targetSdk`/`compileSdk` 35** (`app/build.gradle.kts`)
- **`app/google-services.json`** — required for Firebase; it is listed in `.gitignore` and **the build fails without it**. Obtained by registering an Android app with package `com.martodev.atoute` in a Firebase project (Firestore + Firebase Auth — anonymous and email/password — must be enabled).
- Android Gradle Plugin `8.7.0`, Kotlin `2.1.10`, KSP `2.1.10-1.0.31` (used for Room's annotation processing).

### 3.2 Gradle / test commands

```bash
./gradlew assembleDebug                  # build debug APK
./gradlew installDebug                   # build + install on connected device
./gradlew test                           # all unit tests
./gradlew :home:domain:test              # unit tests for one module
./gradlew :home:domain:test --tests "com.martodev.atoute.home.domain.usecase.GetPriorityTodosUseCaseTest"   # single test class
./gradlew connectedAndroidTest           # instrumented tests (needs device/emulator)
./gradlew lint
```

Per the project README, unit tests exist for the domain/data layers of `authentication`, `home`,
and `party`; the presentation layer (ViewModels, Compose UI) is largely untested, and the
skeleton modules only contain default `ExampleUnitTest`/`ExampleInstrumentedTest` scaffolding.

### 3.3 Version catalog (`gradle/libs.versions.toml`)

Dependencies are centralized in the Gradle version catalog. Key groups:

| Group | Notable libraries | Versions |
|---|---|---|
| **Compose** | `androidx-compose-bom` (BOM), `androidx-ui`, `androidx-ui-graphics`, `androidx-material3`, `androidx-ui-tooling(-preview)`, `activity-compose`, `navigation-compose` | BOM `2025.03.00`, `navigation-compose` `2.8.9`, `activity-compose` `1.10.1` |
| **Room** | `room-runtime`, `room-compiler` (KSP), `room-ktx` | `2.7.0-rc02` |
| **Koin (DI)** | `koin-bom`, `koin-core`, `koin-android`, `koin-androidx-compose`, `koin-androidx-compose-navigation`, `koin-test` | BOM `3.5.6` |
| **Firebase** | `firebase-bom`, `firebase-auth(-ktx)`, `firebase-firestore(-ktx)`, `firebase-analytics`, `firebase-crashlytics(-ndk)` | BOM `33.10.0`; applied via `google-services` plugin `4.4.2` and `firebase-crashlytics-plugin` `3.0.3` |
| **CameraX / ML Kit** | `camerax-core`, `camerax-camera2`, `camerax-lifecycle`, `camerax-view`, `camerax-extensions`; `mlkit-barcode` | CameraX `1.4.1`, ML Kit barcode-scanning `17.3.0` |
| **ZXing** | `zxing-core`, `zxing-android-embedded` | `3.5.2` / `4.3.0` (used as a QR-scan fallback to ML Kit; `app/build.gradle.kts` forces `zxing:core:3.5.2` via `resolutionStrategy`) |
| **Coroutines** | `kotlinx-coroutines-core`, `kotlinx-coroutines` (android), `kotlinx-coroutines-service` (play-services interop), `kotlinx-coroutines-test` | `1.7.3` / `1.9.0` (two separate version refs coexist in the catalog) |
| **Other** | `datastore-preferences`/`datastore-proto` (user preferences), `google-gson`, `kotlinx-serialization-json`, `paging-runtime`/`paging-compose`, `landscapist` (image loading), `rive-android`, `mapbox` + `mapbox-extension`, `accompanist-pager`/`accompanist-permissions`, `play-service-wallet`/`google-pay-compose`, `contentment` | mixed — several (Mapbox, Rive, Wallet, Paging, Landscapist) appear reserved for future use and are not necessarily wired into the active `home`/`party`/`authentication` features |
| **Testing** | `junit`, `androidx-test-ext-junit`, `espresso-core`, `mockito-core`/`mockito-kotlin`, `mockk`, `androidx-arch-core-testing`, `kotlinx-coroutines-test`, `androidx-ui-test-junit4`/`ui-test-manifest` | — |

Gradle plugins declared in the catalog's `[plugins]` block: `androidApplication`, `kotlinAndroid`,
`compose-compiler`, `kotlin-kapt`, `androidLibrary`, `kotlin-serialization`,
`firebase-crashlytics-plugin`, `google-service`, `ksp`. The root `build.gradle.kts` applies
`androidApplication`, `kotlinAndroid`, `compose.compiler`, `androidLibrary`, `ksp`, and
`google.service` as `apply false` (i.e., made available to submodules but only actually applied
where needed — `app/build.gradle.kts` applies `androidApplication`, `kotlinAndroid`,
`compose.compiler`, and `google.service`).

`app/build.gradle.kts` also sets `multiDexEnabled = true` (for zxing-android-embedded) and
excludes `/META-INF/{AL2.0,LGPL2.1}` from packaging.

---

## 4. Navigation architecture: the `*Entry` pattern

Each **active** feature's `presentation` module exposes exactly one `object` named `<Feature>Entry`
— this is documented (in `CLAUDE.md`) as *the only navigation surface a feature exports*. Callers
in `app` (or other features) never reference a feature's internal screens, routes, or ViewModels
directly; they only call into the feature's `*Entry` object.

Each `*Entry` object follows the same shape:

- A nested `object Routes` with route-name string constants (and, where a route takes an
  argument, a helper function to build the concrete route string).
- One or more `NavGraphBuilder` extension functions (e.g. `fun NavGraphBuilder.homeScreen(...)`)
  that add a `composable(...)` (or, for Authentication, a `navigation` sub-graph) to whatever
  `NavHost` the caller is building, obtaining the screen's ViewModel via `koinViewModel()` and
  taking navigation callbacks (`onXxxClick`, `onBackClick`, etc.) as lambda parameters so the
  feature stays decoupled from the caller's `NavController`.

| Entry object | Source | Routes | Exposes |
|---|---|---|---|
| `AuthEntry` | `authentication/presentation/.../AuthEntry.kt` | `Routes.AUTH = "auth"`, `Routes.USER_PREFERENCES = "user_preferences"` | `authScreens(onAuthSuccess, onNavigateToPreferences)` (adds the `AUTH` composable, wrapping `AuthScreen`); `userPreferencesScreen(onNavigateBack)` (adds `UserPreferencesScreen`) |
| `HomeEntry` | `home/presentation/.../HomeEntry.kt` | `Routes.HOME = "home"` | `homeScreen(onNavigateToParty)` — adds `HomeScreen` |
| `PartyEntry` | `party/presentation/.../PartyEntry.kt` | `Routes.PARTY_DETAIL = "party_detail"`, `Routes.PARTY_ID = "partyId"`, `Routes.PARTY_DETAIL_ROUTE = "party_detail/{partyId}"`, `fun partyDetail(partyId) = "party_detail/$partyId"` | `partyDetailScreen(onBackClick)` — adds a `composable` with a required string `partyId` `navArgument`; resolves `PartyDetailViewModel` via `koinViewModel { parametersOf(partyId) }` (a Koin parameterized ViewModel factory) |

Consumers, all in `app`:

- `MainActivity` wires `AuthEntry.authScreens` inside a nested `navigation(route = "auth_graph")`
  block, and `PartyEntry.partyDetailScreen` directly on the root `NavHost`.
- `MainScreen` wires `HomeEntry`'s underlying `HomeScreen` directly (not shown via the
  `homeScreen()` extension in this call site — `MainScreen` constructs `HomeScreen` itself with a
  `koinViewModel()`), and reuses `UserPreferencesScreen` from `authentication:presentation` for
  the Profile tab.

Because each feature only exports routes + a `NavGraphBuilder` extension + callback lambdas,
`app` never needs to know about a feature's internal screen composables, ViewModel constructors,
or Koin qualifiers directly — it only needs the `*Entry` object and Koin registration.

---

## 5. Dependency injection (Koin)

Koin is used uniformly across all three layers of every active feature, plus `core:data`. Every
layer's module lives at `<module>/src/main/java/.../di/*.kt` and is a top-level `val <name>Module = module { ... }`.

### 5.1 All Koin modules

| Module | Source file | Provides |
|---|---|---|
| `networkModule` | `core/data/.../di/NetworkModule.kt` | `Firebase.firestore`, `Firebase.auth`; `FirestoreUserRepository`, `FirestoreEventRepository`, `FirestoreTodoRepository`, `FirestoreToBuyRepository` implementations; `FirestoreSyncManager` |
| `databaseModule` | `core/data/.../di/DatabaseModule.kt` | `ATouteDatabase` singleton (`ATouteDatabase.getInstance(androidContext())`); `PartyDao`, `TodoDao`, `ToBuyDao`, `ParticipantDao`, `UserDao`; `DatabaseInitializer` |
| `homeDataModule` | `home/data/.../di/DataModule.kt` | `PartyRepository`, `TodoRepository`, `ToBuyRepository` implementations (wrap the shared DAOs + `FirestoreSyncManager`) |
| `homeDomainModule` | `home/domain/.../di/DomainModule.kt` | `AuthService` (bound to `InMemoryAuthService`); use cases `GetPartiesUseCase`, `GetPriorityTodosUseCase`, `SavePartyUseCase`, `SaveTodoUseCase`, `UpdateTodoStatusUseCase`, `UpdateTodoPriorityUseCase`, `SaveToBuyUseCase`, `CheckPartyLimitUseCase` |
| `homePresentationModule` | `home/presentation/.../di/PresentationModule.kt` | `HomeViewModel` (Koin `viewModel {}`) |
| `partyDomainModule` | `party/domain/.../di/DomainModule.kt` | Use cases `GetPartyDetailUseCase`, `GetTodosByPartyUseCase`, `GetToBuysByPartyUseCase`, `SaveTodoUseCase`, `SaveToBuyUseCase`, `UpdateTodoPriorityUseCase`, `UpdateTodoStatusUseCase`, `UpdateToBuyStatusUseCase`, `UpdateToBuyPriorityUseCase`, `CheckPriorityTodoLimitUseCase` |
| `partyDataModule` | `party/data/.../di/PartyDataModule.kt` | `PartyRepository` (direct impl); `TodoRepository`/`ToBuyRepository` bound to adapter classes wrapping `home:domain` repositories |
| `partyPresentationModule` | `party/presentation/.../di/PresentationModule.kt` | `PartyDetailViewModel` via a parameterized `viewModel { parameters -> ... }` factory (takes `partyId` as a runtime parameter through `parametersOf`) |
| `authDomainModule` | `authentication/domain/.../di/AuthDomainModule.kt` | Use cases `GetCurrentUserUseCase`, `CreateAnonymousUserUseCase`, `CreateAccountUseCase`, `SignInUseCase`, `SignOutUseCase`, `UpdateUserPreferencesUseCase`, `UpdatePremiumStatusUseCase`, `GetCurrentUserPremiumStatusUseCase` |
| `authenticationDataModule` | `authentication/data/.../di/DataModule.kt` | `IUserPreferencesDataStore` (bound to `UserPreferencesDataStore`, DataStore-backed); `Firebase.auth`; `FirebaseAuthDataSource`; `AuthRepository` (bound to `AuthRepositoryImpl`, which also depends on `UserDao` and `FirestoreSyncManager` from `core:data`) |
| `authPresentationModule` | `authentication/presentation/.../di/AuthPresentationModule.kt` | `AuthViewModel`, `UserPreferencesViewModel` |

All 11 modules above are the complete set assembled in `ATouteApplication.onCreate` (see 1.1) —
there are no other `module { ... }` declarations anywhere in the active source tree. The skeleton
features (`chat`, `todoList`, `profile`, `notifications`) and the empty `core:presentation`/
`core:network` modules define no Koin modules at all, consistent with having no production code.

### 5.2 Patterns used

- **`single { ... }`** for stateful, app-lifetime singletons: the Room database instance, DAOs,
  Firebase client instances, repository implementations, `FirestoreSyncManager`,
  `DatabaseInitializer`.
- **`factory { ... }`** for use cases: every use case across `home`, `party`, and `authentication`
  domain modules is a `factory`, so a fresh instance is created per injection site (use cases here
  are typically small, stateless, single-method classes).
- **`viewModel { ... }`** (from `org.koin.androidx.viewmodel.dsl.viewModel`) for all ViewModels,
  resolved at call sites with `koinViewModel()` inside `*Entry` composables (or directly in
  `MainScreen`/screens). `PartyDetailViewModel` is the one parameterized case, injected with
  `koinViewModel<PartyDetailViewModel> { parametersOf(partyId) }` where `partyId` comes from the
  nav-arg backstack entry.
- **Cross-module `get()` resolution**: feature `data` modules request DAOs and
  `FirestoreSyncManager` (defined in `core:data`'s `databaseModule`/`networkModule`) via plain
  `get()`/`get<Type>()` calls — Koin resolves across module boundaries as long as all modules are
  registered in the same `startKoin` call, which is why every new module must be added to
  `ATouteApplication`'s list.
- **`androidContext()`** is used directly inside module blocks needing a `Context` (Room database
  builder, `UserPreferencesDataStore`, `DatabaseInitializer`), rather than injecting `Context` as
  a constructor parameter.
