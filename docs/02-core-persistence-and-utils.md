# Core Persistence and Utilities

This document covers the shared Room persistence layer (`core:data`, excluding the Firebase
sync package) and the shared utility/domain modules `core:utils` and `core:domain`. It also
notes the current (empty) state of `core:network` and `core:presentation`.

All code comments and KDoc in these files are written in French, per project convention; this
document translates/paraphrases them into English while keeping identifiers verbatim.

---

## 1. `core:data` — Room database

### 1.1 `ATouteDatabase`

File: `core/data/src/main/java/com/martodev/atoute/core/data/db/ATouteDatabase.kt`

`ATouteDatabase` is the single Room database shared by every feature module. It is an
`abstract class` extending `RoomDatabase`, annotated `@Database` and `@TypeConverters(DateConverters::class)`.

| Property | Value |
|---|---|
| Database name (file) | `atoute_db` |
| Version | `3` |
| `exportSchema` | `true` (schema JSON export is configured via KSP, see §1.6) |
| Entities | `PartyEntity`, `ParticipantEntity`, `TodoEntity`, `ToBuyEntity`, `UserEntity` |
| Type converters | `DateConverters` (applied database-wide) |

**DAOs exposed** (abstract accessor functions):

| Accessor | DAO type |
|---|---|
| `partyDao()` | `PartyDao` |
| `todoDao()` | `TodoDao` |
| `toBuyDao()` | `ToBuyDao` |
| `participantDao()` | `ParticipantDao` |
| `userDao()` | `UserDao` |

**Singleton construction.** The companion object holds a `@Volatile` singleton `instance` and
a thread-safe `getInstance(context: Context)` that lazily builds the database via
`Room.databaseBuilder(...)` with `DATABASE_NAME = "atoute_db"`, applying the two migrations
below. There is no `fallbackToDestructiveMigration()` — the migrations must succeed or the app
will crash on schema mismatch.

**Migrations:**

| Migration | Change |
|---|---|
| `MIGRATION_1_2` (v1 → v2) | `ALTER TABLE parties ADD COLUMN todoCount INTEGER NOT NULL DEFAULT 0` and `ALTER TABLE parties ADD COLUMN completedTodoCount INTEGER NOT NULL DEFAULT 0` |
| `MIGRATION_2_3` (v2 → v3) | `CREATE TABLE IF NOT EXISTS users (...)` — introduces the `users` table (see `UserEntity` below) |

Both migrations are registered via `.addMigrations(MIGRATION_1_2, MIGRATION_2_3)` when the
database is built.

### 1.2 `DatabaseInitializer` and the offline-first flow

File: `core/data/src/main/java/com/martodev/atoute/core/data/db/DatabaseInitializer.kt`

`DatabaseInitializer` is a small startup service constructed with the `Context` and the four
"content" DAOs (`PartyDao`, `TodoDao`, `ToBuyDao`, `ParticipantDao` — note `UserDao` is **not**
injected here). Its only public entry point is:

```kotlin
fun initializeDatabaseIfNeeded(scope: CoroutineScope)
```

It tracks two boolean flags in a private `SharedPreferences` file named `database_prefs`:

- `is_db_initialized` — whether first-run initialization has already happened.
- `is_db_migrated` — read but currently unused beyond being read (no branch acts on it in this
  file).

When not yet initialized, it launches a coroutine on `Dispatchers.IO` that currently does
nothing but flip `is_db_initialized` to `true` in `SharedPreferences` (wrapped in try/catch with
`Log.e` on failure) — it does **not** seed any rows into Room itself. In other words, despite
its name, this class no longer performs bulk data seeding; actual population of Room happens
through normal app usage and through `FirestoreSyncManager`'s pull-from-Firestore reconciliation
(covered separately, in the Firebase sync layer docs). `DatabaseInitializer`'s role in the
offline-first flow is limited to a one-time startup marker/guard, invoked from
`ATouteApplication` at app launch, ensuring initialization logic runs at most once per install.

