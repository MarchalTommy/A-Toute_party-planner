# Home Feature

The `home` feature is the app's landing area: the list of the user's parties, a cross-party "priority todos" digest, event creation, and QR-code join scanning. Like every feature it is split into three Gradle modules — `home:domain`, `home:data`, `home:presentation` — following Clean Architecture. Code comments/KDoc are in French, matching the rest of the repo.

```
home/
├── domain/          com.martodev.atoute.home.domain
├── data/             com.martodev.atoute.home.data
└── presentation/      com.martodev.atoute.home.presentation
```

## 1. `home/domain`

No Android UI dependencies. Depends on `authentication:domain` (for premium status) only.

### Models (`home/domain/src/main/java/.../domain/model/`)

| Model | File | Fields |
|---|---|---|
| `Party` | `model/Party.kt` | `id`, `title`, `date: LocalDateTime`, `location`, `description`, `participants: List<String>`, `todoCount`, `completedTodoCount`, `color: Long?` |
| `PartyOwner` | `model/PartyOwner.kt` | `userId`, `partyId`, `isAdmin: Boolean = true` — records who owns/administers a party |
| `Todo` | `model/Todo.kt` | `id`, `title`, `isCompleted`, `assignedTo: String?`, `partyId`, `partyColor: Long?`, `isPriority` |
| `ToBuy` | `model/ToBuy.kt` | `id`, `title`, `quantity: Int = 1`, `estimatedPrice: Float?`, `isPurchased`, `assignedTo: String?`, `partyId`, `partyColor: Long?`, `isPriority` |

`participants` on `Party` is a flat list of display names (`List<String>`), not IDs — the richer per-user ownership relation is modeled separately by `PartyOwner`.

### Repository interfaces (`domain/repository/`)

- **`PartyRepository`** — `getAllParties()`, `getAccessibleParties(userId)` (owned + participated), `getPartyById`/`getPartyByIdSync`, `saveParty`/`saveParties`, `deleteParty`, `updatePartyTodoCounters(partyId)` (recomputes the cached todo/completed counts on `Party`), `addParticipant(partyId, userId, name)`.
- **`TodoRepository`** — `getAllTodos()`, `getPriorityTodos()`, `getTodosByParty(partyId)`, `getTodoById`, `saveTodo`/`saveTodos`, `updateTodoStatus(todoId, isCompleted)`, `updateTodoPriority(todoId, isPriority)`, `deleteTodo`, `deleteTodosByParty`.
- **`ToBuyRepository`** — mirrors `TodoRepository` for shopping items: `getAllToBuys()`, `getPriorityToBuys()`, `getToBuysByParty`, `getToBuyById`, `saveToBuy`/`saveToBuys`, `updateToBuyStatus(toBuyId, isPurchased)`, `updateToBuyPriority`, `deleteToBuy`, `deleteToBuysByParty`.

### `service/AuthService.kt`

