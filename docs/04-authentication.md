# Authentication

The `authentication` feature owns sign-in/sign-up, session state, and per-user
preferences (diet, allergies, premium flag). Like the other features it is
split into three Gradle modules — `authentication:domain`,
`authentication:data`, `authentication:presentation` — wired together and
into the app via Koin (`authDomainModule`, `authenticationDataModule`,
`authPresentationModule`, registered in
`app/src/main/java/com/martodev/atoute/ATouteApplication.kt`).

Backing services: **Firebase Auth** (anonymous + email/password accounts),
**Jetpack DataStore** (`user_preferences`, local-only session bookkeeping),
and the shared Room database in `core:data` (`UserDao` / `UserEntity`,
declared in `core:data`, not in this feature).

## 1. Domain layer (`authentication/domain`)

### Models

| Model | File | Purpose |
|---|---|---|
| `User` | `authentication/domain/src/main/java/.../model/User.kt` | Domain user: `id`, `username`, `email?`, `isPremium`, `preferences`. Has `User.fromDomainModel(User): CoreUser` and an extension `CoreUser.toDomainModel(): User` to convert to/from the shared `core:domain` `CoreUser` (`core/domain/src/main/java/.../model/CoreUser.kt`), which is the type actually persisted via `UserDao`. |
| `UserPreferences` | `authentication/domain/src/main/java/.../model/UserPreferences.kt` | `drinksAlcohol` (default `true`), `isHalal`, `isVegetarian`, `isVegan` (all default `false`), `hasAllergies: List<String>`. |
| `AuthResult` | `authentication/domain/src/main/java/.../model/AuthResult.kt` | Sealed result type: `Success(user: User)` / `Error(message: String)`, returned by every auth operation instead of throwing. |

### `AuthRepository` (interface)

`authentication/domain/src/main/java/.../repository/AuthRepository.kt` declares:

- `getCurrentUser(): Flow<User?>`
- `suspend fun createAnonymousUser(username: String): AuthResult`
- `suspend fun createAccount(username: String, email: String, password: String): AuthResult`
- `suspend fun signIn(email: String, password: String): AuthResult`
- `suspend fun signOut()`
- `suspend fun updateUserPreferences(userId: String, preferences: UserPreferences): AuthResult`
- `suspend fun updatePremiumStatus(userId: String, isPremium: Boolean): AuthResult`

Implemented by `AuthRepositoryImpl` in the data module (section 2).

### Use cases

All live in `authentication/domain/src/main/java/.../usecase/`. Each wraps a
single `AuthRepository` call and adds input validation before delegating.

| Use case | Inputs | Output | Business rule |
|---|---|---|---|
| `GetCurrentUserUseCase` | — | `Flow<User?>` | Pass-through to `authRepository.getCurrentUser()`. Emits `null` when signed out. |
| `CreateAnonymousUserUseCase` | `username: String` | `AuthResult` | Rejects a blank username (`"Le pseudo ne peut pas être vide"`), otherwise delegates. |
| `CreateAccountUseCase` | `username`, `email`, `password` | `AuthResult` | Validates: username not blank, email not blank and matches `^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,6}$`, password length ≥ 6. Returns a French `AuthResult.Error` for the first rule violated, otherwise delegates. |
| `SignInUseCase` | `email`, `password` | `AuthResult` | Rejects blank email or blank password, otherwise delegates. |
| `SignOutUseCase` | — | `Unit` | Pass-through to `authRepository.signOut()`. |
| `UpdateUserPreferencesUseCase` | `userId`, `preferences: UserPreferences` | `AuthResult` | Rejects a blank `userId`, otherwise delegates. |
| `UpdatePremiumStatusUseCase` | `userId`, `isPremium: Boolean` | `AuthResult` | Rejects a blank `userId`, otherwise delegates. |
| `GetCurrentUserPremiumStatusUseCase` | — | `Flow<Boolean>` | Maps `getCurrentUser()`; emits `true` only if a user exists **and** `user.isPremium == true` (`null` user → `false`). This is the single source of truth other features read for gating (see §4). |

DI: `authentication/domain/src/main/java/.../di/AuthDomainModule.kt`
(`authDomainModule`) registers all eight use cases as Koin `factory`s.

## 2. Data layer (`authentication/data`)

### `FirebaseAuthDataSource` / `FirebaseAuthDataSourceImpl`

`authentication/data/src/main/java/.../datasource/FirebaseAuthDataSource.kt`
declares the Firebase-facing contract (`getCurrentUser`, `createAnonymousUser`,
`createAccount`, `signIn`, `signOut`, `updateUserProfile`).