It is registered as a Koin `single` in `databaseModule` (see §1.7).

### 1.3 Entities

All entities live in `core/data/src/main/java/com/martodev/atoute/core/data/entity/`.

#### `PartyEntity` (table `parties`)

File: `entity/PartyEntity.kt`

| Field | Type | Notes |
|---|---|---|
| `id` | `String` | `@PrimaryKey` |
| `title` | `String` | |
| `date` | `LocalDateTime` | Stored via `DateConverters` (epoch millis) |
| `location` | `String` | default `""` |
| `description` | `String` | default `""` |
| `color` | `Long?` | nullable, default `null` |
| `todoCount` | `Int` | default `0` — added in migration v1→v2 |
| `completedTodoCount` | `Int` | default `0` — added in migration v1→v2 |

No foreign keys (root entity). `@TypeConverters(DateConverters::class)` is also declared at the
entity level (redundant with the database-level declaration, but explicit).

#### `TodoEntity` (table `todos`)

File: `entity/TodoEntity.kt`

| Field | Type | Notes |
|---|---|---|
| `id` | `String` | `@PrimaryKey` |
| `title` | `String` | |
| `isCompleted` | `Boolean` | default `false` |
| `assignedTo` | `String?` | nullable |
| `partyId` | `String` | FK → `PartyEntity.id` |
| `isPriority` | `Boolean` | default `false` |

Foreign key: `partyId` → `PartyEntity(id)`, `onDelete = CASCADE`. Indexed on `partyId`.

#### `ToBuyEntity` (table `to_buys`)

File: `entity/ToBuyEntity.kt`

| Field | Type | Notes |
|---|---|---|
| `id` | `String` | `@PrimaryKey` |
| `title` | `String` | |
| `quantity` | `Int` | default `1` |
| `estimatedPrice` | `Float?` | nullable |
| `isPurchased` | `Boolean` | default `false` |
| `assignedTo` | `String?` | nullable |
| `partyId` | `String` | FK → `PartyEntity.id` |
| `isPriority` | `Boolean` | default `false` |

Foreign key: `partyId` → `PartyEntity(id)`, `onDelete = CASCADE`. Indexed on `partyId`.

#### `ParticipantEntity` (table `participants`)

File: `entity/ParticipantEntity.kt`

| Field | Type | Notes |
|---|---|---|
| `id` | `Long` | `@PrimaryKey(autoGenerate = true)`, default `0` |
| `name` | `String` | |
| `partyId` | `String` | FK → `PartyEntity.id` |
| `userId` | `String` | default `""`; Firebase user id of the participant |

Foreign key: `partyId` → `PartyEntity(id)`, `onDelete = CASCADE`. Indexed on both `partyId` and
`userId` (the `userId` index supports "which parties is this user part of" lookups).

#### `UserEntity` (table `users`)

File: `entity/UserEntity.kt` — introduced by `MIGRATION_2_3`.

| Field | Type | Notes |
|---|---|---|
| `id` | `String` | `@PrimaryKey` |
| `username` | `String` | |
| `email` | `String?` | nullable |
| `isPremium` | `Boolean` | |
| `drinksAlcohol` | `Boolean` | dietary/preference flag |
| `isHalal` | `Boolean` | dietary/preference flag |
| `isVegetarian` | `Boolean` | dietary/preference flag |
| `isVegan` | `Boolean` | dietary/preference flag |
| `allergies` | `String` | comma-separated list of allergies (free text) |

No foreign keys (root entity). Includes bidirectional mapping helpers to the domain model:

- `fun toDomainCoreModel(): CoreUser` — instance method.
- `companion object fun fromDomainCoreModel(user: CoreUser): UserEntity` — factory.

Both map every field 1:1 with `core:domain`'s `CoreUser` (see §2).

### 1.4 Relation ("POJO") classes

These are not `@Entity`-annotated tables; they are Room relation projections used by DAO
queries that need joined data.

#### `PartyWithDetails`