A home-scoped auth abstraction (separate from the `authentication` feature's own repository) exposing: `getCurrentUserId(): String?`, `isCurrentUserOwnerOfParty(partyId): Boolean`, `registerCurrentUserAsOwner(partyId, userName?)`, `getOwnedParties(): List<String>`. The file also defines `InMemoryAuthService`, an in-memory stub implementation (hardcoded `"user123"`, ownership tracked in a `mutableMapOf`) — this is what's actually wired in `DomainModule.kt` (`single<AuthService> { InMemoryAuthService() }`), so ownership/ "who am I" state does **not** persist across process death and is independent of the real Firebase Auth session used elsewhere in the app.

### Use cases (`domain/usecase/`)

| Use case | Signature | Business rule |
|---|---|---|
| `GetPartiesUseCase` | `operator fun invoke(): Flow<List<Party>>` | Returns `flowOf(emptyList())` if `AuthService.getCurrentUserId()` is null; otherwise currently returns **all** parties via `partyRepository.getAllParties()` (per-user filtering via `getAccessibleParties` is not yet wired here, despite the repository supporting it). |
| `GetPriorityTodosUseCase` | `operator fun invoke(): Flow<List<Todo>>` | Thin pass-through to `todoRepository.getPriorityTodos()`. |
| `SavePartyUseCase` | `suspend operator fun invoke(party: Party): String` | If `party.id.isBlank()` the party is treated as new and `CheckPartyLimitUseCase.checkSync()` is consulted first; if the user is over the limit it throws `SavePartyUseCase.PartyLimitReachedException(limit)` (message in French, references `CheckPartyLimitUseCase.NON_PREMIUM_PARTY_LIMIT`) instead of saving. Otherwise calls `partyRepository.saveParty(party)` and returns `party.id`. |
| `SaveTodoUseCase` | `suspend operator fun invoke(todo: Todo)` | Pass-through to `todoRepository.saveTodo`. |
| `SaveToBuyUseCase` | `suspend operator fun invoke(toBuy: ToBuy)` | Pass-through to `toBuyRepository.saveToBuy`. |
| `UpdateTodoStatusUseCase` | `suspend operator fun invoke(todoId: String, isCompleted: Boolean)` | Pass-through to `todoRepository.updateTodoStatus`. |
| `UpdateTodoPriorityUseCase` | `suspend operator fun invoke(todoId: String, isPriority: Boolean)` | Pass-through to `todoRepository.updateTodoPriority`. |
| `CheckPartyLimitUseCase` | `operator fun invoke(): Flow<Boolean>` and `suspend fun checkSync(): Boolean` | See below. |

#### `CheckPartyLimitUseCase` — free vs premium limit

```kotlin
companion object {
    const val NON_PREMIUM_PARTY_LIMIT = 3
}
```

- Depends on `PartyRepository` and `authentication:domain`'s `GetCurrentUserPremiumStatusUseCase`.
- The reactive form `invoke()` combines `partyRepository.getAllParties()` with `isPremiumUseCase()`: **premium users always get `true`** (unlimited); non-premium users get `parties.size < NON_PREMIUM_PARTY_LIMIT` (i.e. can create while they have fewer than 3 parties total).
- `checkSync()` is the one-shot equivalent (`.first()` on both flows) used synchronously inside `SavePartyUseCase` before persisting a brand-new party.
- The limit is counted against **all** parties returned by `getAllParties()`, not just parties owned by the current user — since `GetPartiesUseCase` doesn't currently filter by owner either, in practice "all parties in local Room" and "the user's parties" are the same set on a single-user device.

### `di/DomainModule.kt`

`homeDomainModule` registers `InMemoryAuthService` as the `AuthService` singleton and all eight use cases above as Koin `factory` bindings. `CheckPartyLimitUseCase` is built with `get(), get()` — Koin resolves `PartyRepository` (from `homeDataModule`) and `GetCurrentUserPremiumStatusUseCase` (from the authentication feature) automatically.

## 2. `home/data`

Depends on `home:domain` and `core:data`. The Room entities and DAOs (`PartyDao`, `TodoDao`, `ToBuyDao`, `ParticipantDao`, `PartyEntity`, `TodoEntity`, `ToBuyEntity`, `ParticipantEntity`, `PartyWithDetails`) all live in `core:data` and are only referenced here — see the core:data documentation for their schema.

### `repository/PartyRepositoryImpl.kt`

Takes `PartyDao`, `TodoDao`, `ToBuyDao`, `ParticipantDao`, and `FirestoreSyncManager`. Offline-first pattern used throughout:

- **Reads** come straight from Room as `Flow`s (`partyDao.getAllPartiesWithDetails()`, `getPartiesByParticipantId(userId)`, `getPartyWithDetailsById(partyId)`), mapped from `PartyWithDetails` → domain `Party` via a private `toDomainModel()` extension. `participants` is derived as `participants.map { it.name }`; `todoCount`/`completedTodoCount` are derived from the joined todo list, not stored redundantly at read time.
- **Writes** go to Room first, then trigger a sync: every mutating method (`saveParty`, `saveParties`, `deleteParty`, `addParticipant`) ends with `syncManager.pushLocalChanges()` to push the change up to Firestore. There is no explicit pull-from-Firestore call in this repository — pulling is handled elsewhere by `FirestoreSyncManager`'s own reconciliation logic (per `core:data`/`firebase/sync/`).
- `saveParty` also persists each participant name as a new `ParticipantEntity` (with `userId = ""` since the caller usually only has the display name), and `deleteParty` cascades manually: it deletes participants, todos, and toBuys for the party before deleting the `PartyEntity` itself.
- `getPartyByIdSync` and `updatePartyTodoCounters` are synchronous helpers used by the sync layer and by other repositories to recompute cached counters.

### `repository/TodoRepositoryImpl.kt`

Takes `TodoDao`, `PartyDao` (for looking up a party's color), and `FirestoreSyncManager`. Same offline-first shape: Room `Flow` reads mapped to domain `Todo`, and every write (`saveTodo`, `saveTodos`, `updateTodoStatus`, `updateTodoPriority`, `deleteTodo`, `deleteTodosByParty`) calls `syncManager.pushLocalChanges()` afterward.

Notable detail: the list-returning reads (`getAllTodos`, `getPriorityTodos`, `getTodosByParty`) hardcode `partyColor = null` in the mapped `Todo` ("we don't need the color in tests", per the inline comment) — only the single-item `getTodoById` resolves the real party color, via a private in-memory `partyColorCache: MutableMap<String, Long?>` populated lazily from `partyDao.getPartyById(partyId)?.color` on `Dispatchers.IO`.

### `repository/ToBuyRepositoryImpl.kt`

Takes `ToBuyDao`, `PartyDao`, `FirestoreSyncManager`. Structurally identical to `TodoRepositoryImpl` (Room reads → domain mapping, writes → Room then `syncManager.pushLocalChanges()`), but simpler: it has no color cache and always maps `partyColor = null` in `toDomainModel()`, even for single-item reads.

### `util/DateConverters.kt`

A Room `@TypeConverter` class converting between `LocalDateTime` and epoch-millis `Long`, using the system default `ZoneId`. Registered on the `ATouteDatabase` in `core:data`.

### `di/DataModule.kt`

`homeDataModule` provides the three repository singletons (`PartyRepository`, `TodoRepository`, `ToBuyRepository`), each pulling its DAOs and `FirestoreSyncManager` from Koin (the DAOs themselves are supplied by `core:data`'s `databaseModule`).

## 3. `home/presentation`

### Navigation surface — `HomeEntry.kt`

`HomeEntry.Routes.HOME = "home"` is the only route. `HomeEntry.homeScreen(onNavigateToParty: (String) -> Unit)` is a `NavGraphBuilder` extension that mounts `HomeScreen` with a Koin-provided `HomeViewModel`; the party click callback is the sole way this feature reaches into party detail navigation, kept by `app`'s root `NavHost`.

### `HomeViewModel.kt` and `HomeUiState`

Constructed with eight dependencies (`GetPartiesUseCase`, `GetPriorityTodosUseCase`, `SavePartyUseCase`, `UpdateTodoStatusUseCase`, `AuthService`, `CheckPartyLimitUseCase`, `SaveTodoUseCase`, `SaveToBuyUseCase`) — wired via `DomainModule`'s Koin factories and the domain module's `AuthService` singleton.

**`HomeUiState` is not a separate `model/HomeUiState.kt` file** — despite the package name suggesting otherwise, it is a `data class` defined at the bottom of `HomeViewModel.kt` itself:

```kotlin
data class HomeUiState(
    val isLoading: Boolean = false,
    val parties: List<Party> = arrayListOf(),
    val todos: List<Todo> = arrayListOf(),
    val error: String? = null,
    val isAddEventDialogVisible: Boolean = false,
    val isQrScanDialogVisible: Boolean = false,
    val successMessage: String? = null
)
```

Exposed as `val uiState: StateFlow<HomeUiState>` backed by a private `MutableStateFlow`. Key behaviors:

- **`init` → `loadData()`** kicks off two independent collectors on `viewModelScope`: `loadParties()` (`collectLatest` on `getPartiesUseCase()`, mapping each domain `Party` to presentation `Party` via `toPresentation()`, toggling `isLoading`) and `loadPriorityTodos()` (`collectLatest` on `getPriorityTodosUseCase()`, mapped the same way). Both flows independently `_uiState.update { }`, so parties and todos refresh reactively and separately whenever Room emits a change.
- **`updateTodoStatus(todoId, isCompleted)`** — launches `updateTodoStatusUseCase`; no manual state patch needed since the todo flow re-emits.
- **`calculateDaysUntil(date)`** — `ChronoUnit.DAYS.between(now.toLocalDate(), date.toLocalDate())`, used by the UI to show "Aujourd'hui !" / "Demain" / "$n jours restants" / "Plus d'un mois".
- **`createEvent(title, date, location, color)`** — builds a domain `Party` with a fresh `UUID`, calls `savePartyUseCase`, then `authService.registerCurrentUserAsOwner(partyId, "Moi")` and reloads the party list. Catches `SavePartyUseCase.PartyLimitReachedException` specifically to surface the French limit-reached message into `uiState.error`; other exceptions get a generic wrapped message.
- **`showQrScanDialog()` / `hideQrScanDialog()`** — toggle `isQrScanDialogVisible`.
- **`processScannedQrCode(eventData: String)`** — parses the scanned payload and imports it as a new local party (details in the QR-scan section below).
- **`isCurrentUserOwnerOfParty(partyId)`** and **`clearSuccessMessage()`** round out the surface.

### `mapper/DomainToPresentationMapper.kt`

Pure extension functions with no logic beyond field copying: `DomainParty.toPresentation()`, `DomainTodo.toPresentation()`, `DomainToBuy.toPresentation()`, plus list variants (`toPartyPresentationList()`, `toTodoPresentationList()`, `toBuyPresentationList()`). The presentation models (`model/Party.kt`, `model/Todo.kt`, `model/ToBuy.kt`) are structurally identical to their domain counterparts, differing mainly by defaulting `id` to a random `UUID` for use in previews/new-item construction.

### `di/PresentationModule.kt`

`homePresentationModule` registers `HomeViewModel` as a Koin `viewModel { }` with all eight constructor dependencies resolved via `get()`.

### `theme/Color.kt`

Defines the party accent palette (`PartyRed`, `PartyBlue`, `PartyGreen`, `PartyPurple`, `PartyOrange`, `PartyTeal`) plus generic Material color constants (`PrimaryColor`, `SecondaryColor`, `BackgroundColor`, `SurfaceColor`, on-* variants). `CreateEventDialog.kt` defines its own separate, larger 16-color palette (`eventColors`, as raw `Long` hex literals) for the color picker rather than reusing this file.

## Home screen UX

`HomeScreen.kt` renders a `Scaffold` with:

- **Two stacked FloatingActionButtons**: a secondary-colored QR-scan FAB (`viewModel.showQrScanDialog()`) above a primary-colored "+" FAB (`showCreateEventDialog = true`, local Compose state, not part of `HomeUiState`).
- **A `LazyColumn` body** (`HomeContent`) with, in order:
  1. "Évenements à venir" header, then either an `EmptyPartiesCard` ("Aucune Party prévue… Appuyez sur le bouton + pour créer une nouvelle Party") or one `PartyCard` per `uiState.parties`.
  2. "Tâches prioritaires" header, then either `EmptyTodosCard` or one `TodoCard` per `uiState.todos` (the priority-todos feed, cross-party).
- Loading (`uiState.isLoading`) shows a centered `CircularProgressIndicator` and short-circuits the rest of the content; a non-null `uiState.error` shows a centered error `Text` instead.
- `uiState.error` and `uiState.successMessage` are also surfaced via a `SnackbarHostState` through `LaunchedEffect`s; the success snackbar clears itself via `viewModel.clearSuccessMessage()` after being shown.

**`PartyCard`** shows the party title, a colored dot (from `party.color` or, if null, a deterministic color hashed from `party.id`), the formatted date, a "days until" pill (computed via `calculateDaysUntil`), the location, and — if `todoCount > 0` — a `LinearProgressIndicator` (`completedTodoCount / todoCount`) with a "N tâches restantes" / "Tout est prêt !" caption. Tapping the card invokes `onPartyClick(party.id)`, which `HomeEntry` wires to party-detail navigation.

**`TodoCard`** shows a colored accent bar (same color-or-hash logic keyed on `partyColor`/`partyId`), a check/add icon reflecting `isCompleted`, the todo title, and the assignee if any. Tapping the whole card toggles completion (`onStatusChange(!todo.isCompleted)` → `viewModel.updateTodoStatus`).

**Creating an event** — the "+" FAB opens `CreateEventDialog.kt`, a full-screen `Dialog` with: a title `OutlinedTextField`, a location `OutlinedTextField`, date/time selection via `DatePickerDialog`/`TimePicker` (defaulting to now), and a 16-swatch color picker (`eventColors`). A static info box explains that as creator the user can edit the event, generate a QR code, and manage participants. "Créer" is only enabled once title and location are non-blank; on confirm it calls `onCreateEvent(title, date, location, color)` → `HomeViewModel.createEvent(...)`, which is where the free/premium party-limit check (`CheckPartyLimitUseCase`) is enforced.

## QR-code party-join scanning flow

Joining a party by QR code is a **scan-and-import** flow, not a live network fetch — the whole party payload is embedded in the QR code itself and decoded/persisted entirely on-device.

1. **Entry point** — the QR FAB on `HomeScreen` calls `viewModel.showQrScanDialog()`, setting `uiState.isQrScanDialogVisible = true`, which renders `QrCodeScanDialog.kt`.
2. **Camera permission** — `QrCodeScanDialog` uses Accompanist Permissions (`rememberPermissionState(Manifest.permission.CAMERA)`). If not granted, it shows a placeholder icon and auto-triggers `launchPermissionRequest()` via `LaunchedEffect`, plus an explicit "Autoriser la caméra" button.
3. **Two scanner backends, user-selectable:**
   - **Default: CameraX + ML Kit.** Once permission is granted, `camera/CameraPreview.kt` binds a CameraX `Preview` (rendered into a `PreviewView` via `AndroidView`) and an `ImageAnalysis` use case (backpressure strategy `STRATEGY_KEEP_ONLY_LATEST`) to the back camera, on the current `lifecycleOwner`. Each frame is handed to `camera/QrCodeAnalyzer.kt`, an `ImageAnalysis.Analyzer` that wraps ML Kit's `BarcodeScanning` client configured for `Barcode.FORMAT_QR_CODE` only. On a successful decode it invokes the `onQrCodeScanned(rawValue: String)` callback (always closing the `ImageProxy` in `addOnCompleteListener` to avoid starving the analyzer) and `QrCodeScanDialog` guards against duplicate triggers with a local `hasDetectedCode` flag.
   - **Fallback: ZXing.** A "Scanner avec ZXing" button sets `useZxingScanner = true`, switching the dialog to render `ZxingScannerDialog` (`camera/QrCodeScannerWithZxing.kt`), which immediately launches the ZXing Android Embedded `ScanContract` activity (`ScanOptions` configured for `QR_CODE`, beep enabled, prompt "Scannez un QR code pour rejoindre un événement"). Its result callback forwards `result.contents` to the same `onScanCompleted` used by the ML Kit path, or calls `onDismiss`/returns to the primary dialog if the user cancels.
   - A third "Simuler un scan" debug button feeds a hardcoded mock payload string through the same path, useful for testing without a physical QR code.
4. **Payload format.** The scanned string is a custom pipe (`|`) and double-colon (`::`) delimited format — **not** JSON, and **not** decoded by `core:utils`' `QrCodeUtils` (that object only *generates* QR bitmaps via ZXing's `QRCodeWriter`; it has no decode/parse function). Parsing happens directly in `HomeViewModel.processScannedQrCode(eventData: String)`:
   - Split on `|` into at least 7 fields: `id`, `title`, `dateStr` (ISO `LocalDateTime`, parse failure falls back to `LocalDateTime.now()`), `location`, `colorStr` (a `Long`, defaulting to `0xFF2196F3` blue on parse failure), `description`, `participantsStr` (comma-separated names).
   - Two optional trailing fields (index 7 and 8) encode todos and to-buy items as comma-separated lists of `::`-joined sub-fields: a todo needs ≥5 parts (`_::title::isCompleted::assignedTo::isPriority`), a to-buy needs ≥7 (`_::title::quantity::estimatedPrice::isPurchased::assignedTo::isPriority`). Malformed individual items are caught and logged (`Log.e`) without aborting the whole import.
5. **Import.** A brand-new local party is created (fresh `UUID`, not the scanned `id`, since the scanner intentionally regenerates all IDs to avoid collisions with existing local data) via `savePartyUseCase` — which means **the free/premium party-limit check (`CheckPartyLimitUseCase`) applies to joins too**, exactly as it does to manual creation, and a `SavePartyUseCase.PartyLimitReachedException` aborts the import with the dialog closed and the error surfaced. On success the current user is registered as owner (`authService.registerCurrentUserAsOwner(partyId)`), every parsed todo/toBuy is re-pointed at the new `partyId` and saved individually (`saveTodoUseCase`/`saveToBuyUseCase`, each wrapped in its own try/catch so one bad item doesn't block the rest), the party list is reloaded, the dialog is closed, and a success snackbar is shown ("Événement importé avec N tâches et M achats").
6. **Cross-reference:** the *encoding* side of this payload (assembling the pipe-delimited string that gets rendered into a QR bitmap via `QrCodeUtils.generateQrCode`) lives in `party:presentation`'s `QrCodeShareDialog` — out of scope for this document, but note the two sides must stay in sync on field order/count since there is no shared schema or versioning in the payload format itself.

## Testing notes

`home/domain/src/test` covers `CheckPartyLimitUseCaseTest`, `GetPartiesUseCaseTest`, `GetPriorityTodosUseCaseTest`, `SavePartyUseCaseTest`, `UpdateTodoPriorityUseCaseTest`, `UpdateTodoStatusUseCaseTest`. `home/data/src/test` covers `ToBuyRepositoryImplTest` and `TodoRepositoryImplTest`. `home/presentation/src/test` includes `QrCodeImportTest`, exercising the pipe-delimited parsing logic described above.
