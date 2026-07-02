# Party feature

The `party` feature powers the **party-detail screen**: the single-party view where a user reads the event's info, works through its todo list and shopping ("to-buy") list, marks items as priority, and shares the party with others via QR code. It is split into the usual three Gradle modules — `party:domain`, `party:data`, `party:presentation` — but its data layer is unusual: **it has no persistence of its own.**

## Table of contents

- [Key architectural point: party does not persist data](#key-architectural-point-party-does-not-persist-data)
- [party:domain](#partydomain)
  - [Models](#models)
  - [Repository interfaces](#repository-interfaces)
  - [Use cases](#use-cases)
  - [CheckPriorityTodoLimitUseCase in detail](#checkprioritytodolimituseCase-in-detail)
  - [DI — DomainModule.kt](#di--domainmodulekt)
- [party:data — the adapter layer](#partydata--the-adapter-layer)
  - [Adapter pattern overview](#adapter-pattern-overview)
  - [PartyRepositoryImpl](#partyrepositoryimpl)
  - [TodoRepositoryAdapter](#todorepositoryadapter)
  - [ToBuyRepositoryAdapter](#tobuyrepositoryadapter)
  - [Field mapping tables](#field-mapping-tables)
  - [DI — PartyDataModule.kt](#di--partydatamodulekt)
  - [Ripple effect of home's repository contracts](#ripple-effect-of-homes-repository-contracts)
- [party:presentation](#partypresentation)
  - [PartyEntry.kt — navigation surface](#partyentrykt--navigation-surface)
  - [PartyDetailViewModel](#partydetailviewmodel)
  - [PartyDetailScreen — UX](#partydetailscreen--ux)
  - [Dialogs](#dialogs)
  - [QR code sharing](#qr-code-sharing)
  - [DI — PresentationModule.kt](#di--presentationmodulekt)

## Key architectural point: party does not persist data

`party:domain` declares its own repository interfaces and domain models (`Party`, `Todo`, `ToBuy`), independent from `home`'s. But `party:data` does **not** implement Room DAOs of its own for todos/to-buys. Instead:

- `PartyRepositoryImpl` (party's own implementation) reads/writes `PartyEntity` rows directly via the shared `core:data` DAOs (`PartyDao`, `TodoDao`, `ParticipantDao`) and pushes to Firestore via `FirestoreSyncManager` — same pattern as `home:data`.
- `TodoRepositoryAdapter` and `ToBuyRepositoryAdapter` do **not** touch Room at all. They wrap (delegate to) the already-existing `home:domain` `TodoRepository` / `ToBuyRepository` implementations and translate between `party.domain.model.{Todo,ToBuy}` and `home.domain.model.{Todo,ToBuy}` on every call.

This means the party feature's todo/to-buy data is, in practice, the exact same Room-backed data that the `home` feature's dashboard reads and writes — there is only one source of truth, and `party` just presents a filtered/adapted view of it (scoped to one `partyId`). No separate `mapper/PartyMapper.kt` file exists in the source tree (only stale Gradle build artifacts reference that name); the mapping is done inline as private extension functions inside `PartyRepositoryImpl.kt` and as inline object construction inside the two adapters.

## party:domain

Path: `party/domain/src/main/java/com/martodev/atoute/party/domain/`

### Models

There is no `PartyDetails` model in the codebase — `GetPartyDetailUseCase` simply returns the plain `Party` domain model (a `Flow<Party?>`). The three domain models are:

**`Party`** (`model/Party.kt`)

| Field | Type | Notes |
|---|---|---|
| `id` | `String` | |
| `title` | `String` | |
| `date` | `LocalDateTime` | |
| `location` | `String` | default `""` |
| `description` | `String` | default `""` |
| `participants` | `List<String>` | default empty list |
| `todoCount` | `Int` | default `0` — total todo count, used for the progress bar |
| `completedTodoCount` | `Int` | default `0` |
| `color` | `Long?` | nullable; accent color used throughout the detail screen |

**`Todo`** (`model/Todo.kt`)

| Field | Type | Notes |
|---|---|---|
| `id` | `String` | |
| `title` | `String` | |
| `isCompleted` | `Boolean` | default `false` |
| `assignedTo` | `String?` | nullable |
| `partyId` | `String` | |
| `partyColor` | `Long?` | nullable |
| `isPriority` | `Boolean` | default `false` |

**`ToBuy`** (`model/ToBuy.kt`)

| Field | Type | Notes |
|---|---|---|
| `id` | `String` | |
| `title` | `String` | |
| `quantity` | `Int` | default `1` |
| `estimatedPrice` | `Float?` | nullable |
| `isPurchased` | `Boolean` | default `false` |
| `assignedTo` | `String?` | nullable |
| `partyId` | `String` | |
| `partyColor` | `Long?` | nullable |
| `isPriority` | `Boolean` | default `false` |

Both `Todo` and `ToBuy` are **field-for-field identical** to their counterparts in `home.domain.model` — this is what makes the adapter's 1:1 mapping possible (see below).

### Repository interfaces

`party/domain/src/main/java/com/martodev/atoute/party/domain/repository/`

- **`PartyRepository`**: `getAllParties()`, `getAccessibleParties(userId)`, `getPartyById(partyId): Flow<Party?>`, `getPartyByIdSync(partyId)`, `saveParty(party)`, `saveParties(parties)`, `deleteParty(partyId)`.
- **`TodoRepository`**: `getAllTodos()`, `getPriorityTodos()`, `getTodosByParty(partyId)`, `getTodoById(todoId)`, `saveTodo(todo)`, `saveTodos(todos)`, `updateTodoStatus(todoId, isCompleted)`, `updateTodoPriority(todoId, isPriority)`, `deleteTodo(todoId)`, `deleteTodosByParty(partyId)`.
- **`ToBuyRepository`**: `getAllToBuys()`, `getPriorityToBuys()`, `getToBuysByParty(partyId)`, `getToBuyById(toBuyId): Flow<ToBuy?>`, `saveToBuy(toBuy)`, `saveToBuys(toBuys)`, `updateToBuyStatus(toBuyId, isPurchased)`, `updateToBuyPriority(toBuyId, isPriority)`, `deleteToBuy(toBuyId)`, `deleteToBuysByParty(partyId)`.

These interfaces are structurally near-identical to `home:domain`'s `TodoRepository`/`ToBuyRepository` — by design, since the adapters must satisfy them while forwarding to home's implementations.

### Use cases

Path: `party/domain/src/main/java/com/martodev/atoute/party/domain/usecase/`

| Use case | Input | Output | Business rule |
|---|---|---|---|
| `GetPartyDetailUseCase` | `partyId: String` | `Flow<Party?>` | Thin pass-through to `PartyRepository.getPartyById`. |
| `GetTodosByPartyUseCase` | `partyId: String` | `Flow<List<Todo>>` | Thin pass-through to `TodoRepository.getTodosByParty`. |
| `GetToBuysByPartyUseCase` | `partyId: String` | `Flow<List<ToBuy>>` | Thin pass-through to `ToBuyRepository.getToBuysByParty`. |
| `SaveTodoUseCase` | `todo: Todo` | `Unit` (suspend) | If `todo.id` is blank (new todo) **and** `todo.isPriority == true`, calls `CheckPriorityTodoLimitUseCase.checkSync()` first; throws `SaveTodoUseCase.PriorityTodoLimitReachedException` if the limit is reached. Otherwise saves via `TodoRepository.saveTodo`. |
| `SaveToBuyUseCase` | `toBuy: ToBuy` | `Unit` (suspend) | No limit check — pure pass-through to `ToBuyRepository.saveToBuy`. To-buy items are never subject to the priority limit. |
| `UpdateTodoStatusUseCase` | `todoId: String, isCompleted: Boolean` | `Unit` (suspend) | Pass-through to `TodoRepository.updateTodoStatus`. |
| `UpdateTodoPriorityUseCase` | `todoId: String, isPriority: Boolean` | `Unit` (suspend) | Only checks the limit when `isPriority == true` (i.e. turning priority *on*); turning it off is always allowed. Throws `UpdateTodoPriorityUseCase.PriorityTodoLimitReachedException` if the check fails. |
| `UpdateToBuyStatusUseCase` | `toBuyId: String, isPurchased: Boolean` | `Unit` (suspend) | Pass-through to `ToBuyRepository.updateToBuyStatus`. |
| `UpdateToBuyPriorityUseCase` | `toBuyId: String, isPriority: Boolean` | `Unit` (suspend) | Pass-through to `ToBuyRepository.updateToBuyPriority` — **no limit check at all** (unlike the todo equivalent). |
| `CheckPriorityTodoLimitUseCase` | none (reactive) / none (sync) | `Flow<Boolean>` via `invoke()`, or `Boolean` via `checkSync()` | See below. |

Each `*LimitReachedException` is a nested class of its own use case (`SaveTodoUseCase.PriorityTodoLimitReachedException` and `UpdateTodoPriorityUseCase.PriorityTodoLimitReachedException` are two distinct exception types, not shared), both carrying a French user-facing message that names the limit and mentions premium upsell.

### CheckPriorityTodoLimitUseCase in detail

File: `usecase/CheckPriorityTodoLimitUseCase.kt`

```kotlin
class CheckPriorityTodoLimitUseCase(
    private val todoRepository: TodoRepository,
    private val isPremiumUseCase: GetCurrentUserPremiumStatusUseCase   // from authentication:domain
) {
    companion object {
        const val NON_PREMIUM_PRIORITY_TODO_LIMIT = 4
    }
}
```

- **Free (non-premium) users are capped at `NON_PREMIUM_PRIORITY_TODO_LIMIT = 4` priority todos total** (counted across `todoRepository.getPriorityTodos()`, i.e. every priority todo the user can see, not just the current party's).
- **Premium users have no limit** — `isPremiumUseCase()` (from `authentication:domain`, `GetCurrentUserPremiumStatusUseCase`) is combined with the priority-todo count; if premium, the check always returns `true`.
- Two forms are exposed:
  - `operator fun invoke(): Flow<Boolean>` — reactive form, combines the live priority-todo count with the live premium flag via `combine`. Useful for continuously-updating UI (e.g. disabling an "add priority" toggle).
  - `suspend fun checkSync(): Boolean` — one-shot form (`.first()` on both flows), used internally by `SaveTodoUseCase` and `UpdateTodoPriorityUseCase` before mutating state, to avoid a race between reading the flow and performing the write.
- This use case cross-feature-depends on `authentication:domain` (`GetCurrentUserPremiumStatusUseCase`), which is the mechanism gating a paid feature (unlimited priority todos) behind the account's premium status.
- Note the asymmetry already covered above: **to-buy items have no equivalent limit anywhere** — only todos are gated.

### DI — DomainModule.kt

File: `party/domain/src/main/java/com/martodev/atoute/party/domain/di/DomainModule.kt`

`partyDomainModule` registers all ten use cases above as Koin `factory` bindings. Notably:
- `SaveTodoUseCase(get(), get())` and `UpdateTodoPriorityUseCase(get(), get())` each pull in `CheckPriorityTodoLimitUseCase` as their second dependency.
- `CheckPriorityTodoLimitUseCase(get(), get())` pulls in `TodoRepository` and `GetCurrentUserPremiumStatusUseCase` (the latter resolved from `authentication`'s domain module, which must be loaded in the same Koin graph).

## party:data — the adapter layer

Path: `party/data/src/main/java/com/martodev/atoute/party/data/`

### Adapter pattern overview

```
party:domain.repository.PartyRepository   <---- implemented by ----  PartyRepositoryImpl
                                                                       (talks directly to core:data Room DAOs
                                                                        + FirestoreSyncManager)

party:domain.repository.TodoRepository    <---- implemented by ----  TodoRepositoryAdapter
                                                                       (wraps home:domain.repository.TodoRepository)

party:domain.repository.ToBuyRepository   <---- implemented by ----  ToBuyRepositoryAdapter
                                                                       (wraps home:domain.repository.ToBuyRepository)
```

Only `PartyRepositoryImpl` is a "real" repository implementation reading Room directly. `TodoRepositoryAdapter` and `ToBuyRepositoryAdapter` are pure translation layers: every method calls the corresponding method on an injected `home:domain` repository instance, then maps the returned `home.domain.model.*` objects into `party.domain.model.*` objects (for reads) or the reverse (for writes). The `party:data` Gradle module depends on `project(":home:domain")` specifically to obtain these interfaces (see `party/data/build.gradle.kts`).

### PartyRepositoryImpl

File: `repository/PartyRepositoryImpl.kt`

Constructor: `PartyRepositoryImpl(partyDao: PartyDao, todoDao: TodoDao, participantDao: ParticipantDao, syncManager: FirestoreSyncManager)` — all four from `core:data`.

- `getAllParties()` / `getAccessibleParties(userId)`: map `Flow<List<PartyEntity>>` from `PartyDao` to `Flow<List<Party>>` via a private `PartyEntity.toDomain()` extension.
- `getPartyById(partyId)`: uses `partyDao.getPartyWithDetailsById(partyId)`, a wrapper query, then extracts `.party` and maps to domain.
- `getPartyByIdSync(partyId)`: suspend, one-shot read via `partyDao.getPartyById(partyId)`.
- `saveParty(party)` / `saveParties(parties)`: generates a `UUID` if `party.id` is blank, converts to `PartyEntity` via a private `Party.toEntity(id)` extension, inserts via `PartyDao`, then calls `syncManager.pushLocalChanges()` to propagate to Firestore.
- `deleteParty(partyId)`: deletes associated todos first (`todoDao.deleteTodosByPartyId`), then the party row, then pushes sync.
- Mapping is entirely inline private extension functions (`PartyEntity.toDomain()`, `Party.toEntity()`) at the bottom of the file — **there is no separate `mapper/PartyMapper.kt` source file**, despite stale references to that class name surviving in `party/data/build/` Gradle caches from an earlier refactor.

### TodoRepositoryAdapter

File: `repository/TodoRepositoryAdapter.kt`

Constructor: `TodoRepositoryAdapter(homeRepository: HomeTodoRepository)` where `HomeTodoRepository` is a type alias import (`com.martodev.atoute.home.domain.repository.TodoRepository as HomeTodoRepository`).

Every read method (`getAllTodos`, `getTodosByParty`, `getPriorityTodos`, `getTodoById`) calls the same-named method on `homeRepository` and `.map`s the emitted `home.domain.model.Todo` list/item into `party.domain.model.Todo`, copying all 7 fields 1:1 (`id`, `title`, `isCompleted`, `assignedTo`, `partyId`, `partyColor`, `isPriority`). Every write method (`saveTodo`, `saveTodos`, `updateTodoStatus`, `updateTodoPriority`, `deleteTodo`, `deleteTodosByParty`) does the reverse construction (`party.domain.model.Todo` → `home.domain.model.Todo`) or is a direct pass-through for methods that only take primitive IDs/flags.

### ToBuyRepositoryAdapter

File: `repository/ToBuyRepositoryAdapter.kt`

Constructor: `ToBuyRepositoryAdapter(homeRepository: HomeToBuyRepository)`, same aliasing trick. Same pattern as `TodoRepositoryAdapter` but with 9 fields (`id`, `title`, `quantity`, `estimatedPrice`, `isPurchased`, `assignedTo`, `partyId`, `partyColor`, `isPriority`). Note `getToBuyById` is special: the `home` interface exposes it as a suspend function returning a nullable object (not a `Flow`), so the adapter wraps it in `kotlinx.coroutines.flow.flow { }` to satisfy party's `ToBuyRepository.getToBuyById(): Flow<ToBuy?>` contract.

### Field mapping tables

**Todo** (`home.domain.model.Todo` ↔ `party.domain.model.Todo`) — identical shape, direct copy both ways:

| home field | party field |
|---|---|
| `id` | `id` |
| `title` | `title` |
| `isCompleted` | `isCompleted` |
| `assignedTo` | `assignedTo` |
| `partyId` | `partyId` |
| `partyColor` | `partyColor` |
| `isPriority` | `isPriority` |

**ToBuy** (`home.domain.model.ToBuy` ↔ `party.domain.model.ToBuy`) — identical shape, direct copy both ways:

| home field | party field |
|---|---|
| `id` | `id` |
| `title` | `title` |
| `quantity` | `quantity` |
| `estimatedPrice` | `estimatedPrice` |
| `isPurchased` | `isPurchased` |
| `assignedTo` | `assignedTo` |
| `partyId` | `partyId` |
| `partyColor` | `partyColor` |
| `isPriority` | `isPriority` |

Because the two model definitions are field-for-field identical today, the adapters are currently loss-free; but they are still full reconstructions, not casts, so any future divergence between the two models (e.g. `home` adding a field) requires a corresponding decision in the adapter.

### DI — PartyDataModule.kt

File: `party/data/src/main/java/com/martodev/atoute/party/data/di/PartyDataModule.kt`

```kotlin
val partyDataModule = module {
    single<PartyRepository> {
        PartyRepositoryImpl(partyDao = get(), todoDao = get(), participantDao = get(), syncManager = get<FirestoreSyncManager>())
    }
    single<TodoRepository> { TodoRepositoryAdapter(homeRepository = get()) }
    single<ToBuyRepository> { ToBuyRepositoryAdapter(homeRepository = get()) }
}
```

`get()` for `homeRepository` in both adapter bindings resolves against Koin's registration of `home:domain`'s `TodoRepository`/`ToBuyRepository` interfaces (bound to `home:data`'s implementations elsewhere) — so `homeDataModule` must be loaded into the same Koin graph for `partyDataModule` to resolve. Both modules are registered together in `ATouteApplication.onCreate`.

### Ripple effect of home's repository contracts

Because `TodoRepositoryAdapter` and `ToBuyRepositoryAdapter` implement party's interfaces purely by forwarding to `home:domain`'s interfaces:

- Any new method added to `home.domain.repository.TodoRepository`/`ToBuyRepository` does **not** automatically appear on party's side — it must be added to party's own interface and then wired through the adapter by hand.
- Any signature change (parameter added/removed, return type changed) on the home interfaces breaks the adapter's override and must be fixed in `party:data` immediately, since the adapter's method signatures are pinned to party's own interface, not home's.
- Any field added to `home.domain.model.Todo`/`ToBuy` is invisible to `party` until someone updates the corresponding `party.domain.model` class and the adapter's field-by-field construction in both directions.
- Conversely, `party:presentation` and `party:domain` are shielded from `home` entirely — they only ever see `party.domain.model.*` and never import anything from `home`. The blast radius of a `home:domain` change stops at `party:data`.

## party:presentation

Path: `party/presentation/src/main/java/com/martodev/atoute/party/presentation/`

There is **no `camera/` package under `party:presentation`** — QR **scanning** (CameraX + ML Kit, ZXing fallback) lives entirely in `home:presentation/camera/` (used when joining a party from the Home screen). `party:presentation` only handles QR **generation** for sharing an already-open party.

### PartyEntry.kt — navigation surface

File: `PartyEntry.kt`

This is the only navigation surface the `party` module exports (per the project's convention of `*Entry` objects). It exposes:

- `PartyEntry.Routes`:
  - `PARTY_DETAIL = "party_detail"`
  - `PARTY_ID = "partyId"`
  - `PARTY_DETAIL_ROUTE = "party_detail/{partyId}"`
  - `fun partyDetail(partyId: String) = "party_detail/$partyId"` — helper to build a concrete route for `navController.navigate(...)`.
- `NavGraphBuilder.partyDetailScreen(onBackClick: () -> Unit)`: registers a single `composable` for `PARTY_DETAIL_ROUTE` with a required, non-nullable string `partyId` nav argument. Inside, it obtains a `PartyDetailViewModel` via `koinViewModel { parametersOf(partyId) }` (party ID injected as a Koin parameter, not a SavedStateHandle) and renders `PartyDetailScreen`.

`MainActivity` (`app/src/main/java/com/martodev/atoute/MainActivity.kt`) is the consumer: it owns the root `NavHost` with `auth_graph`, `main_screen`, and this party-detail composable as siblings (not nested inside `main_screen`'s bottom-bar `NavHost`). Navigation into it happens from `MainScreen`'s `onNavigateToPartyDetail` callback, which calls `navController.navigate(PartyEntry.Routes.partyDetail(partyId))`; `onBackClick` is wired to `navController.popBackStack()`.

### PartyDetailViewModel

File: `viewmodel/PartyDetailViewModel.kt`

Constructor takes `partyId: String` plus nine use cases: `GetPartyDetailUseCase`, `GetTodosByPartyUseCase`, `GetToBuysByPartyUseCase`, `UpdateTodoStatusUseCase`, `UpdateTodoPriorityUseCase`, `UpdateToBuyStatusUseCase`, `UpdateToBuyPriorityUseCase`, `SaveTodoUseCase`, `SaveToBuyUseCase`.

State: `PartyDetailUiState(isLoading, party: Party?, todos: List<Todo>, toBuys: List<ToBuy>, error: String?, isShareDialogVisible: Boolean, snackbarMessage: String?, showAddTodoDialog: Boolean)`, exposed as a `StateFlow`.

Behavior:
- `init` calls `loadPartyDetails()`, which launches three parallel coroutines inside `viewModelScope`, each `collectLatest`-ing one of the three use case flows (`party`, `todos`, `toBuys`) and merging results into `_uiState`. Because Room's DAOs emit `Flow`s, any local write (including ones pushed from Firestore sync) updates the screen automatically — no manual refresh needed.
- `updateTodoStatus` / `updateToBuyStatus`: fire-and-forget calls into the corresponding use cases; UI updates reactively via the flows above.
- `updateTodoPriority`: calls `UpdateTodoPriorityUseCase`, wrapped in try/catch for `PriorityTodoLimitReachedException` (surfaced via `_uiState.error`) and generic `Exception`. On success, sets a French snackbar message ("Tâche marquée comme prioritaire" / "Priorité retirée de la tâche").
- `updateToBuyPriority`: no try/catch — to-buy priority updates cannot fail on the limit (there is no to-buy limit).
- `addTodo(title, assignedTo, isPriority)`: builds a new `Todo` client-side with a fresh `UUID`, `partyId`/`partyColor` taken from the currently loaded `party`, then calls `SaveTodoUseCase`. Catches `SaveTodoUseCase.PriorityTodoLimitReachedException` to surface the limit error and closes the add-dialog either way.
- `addToBuy(title, quantity, estimatedPrice, assignedTo)`: same pattern via `SaveToBuyUseCase`, no limit handling.
- `calculateDaysUntil(date)`: `ChronoUnit.DAYS.between(now, date)` — powers the countdown chip on the info card.
- `shareEvent()` / `hideShareDialog()`: toggle `isShareDialogVisible`.
- `generateEventShareData(): String?`: builds the pipe/double-colon-delimited payload described below, used by `QrCodeShareDialog`.
- `clearSnackbarMessage()`: resets the one-shot snackbar text after it's been shown.

### PartyDetailScreen — UX

File: `screen/PartyDetailScreen.kt`

Top-level composable `PartyDetailScreen(partyId, viewModel, onBackClick)`:
- Collects `uiState`, drives a `SnackbarHostState` from both `snackbarMessage` and `error` (errors are shown but, unlike the snackbar message, not auto-cleared).
- Wraps the body in `AnimatedVisibility` keyed on `uiState.party != null` (fade + slide-in-from-bottom), so the screen doesn't render until the party has loaded.
- `accentColor` is derived from `party.color` if set, else falls back to a default purple (`0xFF6200EE`); it tints the `TopAppBar`, the countdown chip, tab indicators, and per-item accents.
- `Scaffold` with a `TopAppBar` (title = party name, back arrow) and a `SnackbarHost`.
- A loading spinner (`CircularProgressIndicator`) is shown centered whenever `isLoading`, and a centered error `Text` whenever `uiState.error` is set — both rendered as siblings alongside the animated content, not gating it.

`PartyDetailContent` composes:
1. **`PartyInfoCard`** — an `ElevatedCard` at the top showing: title, date (long localized format) with a countdown pill ("Aujourd'hui !" / "Demain" / "N jours restants" / "Plus d'un mois"), location row, and — if `todoCount > 0` — a `LinearProgressIndicator` for `completedTodoCount / todoCount` plus a "N tâches restantes" / "Tout est prêt !" caption.
2. A **`TabRow`** with four tabs: **Détails**, **Participants**, **Tâches**, **Achats**.

Tab contents:
- **Détails (`PartyDetailsTab`)**: optional description block, location text, two side-by-side cards "Voir la carte" / "Itinéraire" (callbacks `onMapClick`/`onDirectionsClick` are wired to no-ops with the comment "Non implémenté dans ce module" — map integration lives outside `party`), and a full-width "Partager cet événement" card that calls `onShareEvent` (opens the QR dialog).
- **Participants (`PartyParticipantsTab`)**: header with participant count, then either an empty-state message ("Aucun participant pour le moment") or a `LazyColumn` of cards showing each participant's first-letter avatar + name.
- **Tâches (`PartyTodosTab`)**: header + "Ajouter" button (opens `CreateTodoDialog`), then a `LazyColumn` of todo cards. Each row has: a `Checkbox` bound to `isCompleted` (strikes through the title when checked), the title, an optional "Assigné à: X" caption, and a priority toggle `IconButton` (filled vs outlined `AddCircle` icon, tinted primary when active) that calls `onTodoPriorityChange(todo.id, !todo.isPriority)`.
- **Achats (`PartyToBuysTab`)**: header + "Ajouter" button (opens `CreateToBuyDialog`), then a `LazyColumn` of to-buy cards. Each row has a colored vertical accent bar (from `toBuy.partyColor`), a cart/check icon, title (strikethrough if purchased) with a "×N" quantity badge when `quantity > 1`, an "Prix estimé: X€" / "Assigné à: Y" caption line, a priority toggle icon button, and a purchased `Checkbox`.

### Dialogs

- **`CreateTodoDialog`** (`components/CreateTodoDialog.kt`): simple `Dialog` with two `OutlinedTextField`s (title, optional "Assignée à"), Annuler/Ajouter buttons; "Ajouter" is disabled until title is non-blank. Callback signature: `onCreateTodo: (title: String, assignedTo: String?) -> Unit`. Note: it does **not** expose an `isPriority` toggle in its UI even though `PartyDetailViewModel.addTodo` accepts an `isPriority` parameter (defaulted to `false` from the screen's call site) — priority is set after creation via the list's toggle icon, not at creation time.
- **`CreateToBuyDialog`** (`components/CreateToBuyDialog.kt`): `Dialog` with title, quantity (numeric keyboard, defaults to `"1"`), estimated price (decimal keyboard, optional), and "Assigné à" fields. Callback: `onCreateToBuy: (title, quantity, estimatedPrice, assignedTo) -> Unit`. Both dialogs accept an unused `participants: List<String> = emptyList()` parameter reserved for a future assignee picker (currently the caller in `PartyDetailScreen` always passes `emptyList()` with a TODO-style comment).

### QR code sharing

`QrCodeShareDialog` (`components/QrCodeShareDialog.kt`) is invoked from `PartyDetailScreen` when `uiState.isShareDialogVisible` is true, passing `viewModel.generateEventShareData()` as `eventData`.

- On `LaunchedEffect(eventData)`, it calls `com.martodev.atoute.core.utils.QrCodeUtils.generateQrCode(content, 300, 300)` (from `core:utils`) to synchronously render a 300×300 `Bitmap` (ZXing `QRCodeWriter`, high error correction, UTF-8), then displays it via `Image(bitmap.asImageBitmap())` inside a `Dialog`/`Card`. Errors during generation are caught and shown as a red error `Text` instead of the image.
- The encoded payload format, built by `PartyDetailViewModel.generateEventShareData()`, is a custom pipe-delimited string (not JSON):
  ```
  ID|TITLE|DATE_ISO|LOCATION|COLOR|DESCRIPTION|PARTICIPANTS|TODOS|TOBUYS
  ```
  where `PARTICIPANTS` is comma-joined, and `TODOS`/`TOBUYS` are comma-joined lists of `::`-delimited sub-records:
  - todo record: `id::title::isCompleted::assignedTo::isPriority`
  - to-buy record: `id::title::quantity::estimatedPrice::isPurchased::assignedTo::isPriority`

  `COLOR` falls back to `"0xFF2196F3"` (blue) if the party has no color set. This lets a scanning device fully **duplicate** the party (its info plus current todos/to-buys) rather than just join it by ID — the comment in code explicitly says "toutes les informations nécessaires pour dupliquer l'événement." The corresponding **decode/scan** side (parsing this format, presumably via `core:utils`'s QR validation utilities and `home:presentation/camera/`) lives outside the `party` module's scope.
- This dialog only performs **generation/display**; it has no relationship to the `home:presentation/camera/` scanning UI (`CameraPreview`, `ZxingScannerDialog`, `QrCodeScanDialog`), which is a separate, unrelated package used when *joining* a party from the Home tab.

### DI — PresentationModule.kt

File: `party/presentation/src/main/java/com/martodev/atoute/party/presentation/di/PresentationModule.kt`

`partyPresentationModule` registers a single Koin `viewModel { parameters -> ... }` binding for `PartyDetailViewModel`, resolving `partyId = parameters.get()` (supplied at call time via `parametersOf(partyId)` in `PartyEntry`) and all nine use cases via `get()`. This module, along with `partyDomainModule` and `partyDataModule`, is assembled into the global Koin graph in `ATouteApplication.onCreate`.