File: `entity/PartyWithDetails.kt`

```kotlin
data class PartyWithDetails(
    @Embedded val party: PartyEntity,
    @Relation(parentColumn = "id", entityColumn = "partyId") val participants: List<ParticipantEntity>,
    @Relation(parentColumn = "id", entityColumn = "partyId") val todos: List<TodoEntity>,
    @Relation(parentColumn = "id", entityColumn = "partyId") val toBuys: List<ToBuyEntity>
)
```

Embeds a `PartyEntity` plus its full graph of participants, todos, and to-buy items, each
joined on `PartyEntity.id == <child>.partyId`. Used by `PartyDao.getAllPartiesWithDetails()`
and `PartyDao.getPartyWithDetailsById()`.

#### `TodoWithPartyColor`

File: `entity/TodoWithPartyColor.kt`

```kotlin
data class TodoWithPartyColor(
    @Embedded val todo: TodoEntity,
    val partyColor: Long?
)
```

A lightweight join projection (todo + its parent party's `color`) built for `LEFT JOIN`
queries in `TodoDao`, so UI lists can color-code todos by their party without loading the full
`PartyEntity`.

### 1.5 Entity-relationship overview

```
PartyEntity (parties)
  PK id
      │
      │ 1---N  (onDelete = CASCADE)
      ├── ParticipantEntity (participants)   FK partyId, idx(partyId), idx(userId)
      ├── TodoEntity        (todos)          FK partyId, idx(partyId)
      └── ToBuyEntity        (to_buys)        FK partyId, idx(partyId)

UserEntity (users)
  PK id
  (no DB-level FK to ParticipantEntity.userId or TodoEntity.assignedTo/ToBuyEntity.assignedTo;
   those are loosely-coupled string references resolved at the repository/domain layer,
   typically against the Firebase user id)
```

- Every child table (`participants`, `todos`, `to_buys`) cascades on delete from `parties`,
  so deleting a `PartyEntity` removes all its participants, todos, and shopping items.
- `UserEntity` is standalone: `ParticipantEntity.userId`, `TodoEntity.assignedTo`, and
  `ToBuyEntity.assignedTo` all store a Firebase user id as plain `String`, but none of these
  are declared as Room `@ForeignKey`s against `users` — they are informal references.
- `PartyWithDetails` and `TodoWithPartyColor` are read-only, non-persisted composition/join
  shapes layered on top of the tables above.

### 1.6 DAOs

All DAOs live in `core/data/src/main/java/com/martodev/atoute/core/data/dao/`. Almost every
read query is exposed twice: once as a reactive `Flow` and once as a `suspend fun ...Sync`
one-shot equivalent (used by code paths — such as Firestore sync — that need a snapshot rather
than a subscription).

#### `PartyDao`

| Method | Returns | Notes |
|---|---|---|
| `getAllPartiesWithDetails()` | `Flow<List<PartyWithDetails>>` | `@Transaction`; ordered by `date ASC` |
| `getPartyWithDetailsById(partyId)` | `Flow<PartyWithDetails?>` | `@Transaction` |
| `getAllParties()` | `Flow<List<PartyEntity>>` | ordered by `date ASC` |
| `getAllPartiesSync()` | `List<PartyEntity>` (suspend) | one-shot, ordered by `date ASC` |
| `getPartyById(partyId)` | `PartyEntity?` (suspend) | |
| `getPartiesByParticipantId(userId)` | `Flow<List<PartyEntity>>` | `INNER JOIN` on `participants.userId` |
| `getPartiesByParticipantIdSync(userId)` | `List<PartyEntity>` (suspend) | sync version of the above |
| `insertParty(party)` | `Long` (suspend) | `OnConflictStrategy.REPLACE` |
| `insertParties(parties)` | `Unit` (suspend) | bulk insert, `REPLACE` |
| `updateParty(party)` | `Unit` (suspend) | `@Update` |
| `updateTodoCounts(partyId, todoCount, completedTodoCount)` | `Unit` (suspend) | targeted `UPDATE` of the counter columns |
| `deleteParty(party)` | `Unit` (suspend) | `@Delete` |
| `deletePartyById(partyId)` | `Unit` (suspend) | `DELETE FROM parties WHERE id = :partyId` |

#### `TodoDao`

| Method | Returns | Notes |
|---|---|---|
| `getAllTodos()` | `Flow<List<TodoEntity>>` | |
| `getAllTodosWithPartyColor()` | `Flow<List<TodoWithPartyColor>>` | `LEFT JOIN parties` |
| `getPriorityTodosWithPartyColor()` | `Flow<List<TodoWithPartyColor>>` | filters `isPriority = 1`, joined with party color |
| `getPriorityTodos()` | `Flow<List<TodoEntity>>` | filters `isPriority = 1` |
| `getTodosByPartyId(partyId)` | `Flow<List<TodoEntity>>` | |
| `getTodosByPartyIdWithColor(partyId)` | `Flow<List<TodoWithPartyColor>>` | joined |
| `getTodosByPartyIdSync(partyId)` | `List<TodoEntity>` (suspend) | |
| `getTodoById(todoId)` | `TodoEntity?` (suspend) | |
| `insertTodo(todo)` | `Unit` (suspend) | `REPLACE` |
| `insertTodos(todos)` | `Unit` (suspend) | bulk, `REPLACE` |
| `updateTodo(todo)` | `Unit` (suspend) | `@Update` |
| `updateTodoPriority(todoId, isPriority)` | `Unit` (suspend) | targeted `UPDATE` |
| `updateTodoStatus(todoId, isCompleted)` | `Unit` (suspend) | targeted `UPDATE` |
| `deleteTodo(todo)` | `Unit` (suspend) | `@Delete` |
| `deleteTodoById(todoId)` | `Unit` (suspend) | |
| `deleteTodosByPartyId(partyId)` | `Unit` (suspend) | bulk delete for cleanup/cascade-adjacent use cases |

#### `ToBuyDao`

| Method | Returns | Notes |
|---|---|---|
| `getAllToBuys()` | `Flow<List<ToBuyEntity>>` | |
| `getPriorityToBuys()` | `Flow<List<ToBuyEntity>>` | filters `isPriority = 1` |
| `getToBuysByPartyId(partyId)` | `Flow<List<ToBuyEntity>>` | |
| `getToBuysByPartyIdSync(partyId)` | `List<ToBuyEntity>` (suspend) | |
| `getToBuyById(toBuyId)` | `ToBuyEntity?` (suspend) | |
| `insertToBuy(toBuy)` | `Unit` (suspend) | `REPLACE` |
| `insertToBuys(toBuys)` | `Unit` (suspend) | bulk, `REPLACE` |
| `updateToBuy(toBuy)` | `Unit` (suspend) | `@Update` |
| `updateToBuyPriority(toBuyId, isPriority)` | `Unit` (suspend) | targeted `UPDATE` |
| `updateToBuyStatus(toBuyId, isPurchased)` | `Unit` (suspend) | targeted `UPDATE` |
| `deleteToBuy(toBuy)` | `Unit` (suspend) | `@Delete` |
| `deleteToBuyById(toBuyId)` | `Unit` (suspend) | |
| `deleteToBuysByPartyId(partyId)` | `Unit` (suspend) | |

#### `ParticipantDao`

| Method | Returns | Notes |
|---|---|---|
| `getAllParticipants()` | `Flow<List<ParticipantEntity>>` | |
| `getParticipantsByPartyId(partyId)` | `Flow<List<ParticipantEntity>>` | |
| `getParticipantsByPartyIdSync(partyId)` | `List<ParticipantEntity>` (suspend) | |
| `getParticipationsByUserId(userId)` | `Flow<List<ParticipantEntity>>` | all parties a user participates in |
| `getParticipationsByUserIdSync(userId)` | `List<ParticipantEntity>` (suspend) | |
| `isUserParticipant(partyId, userId)` | `Boolean` (suspend) | `SELECT EXISTS(...)` |
| `insertParticipant(participant)` | `Unit` (suspend) | `REPLACE` |
| `insertParticipants(participants)` | `Unit` (suspend) | bulk, `REPLACE` |
| `deleteParticipant(participant)` | `Unit` (suspend) | `@Delete` |
| `deleteParticipantsByPartyId(partyId)` | `Unit` (suspend) | |
| `deleteParticipationsByUserId(userId)` | `Unit` (suspend) | removes a user from all parties (e.g. on sign-out cleanup) |

#### `UserDao`

| Method | Returns | Notes |
|---|---|---|
| `getUserById(id)` | `Flow<UserEntity?>` | note: this is a `Flow`, unlike most single-row lookups elsewhere which are `suspend` |
| `getUserByEmail(email)` | `UserEntity?` (suspend) | |
| `insertUser(user)` | `Long` (suspend) | `OnConflictStrategy.REPLACE` |
| `updateUser(user)` | `Unit` (suspend) | `@Update` |
| `deleteUser(user)` | `Unit` (suspend) | `@Delete` |
| `deleteUserById(id)` | `Unit` (suspend) | |
| `deleteAllUsers()` | `Unit` (suspend) | wipes the entire `users` table |

### 1.7 `util/DateConverters.kt`

File: `core/data/src/main/java/com/martodev/atoute/core/data/util/DateConverters.kt`

A single Room `TypeConverter` class (declared on the database via
`@TypeConverters(DateConverters::class)` and redundantly on `PartyEntity`) that bridges
`java.time.LocalDateTime` to the `Long` (epoch millisecond) column type SQLite understands:

| Function | Direction |
|---|---|
| `fromTimestamp(value: Long?): LocalDateTime?` | `Long` (epoch millis, system default zone) → `LocalDateTime` |
| `dateToTimestamp(date: LocalDateTime?): Long?` | `LocalDateTime` → `Long` (epoch millis, system default zone) |

Both are null-safe (`?.let { ... }` / safe-call chains), so `null` dates round-trip to `null`
columns. Conversion always goes through `ZoneId.systemDefault()`, i.e. dates are stored/read in
the device's local timezone, not UTC — worth knowing if data is later inspected across devices
with different zones.

### 1.8 Dependency injection — `di/DatabaseModule.kt`

File: `core/data/src/main/java/com/martodev/atoute/core/data/di/DatabaseModule.kt`

Exposes `val databaseModule = module { ... }` (Koin), providing, all as `single`:

- `ATouteDatabase` — via `ATouteDatabase.getInstance(androidContext())`.
- `PartyDao`, `TodoDao`, `ToBuyDao`, `ParticipantDao`, `UserDao` — each resolved by calling the
  corresponding accessor on the injected `ATouteDatabase`.
- `DatabaseInitializer` — constructed with `androidContext()` and the four content DAOs
  (`partyDao`, `todoDao`, `toBuyDao`, `participantDao`).

### 1.9 Dependency injection — `di/NetworkModule.kt`

File: `core/data/src/main/java/com/martodev/atoute/core/data/di/NetworkModule.kt`

Despite living in `core:data` (not the presently-empty `core:network` module — see §4), this is
the Koin module that wires up Firebase and the sync layer. It provides, all as `single`:

- `Firebase.firestore` and `Firebase.auth` (Firebase KTX singletons).
- `FirestoreUserRepository` → `FirestoreUserRepositoryImpl`
- `FirestoreEventRepository` → `FirestoreEventRepositoryImpl`
- `FirestoreTodoRepository` → `FirestoreTodoRepositoryImpl`
- `FirestoreToBuyRepository` → `FirestoreToBuyRepositoryImpl`
- `FirestoreSyncManager` → `FirestoreSyncManagerImpl`

The Firestore repository implementations and `FirestoreSyncManager` internals themselves (the
`firebase/` package) are out of scope for this document — see the Firebase sync layer
documentation.

### 1.10 Room schema export — configuration note

`core/data/build.gradle.kts` configures KSP to export Room schemas:

```kotlin
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
    arg("room.expandProjection", "true")
}
```

This means schema JSON files for `ATouteDatabase` should be written to
`core/data/schemas/com.martodev.atoute.core.data.db.ATouteDatabase/`. At the time of writing,
no such directory exists — the only checked-in Room schema JSONs in the repo are legacy files
under `home/data/schemas/com.martodev.atoute.home.data.db.ATouteDatabase/` (versions `1` and
`2`, package `com.martodev.atoute.home.data.db.ATouteDatabase`), predating the database's move
into `core:data`. A fresh debug/release build of `core:data` will regenerate the schema history
under `core/data/schemas/` going forward; the `home/data/schemas` files are stale artifacts and
do not reflect the current entity set (e.g. they lack `todoCount`/`completedTodoCount` on
`parties` and the `users` table, since they only go up to database version 2).

---

## 2. `core:domain` — `CoreUser`

File: `core/domain/src/main/java/com/martodev/atoute/core/domain/model/CoreUser.kt`

The only model in `core:domain`. A plain `data class` (no Android/Room dependency) representing
a user across the app:

| Field | Type | Default |
|---|---|---|
| `id` | `String` | — |
| `username` | `String` | — |
| `email` | `String?` | `null` |
| `isPremium` | `Boolean` | `false` |
| `drinksAlcohol` | `Boolean` | — (required) |
| `isHalal` | `Boolean` | — (required) |
| `isVegetarian` | `Boolean` | — (required) |
| `isVegan` | `Boolean` | — (required) |
| `allergies` | `String` | — (required) |

This is the domain-layer counterpart to `UserEntity` (§1.3); `UserEntity.toDomainCoreModel()`
and `UserEntity.fromDomainCoreModel(...)` convert between the two 1:1, field for field. The
four dietary booleans plus `allergies` model per-user food preferences/restrictions, presumably
surfaced when planning food/drink for a party.

---

## 3. `core:utils`

### 3.1 `QrCodeUtils.kt`

File: `core/utils/src/main/java/com/martodev/atoute/core/utils/QrCodeUtils.kt`

A single `object QrCodeUtils` with one function:

```kotlin
fun generateQrCode(content: String, width: Int, height: Int, margin: Int = 1): Bitmap
```

It is a thin wrapper around ZXing's `QRCodeWriter`:

- Error correction level: `ErrorCorrectionLevel.H` (highest, most redundant) for reliability.
- `EncodeHintType.MARGIN` set from the `margin` parameter (default `1`).
- `EncodeHintType.CHARACTER_SET` forced to `"UTF-8"`.
- Renders the resulting `BitMatrix` into an `android.graphics.Bitmap` pixel-by-pixel (black
  for set modules, white otherwise).

**Important scope note:** `QrCodeUtils` only renders a QR bitmap from an arbitrary `String`; it
does **not** define or validate the party-sharing payload format itself. The actual QR payload
format (the string that gets encoded/decoded for "share this party via QR code") is defined
elsewhere in the codebase:

- **Encoding** happens in `party:presentation`'s `QrCodeShareDialog` (file
  `party/presentation/src/main/java/com/martodev/atoute/party/presentation/components/QrCodeShareDialog.kt`),
  which receives an already-formatted `eventData: String?` and simply calls
  `QrCodeUtils.generateQrCode(eventData, 300, 300)`.