`FirebaseAuthDataSourceImpl` (same package) wraps `FirebaseAuth` directly:

- **`getCurrentUser()`** — a `callbackFlow` around `FirebaseAuth.AuthStateListener`; emits the mapped `User` (or `null`) both on registration and on every subsequent auth-state change.
- **`createAnonymousUser(username)`** — calls `auth.signInAnonymously()`, saves `username` to `IUserPreferencesDataStore` immediately, then calls `updateProfile` on the `FirebaseUser` to set `displayName`, reloads the user, and re-checks `displayName` was actually applied (retries once, logging via `println` if it still doesn't stick — there is no real crash-safe fallback beyond relying on the locally stored name).
- **`createAccount(username, email, password)`** — `auth.createUserWithEmailAndPassword(...)`, then `updateProfile(displayName = username)`, then saves the username locally.
- **`signIn(email, password)`** — `auth.signInWithEmailAndPassword(...)`; saves `displayName ?: email.substringBefore('@')` locally. On failure, maps common Firebase error substrings ("no user record", "password is invalid", "blocked all requests"/"network error", "too many unsuccessful login attempts") to French user-facing messages, falling back to a generic message otherwise.
- **`signOut()`** — `auth.signOut()` then `userPreferencesDataStore.clearCurrentUser()`.
- **`updateUserProfile(userId, username?)`** — verifies `userId` matches `auth.currentUser.uid`, then updates `displayName` via `UserProfileChangeRequest` and mirrors it into the local `IUserPreferencesDataStore`.
- **`FirebaseUser.toDomainModel()`** (private mapper) — resolves the display name with a priority order: locally stored name (only for anonymous users, since Firebase doesn't reliably persist `displayName` for them) → Firebase `displayName` → email local-part → `"Utilisateur anonyme"`. Always returns `isPremium = false` and default `UserPreferences()` — premium/preferences are attached later by `AuthRepositoryImpl` from the local Room `UserEntity`, not by this data source.

**Note on anonymous → email upgrade:** there is no Firebase account-linking call
(no `EmailAuthProvider.getCredential` / `firebaseUser.linkWithCredential(...)`)
anywhere in this data source or in `AuthRepositoryImpl`. "Creating an account"
while signed in anonymously simply calls
`auth.createUserWithEmailAndPassword`, which is an independent, new Firebase
account — the old anonymous UID and its data are not merged into it. The
anonymous user's data instead gets deleted on sign-out (see below), which is
the app's actual strategy for anonymous-session cleanup rather than upgrade.

### `IUserPreferencesDataStore` / `UserPreferencesDataStore`

`authentication/data/src/main/java/.../datasource/IUserPreferencesDataStore.kt`
declares the local session store contract; `UserPreferencesDataStore` (same
package) implements it with Jetpack DataStore (`Preferences`), file
`user_preferences`, built with `PreferenceDataStoreFactory.create(...)`,
`ReplaceFileCorruptionHandler { emptyPreferences() }`, and a
`SharedPreferencesMigration` for legacy data. Note this DataStore only
persists lightweight session bookkeeping — **not** diet/allergy/premium
preferences, which live in Room (`UserEntity`, in `core:data`).

Three string keys are persisted:

| Key | Purpose |
|---|---|
| `current_user_id` | The signed-in user's UID. |
| `last_logged_in_user_id` | The UID of whoever was last signed in, kept after sign-out. |
| `user_name` | The signed-in user's display name (used mainly for anonymous users, whose `displayName` Firebase doesn't reliably persist). |

Key methods:
- `saveCurrentUserId` / `getCurrentUserId` / `saveCurrentUserName` / `getCurrentUserName` / `getCurrentUserNameSync` (blocking, used by the data source's Firebase→domain mapper).
- `savePreviousUserId` / `getPreviousUserId` — read by `AuthRepositoryImpl.signIn` (see below); note `savePreviousUserId` itself is never called directly anywhere in the main source — `last_logged_in_user_id` is instead populated as a side effect of `clearCurrentUser()`.
- **`clearCurrentUser()`** — this is the crux of the "keep preferences if the same user reconnects" fix: it reads the current `current_user_id`, writes it into `last_logged_in_user_id`, then removes `current_user_id` and `user_name`. It deliberately does **not** touch Room, so the `UserEntity` (diet/allergy/premium data) survives a sign-out.
- **`clearAll()`** — wipes every DataStore key. Called only from `AuthRepositoryImpl.cleanupUserData()`, itself only invoked when `signIn` detects the newly signed-in user's UID differs from `last_logged_in_user_id`.

### `AuthRepositoryImpl`

`authentication/data/src/main/java/.../repository/AuthRepositoryImpl.kt`
implements `AuthRepository`, composing `FirebaseAuthDataSource`, the shared
`UserDao` (Room, `core:data`), `IUserPreferencesDataStore`, `FirebaseAuth`,
`FirestoreUserRepository`, and `FirestoreSyncManager`.

- **`getCurrentUser()`** — maps `firebaseAuthDataSource.getCurrentUser()`; if a Firebase user exists, looks up the matching `UserEntity` in Room by `id` and overlays its `preferences`/`isPremium` onto the Firebase-derived `User` (Firebase itself doesn't know about diet/allergy/premium). If no local `UserEntity` exists yet, one is created via `saveUserPreferences(userId)` with all-default preferences.
- **`createAnonymousUser(username)`** — signs in anonymously via `FirebaseAuth` directly (not through `FirebaseAuthDataSource`), inserts a default `UserEntity` into Room, creates a matching `FirestoreUser` document (`displayName`, no email, empty `events`), pushes it via `syncManager.pushLocalChanges()`, and records the UID/username in the local DataStore.
- **`createAccount(username, email, password)`** — delegates to `firebaseAuthDataSource.createAccount(...)`. On success: seeds a default `UserEntity`/`UserPreferences` via `saveUserPreferences`, and if no Firestore user document exists yet for that UID, creates one (`displayName`, `email`, empty `events`) and pushes it. Returns the user with default preferences attached.
- **`signIn(email, password)`** — delegates to `firebaseAuthDataSource.signIn(...)`. This is where the sign-out preference-retention rule is enforced on the way back in:
  1. Reads `previousUserId` from the DataStore (`last_logged_in_user_id`, i.e. whoever signed out last).
  2. **If the newly signed-in user's ID differs from `previousUserId`**, it explicitly deletes `previousUserId`'s row from `UserDao` and calls `cleanupUserData()` (`DataStore.clearAll()`) — i.e. a different account's local preferences are purged.
  3. If the signed-in user has no `UserEntity` yet, seeds a default one.
  4. Otherwise (existing local entity — including the "same user reconnecting" case, since that row was never deleted), returns the Firebase-derived `User` with `preferences`/`isPremium` copied over from the existing `UserEntity`.

  Net effect: **preferences survive sign-out only for the specific user who
  signs back in next**; signing in as anyone else wipes the previous local
  user's Room row and clears the whole DataStore.
- **`signOut()`** — checks if the current Firebase user `isAnonymous`; if so, deletes their Firestore document and deletes the Firebase Auth account outright (anonymous sessions are treated as disposable — signing out destroys them server-side, not just locally). Then always calls `firebaseAuthDataSource.signOut()` (Firebase sign-out) and `userPreferencesDataStore.clearCurrentUser()` (moves `current_user_id` → `last_logged_in_user_id`, per above). Note: the local Room `UserEntity` for a non-anonymous user is **not** deleted here — it's only removed later, in `signIn`, if a *different* user subsequently signs in.
- **`updateUserPreferences(userId, preferences)`** — upserts the `UserEntity` (creating one with blank `username`/`email` if none exists — those get backfilled from Firebase on the next `getCurrentUser()` read... in practice they're never proactively backfilled, so a freshly-created row can persist blank `username`/`email` until a real update touches those fields), then returns the current Firebase user with the new `preferences` attached.
- **`updatePremiumStatus(userId, isPremium)`** — same upsert pattern, isolated to the `isPremium` column.

### DI (`DataModule.kt`)

`authentication/data/src/main/java/.../di/DataModule.kt` (`authenticationDataModule`):
- `single<IUserPreferencesDataStore> { UserPreferencesDataStore(androidContext()) }`
- `single { Firebase.auth }`
- `single<FirebaseAuthDataSource> { FirebaseAuthDataSourceImpl(get(), get()) }`
- `single<AuthRepository> { AuthRepositoryImpl(firebaseAuthDataSource = get(), userDao = get(), userPreferencesDataStore = get(), auth = get(), userRepository = get(), syncManager = get(), context = androidContext()) }`

`UserDao`, the Room database, `FirestoreUserRepository`, and
`FirestoreSyncManager` are all provided elsewhere (`core:data`'s
`databaseModule`/`networkModule`), consistent with the "core:data owns
persistence + sync" architecture described in `CLAUDE.md`.

## 3. Presentation layer (`authentication/presentation`)

### Navigation (`AuthEntry.kt`)

`authentication/presentation/src/main/java/.../AuthEntry.kt` exposes:

- `AuthEntry.Routes.AUTH = "auth"`, `AuthEntry.Routes.USER_PREFERENCES = "user_preferences"`.
- `NavGraphBuilder.authScreens(onAuthSuccess, onNavigateToPreferences)` — registers `AuthScreen` at `Routes.AUTH`.
- `NavGraphBuilder.userPreferencesScreen(onNavigateBack)` — registers `UserPreferencesScreen` at `Routes.USER_PREFERENCES` (this route is not currently wired into the app's NavHost — see below).

Wired into the root `NavHost` in `app/src/main/java/com/martodev/atoute/MainActivity.kt`:
- Start destination is chosen by reading `GetCurrentUserUseCase()` as state: `"main_screen"` if a user is present, else `"auth_graph"`.
- `"auth_graph"` is a nested `navigation(startDestination = AuthEntry.Routes.AUTH, route = "auth_graph")` wrapping `authScreens(...)`. `onAuthSuccess` navigates to `"main_screen"` with `popUpTo("auth_graph") { inclusive = true }`. `onNavigateToPreferences` is wired to a no-op (`{ }`) — the comment in code notes the standalone preferences-entry button was removed, but the callback parameter was kept for compatibility.
- `"main_screen"` hosts `MainScreen` (in `app`), which owns its own nested `NavHost` behind a bottom bar with three tabs: Home, Chats (placeholder), and **Profile**, where `Screen.Profile` renders `UserPreferencesScreen(onNavigateBack = { navController.navigateUp() }, showBackButton = false)` directly — this is how users actually reach preferences/premium/sign-out in practice, not via `AuthEntry.Routes.USER_PREFERENCES`.
- `MainScreen` accepts an `onNavigateToAuth` callback (intended for post-sign-out redirection back to `"auth_graph"`, with `popUpTo("main_screen") { inclusive = true }`), but it is **not currently invoked anywhere inside `MainScreen.kt`** — sign-out from the Profile tab updates `UserPreferencesViewModel`'s local state only; there is no explicit navigation back to the auth graph after sign-out today.

DI: `authentication/presentation/src/main/java/.../di/AuthPresentationModule.kt`
(`authPresentationModule`) registers `AuthViewModel` and
`UserPreferencesViewModel` as Koin `viewModel`s.

### `AuthViewModel` / `AuthScreen`

`AuthState(isLoading, user, error)`. On `init`, collects `GetCurrentUserUseCase()`
into `state.user`. Exposes `createAnonymousUser`, `createAccount`, `signIn`,
`signOut`, `clearError` — each sets `isLoading = true`, calls the matching use
case, and maps `AuthResult.Success`/`Error` back into `state`.

`AuthScreen` (`authentication/presentation/src/main/java/.../screen/AuthScreen.kt`)
is a single screen with a local (non-persisted) `AuthMode` enum — `ANONYMOUS`,
`SIGN_UP`, `SIGN_IN` — toggled by buttons, not separate routes:

- **ANONYMOUS** ("Accès rapide") — just a pseudo field + "Continuer sans compte" button calling `createAnonymousUser(username)`.
- **SIGN_UP** ("Créer un compte") — pseudo + email + password fields, "Créer un compte" button calling `createAccount(...)`.
- **SIGN_IN** ("Connexion") — email + password fields, "Se connecter" button calling `signIn(...)`.

A `LaunchedEffect(state.user)` triggers `onAuthSuccess()` as soon as `state.user`
becomes non-null. A `LaunchedEffect(state.error)` exists but its body is a
placeholder comment (`// Afficher un message d'erreur (à implémenter)`) — auth
errors are not currently surfaced to the user on this screen. A full-screen
`CircularProgressIndicator` overlays the form while `state.isLoading`.

### `UserPreferencesViewModel` / `UserPreferencesScreen`

`UserPreferencesState(isLoading, user, preferences, error)`. On `init`, collects
`GetCurrentUserUseCase()`, syncing both `user` and `preferences` (falling back
to a default `UserPreferences()` when signed out).

- `updatePreferences(preferences)` — optimistically updates UI state immediately, then calls `UpdateUserPreferencesUseCase`; requires a non-blank user id (logs an error and bails otherwise — comment flags this should never happen). Individual setters (`updateDrinksAlcohol`, `updateIsHalal`, `updateIsVegetarian`, `updateIsVegan`, `addAllergy`, `removeAllergy`) all funnel through this.
- `updatePremiumStatus(isPremium)` — optimistic UI update, then calls `UpdatePremiumStatusUseCase`; reverts the optimistic flip on error or missing user id.
- `signOut()` — calls `SignOutUseCase`, resets `user = null` and `preferences = UserPreferences()` in local state.

`UserPreferencesScreen`
(`authentication/presentation/src/main/java/.../screen/UserPreferencesScreen.kt`),
reachable as the bottom-bar "Profile" tab, renders:

1. A welcome card ("Bonjour, {username}"), with an extra "Vous êtes connecté
   en mode anonyme" line when `isAnonymousUser` (`isUserLoggedIn && user.email == null`).
2. A dietary-preferences card (alcohol / halal / vegetarian / vegan toggles).
3. An allergies card (add/remove free-text allergy tags).
4. **A premium card — hidden entirely for anonymous users** (`if (!isAnonymousUser)`).
   - If not logged in: a static "Connectez-vous pour accéder aux fonctionnalités premium" message.
   - If logged in: a `Switch` bound to `state.user?.isPremium`, calling `viewModel.updatePremiumStatus(it)`. This switch is effectively a **debug/manual toggle** — there's no billing/purchase flow behind it; toggling it directly flips the Room `isPremium` column via `UpdatePremiumStatusUseCase`.
   - When premium is on, shows a "Vous bénéficiez des fonctionnalités premium !" banner; otherwise an upsell line.
5. A floating action button: "Se connecter" (navigates back to auth) when logged out; "Se déconnecter" when logged in. For anonymous users this opens a confirmation `AlertDialog` warning that all data (events, preferences) will be permanently lost before calling `signOut()` — consistent with `AuthRepositoryImpl.signOut()` actually deleting the anonymous Firestore document and Firebase account. Non-anonymous users sign out immediately with no confirmation.

### `AuthTextField`

`authentication/presentation/src/main/java/.../components/AuthTextField.kt` — a
reusable `OutlinedTextField` wrapper (`value`, `onValueChange`, `label`,
`placeholder`, `isPassword`, `keyboardType`, `imeAction`, `onImeAction`) with a
built-in show/hide toggle for password fields. Note `AuthScreen.kt` does not
actually use this component — it builds its `OutlinedTextField`s inline; only
`isPassword`-aware password-visibility toggling is exclusive to
`AuthTextField`, unused elsewhere in this feature today.

## 4. Premium/free-tier gating

Premium status is a single boolean, `User.isPremium` / `UserEntity.isPremium`
(Room, `core:data`), toggled only via `UpdatePremiumStatusUseCase` — currently
exposed to end users solely through the manual `Switch` in
`UserPreferencesScreen` (no payment/store integration in this codebase).

Other features read it exclusively through
**`GetCurrentUserPremiumStatusUseCase`** (`authentication:domain`), never by
querying `AuthRepository`/`UserDao` directly:

- **`CheckPartyLimitUseCase`** (`home/domain/src/main/java/.../usecase/CheckPartyLimitUseCase.kt`) — combines `PartyRepository.getAllParties()` with `GetCurrentUserPremiumStatusUseCase()`. Premium users always pass; non-premium users are capped at `NON_PREMIUM_PARTY_LIMIT = 3` simultaneous parties. Offers both a `Flow<Boolean>` (`invoke()`) and a suspend one-shot `checkSync()`.
- **`CheckPriorityTodoLimitUseCase`** (`party/domain/src/main/java/.../usecase/CheckPriorityTodoLimitUseCase.kt`) — combines `TodoRepository.getPriorityTodos()` (filtered to `isPriority`) with `GetCurrentUserPremiumStatusUseCase()`. Premium users always pass; non-premium users are capped at `NON_PREMIUM_PRIORITY_TODO_LIMIT = 4` priority todos total. Same `invoke()` / `checkSync()` shape.

Both use cases are consumed from `SavePartyUseCase` /
`UpdateTodoPriorityUseCase` / `SaveTodoUseCase`. `SavePartyUseCase` throws a
`PartyLimitReachedException` when the party limit is hit, which
`HomeViewModel` (`home/presentation/.../HomeViewModel.kt`) catches and
surfaces as a generic UI error — the enforcement point is the use case layer,
not the UI, so the limit is consistent regardless of entry point. Neither
`home:presentation` nor `party:presentation` reads `isPremium` directly; the
only presentation-layer code that reads `User.isPremium` at all is
`UserPreferencesScreen` (for the toggle/badge described above).

Premium status is **not** available to anonymous users in the UI: the
`UserPreferencesScreen` premium card is hidden whenever `isAnonymousUser` is
true, i.e. an anonymous session has no way to become premium without first
creating a real (email/password) account.
