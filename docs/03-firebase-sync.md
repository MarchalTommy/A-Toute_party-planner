# Firebase Sync — Firestore Cloud Layer & Room↔Firestore Synchronization

This document covers the cloud persistence layer under
`core/data/src/main/java/com/martodev/atoute/core/data/firebase/` — the Firestore document
models, the Firestore repositories, and the `FirestoreSyncManager` that reconciles them with the
local Room database.

All code comments/KDoc in this layer are in French; field/behavior descriptions below are taken
directly from the source.

## Overview: offline-first data flow

The app is offline-first. Every screen reads from **Room** via `Flow`s; Firestore is only ever
touched by write paths and by the sync manager. There are two independent directions of sync:

- **Push** (`pushLocalChanges()`): walks the entire local Room dataset and diffs it against
  Firestore, uploading anything new or changed. This is the **only sync path actually wired up**
  in the app today — every feature repository calls it after each local write.
- **Pull** (`syncData()` / `syncEvent()` / `syncEventTodos()` / `syncEventToBuys()`): downloads a
  user's events (and their todos/to-buys) from Firestore and merges them into Room. This path is
  fully implemented on the `FirestoreSyncManager` but **no caller in the app currently invokes
  it** (see [Threading, triggers, and what's actually wired up](#threading-triggers-and-whats-actually-wired-up)).

```
UI (Compose) ──reads──> Flow<T> ──> Room DAOs ──> ATouteDatabase (SQLite)
                                          ▲
                                          │ pull (syncEvent/syncEventTodos/syncEventToBuys)
                                          │ [implemented, not currently invoked by app code]
                                          ▼
Feature Repository ──writes──> Room DAOs         FirestoreSyncManager
        │                                                ▲    │
        │ pushLocalChanges()                              │    │ read/write documents
        └────────────────────────────────────────────────┘    ▼
                                                          Firestore (events / todos / to_buys / users)
```

## Firestore document models

Location: `core/data/src/main/java/com/martodev/atoute/core/data/firebase/model/`

All models are plain Kotlin `data class`es with default values (required by the Firestore
POJO mapper) and a `companion object` holding the collection name and field-name string
constants used for manual (map-based) reads/writes.

### `FirestoreEvent` — collection `events`

File: `firebase/model/FirestoreEvent.kt`

| Field | Type | Notes |
|---|---|---|
| `id` | `String` | Document ID (Firestore doc ID, same value as `PartyEntity.id`) |
| `color` | `Long?` | Accent color, optional |
| `date` | `Timestamp?` | Firebase `Timestamp`, converted to/from `LocalDateTime` during sync |
| `description` | `String` | |
| `event_name` | `String` | Maps to `PartyEntity.title` |
| `location` | `String` | |
| `participants` | `Map<String, String>` | Role → userId, e.g. `{"creator": "uid1", "participant": "uid2"}`. Roles are the constants `ROLE_CREATOR` ("creator") and `ROLE_PARTICIPANT` ("participant") |
| `tobuys` | `List<String>` | References (IDs) to `to_buys` documents belonging to this event |
| `todos` | `List<String>` | References (IDs) to `todos` documents belonging to this event |

Note: only one participant can hold the `"participant"` role at a time because `participants` is
a flat map keyed by role, not by userId — adding a second participant with
`addParticipantToEvent` overwrites the previous entry at that role key (see
[FirestoreEventRepository](#firestoreeventrepository--collection-events)).

### `FirestoreTodo` — collection `todos`

File: `firebase/model/FirestoreTodo.kt`

| Field | Type | Notes |
|---|---|---|
| `id` | `String` | Document ID |
| `attributed_to` | `String?` | Assigned user ID, optional |
| `event` | `String` | Reference (ID) to the parent `events` document |
| `name` | `String` | Maps to `TodoEntity.title` |
| `isCompleted` | `Boolean` | |

### `FirestoreToBuy` — collection `to_buys`

File: `firebase/model/FirestoreToBuy.kt`

| Field | Type | Notes |
|---|---|---|
| `id` | `String` | Document ID |
| `attributed_to` | `String?` | Assigned user ID, optional |
| `event` | `String` | Reference (ID) to the parent `events` document |
| `name` | `String` | Maps to `ToBuyEntity.title` |
| `quantity` | `Int?` | Optional |
| `isPurchased` | `Boolean` | |

### `FirestoreUser` — collection `users`

File: `firebase/model/FirestoreUser.kt`

| Field | Type | Notes |
|---|---|---|
| `id` | `String` | Document ID, same as Firebase Auth UID |
| `email` | `String?` | |
| `displayName` | `String?` | |
| `events` | `Map<String, String>` | eventId → role (`"creator"` / `"participant"`) — the reverse index of `FirestoreEvent.participants` |

### Room entity field mapping

Firestore documents map onto Room entities (`core/data/src/main/java/com/martodev/atoute/core/data/entity/`) with these correspondences (used throughout `FirestoreSyncManagerImpl`):

| Firestore (`FirestoreEvent`) | Room (`PartyEntity`) |
|---|---|
| `id` | `id` |
| `event_name` | `title` |
| `date` (Timestamp) | `date` (`LocalDateTime`, system default zone) |
| `location` | `location` |
| `description` | `description` |
| `color` | `color` |
| — (not in Firestore) | `todoCount`, `completedTodoCount` — local-only counters, preserved/recomputed, never pushed |

| Firestore (`FirestoreTodo`) | Room (`TodoEntity`) |
|---|---|
| `id` | `id` |
| `name` | `title` |
| `isCompleted` | `isCompleted` |
| `attributed_to` | `assignedTo` |
| `event` | `partyId` |
| — (not in Firestore) | `isPriority` — local-only flag, preserved from existing local row, defaults to `false` for new pulled rows |

| Firestore (`FirestoreToBuy`) | Room (`ToBuyEntity`) |
|---|---|
| `id` | `id` |
| `name` | `title` |
| `quantity` | `quantity` (defaults to `1` if null) |
| `isPurchased` | `isPurchased` |
| `attributed_to` | `assignedTo` |
| `event` | `partyId` |
| — (not in Firestore) | `estimatedPrice`, `isPriority` — local-only fields, preserved/`null` for new rows, never pushed |

`FirestoreUser` does not map onto `UserEntity` via the sync manager — user profile fields
(`isPremium`, dietary flags, allergies, etc.) are local-only / DataStore-only and are not part of
the Firestore user document at all; only `id`, `email`, `displayName`, and the `events` role map
are synced to Firestore, from `AuthRepositoryImpl`.

## Firestore repositories

Location: `core/data/src/main/java/com/martodev/atoute/core/data/firebase/repository/`

### Generic base — `FirestoreRepository<T>` / `FirestoreRepositoryImpl<T>`

`FirestoreRepository<T>` (interface) declares four generic operations implemented once in the
abstract `FirestoreRepositoryImpl<T>` and reused by the event/todo/to-buy repositories:

| Operation | Signature | Behavior |
|---|---|---|
| `getDocumentById(id)` | `Flow<T?>` | `callbackFlow` wrapping a Firestore `addSnapshotListener` on `collection(path).document(id)` — real-time, closes the flow on listener error, removes the listener in `awaitClose` |
| `getDocumentByIdSync(id)` | `suspend T?` | One-shot `.get().await()`; returns `null` on any exception (swallowed) |
| `saveDocument(document)` | `suspend String` | Resolves an ID via `getModelId()`, or generates a `UUID.randomUUID()` if blank; `set(modelToMap(document))` (full overwrite, not a partial update); returns the ID used |
| `deleteDocument(id)` | `suspend Unit` | `collection(path).document(id).delete()` |

Concrete subclasses implement `documentToModel(DocumentSnapshot)`, `modelToMap(T)`, and
`getModelId(T)` to bridge Firestore's document format and the Kotlin model. `getCollectionReference()` is exposed as `protected` so subclasses can build custom queries.

### `FirestoreEventRepository` — collection `events`

Interface + `FirestoreEventRepositoryImpl` (`firestore/repository/FirestoreEventRepository(Impl).kt`).
Constructed with `FirebaseFirestore`, `FirebaseAuth`, and a `FirestoreUserRepository`.

| Method | Firestore operation |
|---|---|
| `getEventsByUserId(userId)` | Listens to the `users/{userId}` document (via `userRepository.getDocumentById`), then for each ID in `user.events.values` does a **synchronous** `getDocumentByIdSync` fetch on `events/{eventId}` — i.e. one real-time listener plus N one-shot reads per emission, not N real-time listeners |
| `getCurrentUserEvents()` | Shortcut for `getEventsByUserId(auth.currentUser.uid)`; returns `emptyFlow()` if nobody is signed in |
| `addParticipantToEvent(eventId, userId, isCreator)` | `update("participants.<role>", userId)` — dot-path partial update; `role` is `creator` or `participant` |
| `removeParticipantFromEvent(eventId, userId)` | Reads the event, finds which role key currently holds `userId`, then `update("participants.<role>", FieldValue.delete())` |
| `addTodoToEvent` / `removeTodoFromEvent` | `update("todos", FieldValue.arrayUnion/arrayRemove(todoId))` |
| `addToBuyToEvent` / `removeToBuyFromEvent` | `update("tobuys", FieldValue.arrayUnion/arrayRemove(toBuyId))` |

### `FirestoreTodoRepository` — collection `todos`

Interface + `FirestoreTodoRepositoryImpl` (`firestore/repository/FirestoreTodoRepository(Impl).kt`).

| Method | Firestore operation |
|---|---|
| `getTodosByEventId(eventId)` | Real-time query `whereEqualTo("event", eventId)` via `callbackFlow` + `addSnapshotListener` |
| `getTodosByUserId(userId)` | Real-time query `whereEqualTo("attributed_to", userId)` |
| `assignTodoToUser(todoId, userId)` | `update("attributed_to", userId)` |
| `unassignTodo(todoId)` | `update("attributed_to", null)` |
| `setTodoCompleted(todoId, isCompleted)` | `update("isCompleted", isCompleted)` |

### `FirestoreToBuyRepository` — collection `to_buys`

Interface + `FirestoreToBuyRepositoryImpl` (`firestore/repository/FirestoreToBuyRepository(Impl).kt`). Mirrors the todo repository:

| Method | Firestore operation |
|---|---|
| `getToBuysByEventId(eventId)` | Real-time query `whereEqualTo("event", eventId)` |
| `getToBuysByUserId(userId)` | Real-time query `whereEqualTo("attributed_to", userId)` |
| `assignToBuyToUser` / `unassignToBuy` | `update("attributed_to", userId/null)` |
| `setToBuyPurchased(toBuyId, isPurchased)` | `update("isPurchased", isPurchased)` |
| `updateToBuyQuantity(toBuyId, quantity)` | `update("quantity", quantity)` |

### `FirestoreUserRepository` — collection `users`

Interface + `FirestoreUserRepositoryImpl` (`firestore/repository/FirestoreUserRepository(Impl).kt`).
This one does **not** extend the generic `FirestoreRepositoryImpl<T>` base — it talks to
`FirebaseFirestore` directly and (de)serializes `FirestoreUser` with Firestore's built-in
`toObject()` / `.set(document)` POJO mapping instead of manual `documentToModel`/`modelToMap`.

| Method | Firestore operation |
|---|---|
| `getDocumentById(id)` | One-shot `flow { emit(...) }` (**not** a live listener, despite the name — a single `.get().await()`), emits `null` on exception |
| `getDocumentByIdSync(id)` | One-shot `.get().await().toObject(FirestoreUser::class.java)`, `null` on exception |
| `saveDocument(document)` | `.set(document)` (full overwrite of `users/{document.id}`) |
| `deleteDocument(id)` | `.delete()` |
| `addEventToUser(userId, eventId, isCreator)` | `firestore.runTransaction { ... }` — reads the user doc inside the transaction, computes `events + (eventId to role)`, `transaction.update(userRef, "events", updatedEvents)`. No-ops silently if the user doc doesn't exist |
| `removeEventFromUser(userId, eventId)` | Same transactional pattern, `events - eventId` |

`addEventToUser`/`removeEventFromUser` use Firestore transactions (read-modify-write) specifically
to avoid last-write-wins races on the `events` map when multiple devices update it concurrently —
this is the one place in the sync layer with real optimistic-concurrency protection.

## `FirestoreSyncManager` — the sync centrepiece

Files: `firebase/sync/FirestoreSyncManager.kt` (interface + `SyncState` sealed class) and
`firebase/sync/FirestoreSyncManagerImpl.kt` (implementation).

```kotlin
interface FirestoreSyncManager {
    fun syncData(): Flow<SyncState>              // pull: all of current user's events
    suspend fun syncEvent(eventId: String): SyncState        // pull: one event + its todos/tobuys
    suspend fun syncEventTodos(eventId: String): SyncState   // pull: one event's todos only
    suspend fun syncEventToBuys(eventId: String): SyncState  // pull: one event's to-buys only
    suspend fun pushLocalChanges(): SyncState     // push: entire local dataset -> Firestore
}

sealed class SyncState {
    object Loading
    data class Success(val updatedItems: Int)
    data class Error(val message: String, val exception: Exception? = null)
}
```

`FirestoreSyncManagerImpl` is constructed with `FirebaseAuth`, the four Firestore repositories
(`FirestoreUserRepository`, `FirestoreEventRepository`, `FirestoreTodoRepository`,
`FirestoreToBuyRepository`), and three Room DAOs (`PartyDao`, `TodoDao`, `ToBuyDao`) — it is the
only class in the app that talks to both Room DAOs and Firestore repositories directly, which is
what makes it the reconciliation point between the two stores.

### Pull flow: `syncData()` → `syncEvent()` → `syncEventTodos()` / `syncEventToBuys()`

```
syncData()
 ├─ emit(Loading)
 ├─ currentUser = auth.currentUser  (throws "Utilisateur non connecté" if null)
 ├─ firestoreUser = userRepository.getDocumentByIdSync(currentUser.uid)
 │    (throws "Utilisateur non trouvé dans Firestore" if null)
 ├─ for each eventId in firestoreUser.events.values:
 │    └─ syncEvent(eventId)                      // accumulate updatedItems
 └─ emit(Success(totalUpdatedItems))  — or emit(Error(...)) on any exception
```

`syncEvent(eventId)`:

1. Fetch the event from Firestore (`eventRepository.getDocumentByIdSync`) — returns
   `Error("Événement non trouvé dans Firestore")` if missing.
2. Fetch the local `PartyEntity` (`partyDao.getPartyById(eventId)`).
3. **If it exists locally**: convert the Firestore `Timestamp` to `LocalDateTime`
   (`Instant.ofEpochMilli(seconds*1000 + nanoseconds/1_000_000)`, system default zone) and compare
   field-by-field (date, `event_name`/title, description, location, color). If **any** field
   differs, build a new `PartyEntity` from the Firestore values (keeping the local
   `todoCount`/`completedTodoCount` counters) and `partyDao.insertParty(...)` (Room upsert),
   incrementing `updatedItems`.
4. **If it doesn't exist locally**: build a new `PartyEntity` from Firestore values (date defaults
   to `LocalDateTime.now()` if Firestore has none), insert it, `updatedItems++`.
5. Always then calls `syncEventTodos(eventId)` and `syncEventToBuys(eventId)`, adding their
   `updatedItems` counts.

`syncEventTodos(eventId)` / `syncEventToBuys(eventId)`:

- Calls `todoRepository.getTodosByEventId(eventId)` / `toBuyRepository.getToBuysByEventId(eventId)`
  — which return **live** Firestore `Flow`s (`callbackFlow` + `addSnapshotListener`) — and
  `.collect { ... }` on them.
- **Important consequence of `.collect`**: because these are live listener flows, `.collect` never
  completes on its own; each emission (initial snapshot, then any future remote change) re-runs
  the full reconciliation block. `syncEventTodos`/`syncEventToBuys` (and therefore
  `syncEvent`/`syncData`, which call them with plain `suspend` semantics) will **suspend
  indefinitely** on the first call unless the underlying Firestore listener is torn down —
  there's no `.first()`/`take(1)` here, so a caller awaiting `syncEvent(...)` as a one-shot
  operation would actually be waiting on an open real-time subscription (this is consistent with
  the flow's declared function returning after "one pass," but only because `.collect`'s lambda
  runs synchronously for every snapshot within the same suspended call).
- Inside each collected snapshot: loads local rows via `todoDao.getTodosByPartyIdSync(eventId)` /
  `toBuyDao.getToBuysByPartyIdSync(eventId)`, indexes them by ID
  (`associateBy { it.id }`), then for each Firestore item:
  - if a local row with the same ID exists and any field differs (title/name, completed/purchased,
    `assignedTo`, and for to-buys also `quantity`) → build an updated entity (preserving
    `isPriority` and, for to-buys, `estimatedPrice` from the local row) and upsert.
  - if no local row exists → insert a new entity with `isPriority = false` (`estimatedPrice = null`
    for to-buys).
- Errors from the Firestore flow are caught with `.catch { emptyList<...>() }`, though note this
  `catch` operator's lambda return value is discarded (it doesn't `emit(...)`), so it effectively
  swallows the flow's error without recovering a value — the outer `try/catch` around the whole
  function is what actually produces `SyncState.Error` for unhandled exceptions.

**Deletions are never pulled.** Nothing in the pull path removes local rows that no longer exist
in Firestore — `syncEventTodos`/`syncEventToBuys`/`syncEvent` only ever insert/update.

### Push flow: `pushLocalChanges()`

```
pushLocalChanges()
 ├─ currentUser = auth.currentUser  (throws if null)
 ├─ localEvents = partyDao.getAllPartiesSync()   // ALL local parties, every call
 └─ for each localEvent:
      ├─ firestoreEvent = eventRepository.getDocumentByIdSync(localEvent.id)
      │
      ├─ IF firestoreEvent exists:
      │    ├─ compare title/description/location/color/date(seconds) → if different,
      │    │    build FirestoreEvent (reusing existing participants/tobuys/todos arrays)
      │    │    and eventRepository.saveDocument(...)  [full overwrite]
      │    ├─ for each local todo of this party:
      │    │    ├─ if matching Firestore todo exists and differs → saveDocument (overwrite)
      │    │    └─ else → saveDocument (create) + eventRepository.addTodoToEvent(eventId, todoId)
      │    └─ for each local to-buy of this party: same pattern with addToBuyToEvent
      │
      └─ ELSE (event doesn't exist in Firestore yet):
           ├─ build a new FirestoreEvent with participants = {creator: currentUser.uid}
           ├─ eventRepository.saveDocument(...) → new eventId
           ├─ userRepository.addEventToUser(currentUser.uid, eventId, isCreator = true)
           └─ create every local todo/to-buy as new Firestore docs, registering each via
              addTodoToEvent / addToBuyToEvent
```

Every created/updated document increments `updatedItems`; the final `SyncState.Success(updatedItems)`
is returned once the entire local dataset has been walked, or `SyncState.Error(...)` on the first
uncaught exception.

**Conflict handling / merge strategy**: there is no vector clock, revision number, or
`updatedAt`/server-timestamp comparison anywhere in this file. Both directions use plain
**field-equality diffing** — "does the incoming value differ from what I already have?" — and
whichever side runs its sync last simply overwrites the other with its own values via `.set()`
(full document overwrite, not `.update()`, except for the array/map field patches in
`FirestoreEventRepository`/`FirestoreUserRepository`). This is effectively **last-write-wins**
with no timestamp comparison at all — it's whichever call executes last locally. Concretely:
- Two devices editing the same todo offline and both later calling `pushLocalChanges()` will race;
  the second `saveDocument()` wins and silently discards the first device's change.
- The only place with any transactional safety is `FirestoreUserRepositoryImpl.addEventToUser` /
  `removeEventFromUser`, which use `firestore.runTransaction` to protect the `events` map from
  concurrent read-modify-write races.

### Threading, triggers, and what's actually wired up

- No `Dispatchers.IO`/`withContext` switch appears inside `FirestoreSyncManagerImpl` itself —
  it relies on the suspend nature of the Firebase Kotlin Task-await extensions (`.await()`) and
  Room's own suspend DAO functions, which are main-safe by construction (Room dispatches to its
  own executor; Firestore's `Task` callbacks post back via its own dispatcher). Callers must
  invoke these `suspend fun`s from a coroutine (all feature repositories are called from
  ViewModel `viewModelScope` coroutines).
- **`pushLocalChanges()` is invoked from every feature-repository write path**, registered as a
  Koin `single<FirestoreSyncManager>` in `core/data/.../di/NetworkModule.kt` and injected into:
  - `home/data/.../repository/PartyRepositoryImpl.kt` — after `saveParty`, `saveParties`,
    `deleteParty`, `addParticipant`
  - `home/data/.../repository/TodoRepositoryImpl.kt` — after `saveTodo`, `saveTodos`,
    `updateTodoStatus`, `updateTodoPriority`, `deleteTodo`, `deleteTodosByParty`
  - `home/data/.../repository/ToBuyRepositoryImpl.kt` — after `saveToBuy`, `saveToBuys`,
    `updateToBuyStatus`, `updateToBuyPriority`, `deleteToBuy`, `deleteToBuysByParty`
  - `party/data/.../repository/PartyRepositoryImpl.kt` (the party-module adapter) — after
    `saveParty`, `saveParties`, `deleteParty`
  - `authentication/data/.../repository/AuthRepositoryImpl.kt` — after creating a Firestore user
    document during anonymous sign-in (`createAnonymousUser`) and account creation
    (`createAccount`)

  Because every one of these methods re-runs a **full local-dataset scan**
  (`partyDao.getAllPartiesSync()` and then all todos/to-buys of every party) on every single
  write, `pushLocalChanges()` is O(total local data) per call, not incremental — saving one todo
  triggers a full diff-and-push pass over every party, todo, and to-buy the user has locally.

- **`syncData()`/`syncEvent()`/`syncEventTodos()`/`syncEventToBuys()` (the pull path) are fully
  implemented but have zero callers anywhere in `app/`, `home/presentation/`, or
  `party/presentation/`** at the time of writing. There is no app-startup sync, no pull-to-refresh,
  and no QR-join hook that invokes them. In practice, "pulling" data currently happens only
  incidentally: `FirestoreEventRepository.getEventsByUserId` and the todo/to-buy `getBy*Id`
  queries expose **live Firestore listeners**, but nothing in the app subscribes to those flows
  either — reads in the UI go exclusively through Room `Flow`s from the DAOs. This means, as
  currently wired, a second device's changes will **not** appear locally unless/until something
  calls into this pull path.

## End-to-end walkthroughs

### A write (e.g. user checks off a todo)

1. UI calls `TodoRepository.updateTodoStatus(todoId, true)` (domain interface,
   `home/domain/repository/TodoRepository`).
2. `TodoRepositoryImpl.updateTodoStatus` (`home/data/.../repository/TodoRepositoryImpl.kt`):
   - `todoDao.updateTodoStatus(todoId, true)` — Room `UPDATE`, commits immediately to SQLite.
   - Any `Flow<List<Todo>>` collector (Compose screen observing `getTodosByParty`) recomposes
     immediately — the UI updates from Room alone, with **no dependency on Firestore**.
   - `syncManager.pushLocalChanges()` is then called (still inside the same `suspend fun`, so the
     UI update from step 2a already happened before this even starts).
3. `pushLocalChanges()` walks **every** local party (not just the one just touched), diffs each
   party/todo/to-buy against its Firestore counterpart, and `saveDocument()`s (full overwrite) any
   that differ — including the just-changed todo, whose `isCompleted` now differs from Firestore.
4. Firestore commits the write. Any other device with an **open real-time listener** on that
   `todos/{todoId}` document or a `whereEqualTo("event", eventId)` query would receive the update
   — but as noted above, no code in this app currently holds such a listener open, so today only
   the writing device's Room database reflects the change until another device calls
   `pushLocalChanges()` or one of the (currently unused) pull functions.

### A pull (`syncEvent(eventId)`, if/when invoked)

1. Caller (would be, e.g., a manual "refresh" action or app-start hook — none exists today) calls
   `syncManager.syncEvent(eventId)`.
2. `eventRepository.getDocumentByIdSync(eventId)` — one-shot Firestore read of `events/{eventId}`.
3. `partyDao.getPartyById(eventId)` — one-shot local Room read.
4. Field-by-field compare; if different (or the party is new locally), `partyDao.insertParty(...)`
   — this Room write causes every `Flow` observing that party (`getPartyById`,
   `getAllPartiesWithDetails`, etc.) to emit again, updating the UI.
5. `syncEventTodos(eventId)` — opens a live Firestore snapshot listener on
   `todos where event == eventId`; on the first (and any subsequent) snapshot, diffs against
   `todoDao.getTodosByPartyIdSync(eventId)` and upserts changed/new rows into Room, again driving
   any observing `Flow`s.
6. `syncEventToBuys(eventId)` — same pattern for `to_buys`.
7. Aggregate `updatedItems` returned as `SyncState.Success`.

```mermaid
sequenceDiagram
    participant UI as Compose UI (ViewModel)
    participant Repo as Feature Repository
    participant Room as Room DAOs (Party/Todo/ToBuy)
    participant Sync as FirestoreSyncManager
    participant FS as Firestore Repositories
    participant Cloud as Firestore

    Note over UI,Cloud: WRITE PATH (wired up today)
    UI->>Repo: updateTodoStatus(id, true)
    Repo->>Room: UPDATE todos SET isCompleted
    Room-->>UI: Flow<Todo> re-emits (UI updates now)
    Repo->>Sync: pushLocalChanges()
    Sync->>Room: getAllPartiesSync() + per-party todos/tobuys
    Sync->>FS: getDocumentByIdSync(...) per item
    FS->>Cloud: GET events/todos/to_buys
    Sync->>FS: saveDocument(...) for changed/new items
    FS->>Cloud: SET (overwrite) document

    Note over UI,Cloud: PULL PATH (implemented, no current caller)
    Sync->>FS: getDocumentByIdSync(eventId)
    FS->>Cloud: GET events/{eventId}
    Sync->>Room: getPartyById(eventId)
    Sync->>Room: insertParty(...) if different/new
    Sync->>FS: getTodosByEventId / getToBuysByEventId (live listener)
    FS->>Cloud: snapshot listener attached
    Cloud-->>FS: snapshot (initial + future changes)
    Sync->>Room: insertTodo/insertToBuy(...) per diffed item
    Room-->>UI: Flow re-emits, UI updates
```

## Summary of key characteristics

- **Offline-first**: all reads go through Room `Flow`s; the UI never awaits a network call.
- **Push is eager and exhaustive**: every local write (todo, to-buy, party, participant, new
  Firestore user) triggers a full re-scan-and-diff of the entire local dataset against Firestore,
  not just the changed row.
- **Pull is implemented but dormant**: `syncData`/`syncEvent`/`syncEventTodos`/`syncEventToBuys`
  exist and correctly reconcile Firestore → Room, but nothing in `app`, `home:presentation`, or
  `party:presentation` currently calls them, so cross-device updates aren't pulled automatically.
- **No real conflict resolution**: sync is plain last-write-wins via field-equality diffs and
  full-document `.set()` overwrites; the only transactional safety is in
  `FirestoreUserRepositoryImpl.addEventToUser`/`removeEventFromUser` (Firestore transactions on
  the `events` map).
- **No deletion propagation**: neither direction of sync deletes rows that vanished on the other
  side — only inserts/updates are ever applied.
- **Local-only fields are preserved across sync**: `PartyEntity.todoCount`/`completedTodoCount`,
  `TodoEntity.isPriority`, and `ToBuyEntity.isPriority`/`estimatedPrice` have no Firestore
  counterpart and are carried over from the existing local row (or defaulted) whenever a pulled
  document is applied.