- **Decoding/validation** happens in `home:presentation`'s `HomeViewModel.processScannedQrCode(eventData: String)`
  (file `home/presentation/src/main/java/com/martodev/atoute/home/presentation/HomeViewModel.kt`),
  which is the effective source of truth for the wire format. It parses `eventData` as follows:

  - Top-level fields are `|`-delimited (`eventData.split("|")`), with **at least 7 parts**
    required (otherwise treated as `"Format de QR code invalide"` / invalid format):

    | Index | Field | Parsing |
    |---|---|---|
    | 0 | `id` | raw string (not reused — a fresh party id is generated locally on import) |
    | 1 | `title` | raw string |
    | 2 | `dateStr` | `LocalDateTime.parse(dateStr)`; falls back to `LocalDateTime.now()` on failure |
    | 3 | `location` | raw string |
    | 4 | `colorStr` | `colorStr.toLong()`; falls back to `0xFF2196F3` (blue) on failure |
    | 5 | `description` | raw string |
    | 6 | `participantsStr` | comma-separated (`,`) list of participant names/ids, filtered for blanks |
    | 7 (optional) | `todosStr` | present only if `parts.size > 7`; otherwise empty |
    | 8 (optional) | `toBuysStr` | present only if `parts.size > 8`; otherwise empty |

  - `todosStr` is a comma-separated (`,`) list of todo items, each item itself `::`-delimited
    with at least 5 sub-fields: `[0]` (unused/skipped — a new UUID is generated locally),
    `[1] title`, `[2] isCompleted` (`toBoolean()`), `[3] assignedTo` (empty string treated as
    `null`), `[4] isPriority` (`toBoolean()`).
  - `toBuysStr` is a comma-separated (`,`) list of to-buy items, each `::`-delimited with at
    least 7 sub-fields: `[0]` (unused/skipped), `[1] title`, `[2] quantity` (`toIntOrNull()`,
    default `1`), `[3] estimatedPrice` (`toFloatOrNull()`, nullable), `[4] isPurchased`
    (`toBoolean()`), `[5] assignedTo` (empty treated as `null`), `[6] isPriority`
    (`toBoolean()`).

  On successful parse, a brand-new `partyId` (`UUID.randomUUID()`) is generated locally — the
  scanned party is **duplicated** into the scanning device's own party list rather than linked
  by shared id, and each parsed todo/toBuy also gets a fresh UUID.

  This whole encode/decode pair is out of `core:utils`' scope but documented here because the
  task specifically calls for the QR payload format used in party sharing; the format itself is
  owned by `home:presentation` (decode) and `party:presentation` (encode), not by `core:utils`,
  which remains a generic bitmap-rendering helper only.

### 3.2 `ValidationUtils.kt`

File: `core/utils/src/main/java/com/martodev/atoute/core/utils/ValidationUtils.kt`

A single `object ValidationUtils` centralizing simple validation rules to avoid duplicating them
across features:

| Function | Signature | Validation rules (all must pass; any failure → `false`) |
|---|---|---|
| `validatePartyData` | `(title: String, date: LocalDateTime, location: String): Boolean` | `title` not blank; `date` is not before `LocalDateTime.now()`; `location` not blank |
| `validateTodoData` | `(title: String, partyId: String): Boolean` | `title` not blank; `partyId` not blank |
| `validateToBuyData` | `(title: String, quantity: Int, partyId: String): Boolean` | `title` not blank; `quantity > 0`; `partyId` not blank |
| `validateUserPreferences` | `(username: String): Boolean` | `username` not blank |

These are plain, dependency-free (aside from `java.time.LocalDateTime`) pure functions —
suitable for reuse from ViewModels/use cases in any feature module without pulling in Android
or Room. A unit test suite exists at
`core/utils/src/test/java/com/martodev/atoute/core/utils/ValidationUtilsTest.kt`.

---

## 4. Empty modules: `core:network`, `core:presentation`

Per the project's module layout, `core:network` and `core:presentation` currently contain no
production code — only the default Android library scaffolding (e.g. placeholder
`ExampleInstrumentedTest.kt` / `ExampleUnitTest.kt` files, no `main` sources of substance). All
networking-adjacent DI (Firebase/Firestore/Auth wiring) that one might expect in `core:network`
currently lives in `core:data`'s `di/NetworkModule.kt` instead (see §1.9), and there is no
shared Compose UI/theming code in `core:presentation` at this time.
