# Yiqi (意栖)

> **Where thoughts settle, and actions find their way home.**

<img src="design/icon.svg" width="88" align="right" alt="Yiqi app icon">

Yiqi is a personal productivity and capture app for **Windows and Android** (Ideas · Tasks · Habits · Notes), built with Kotlin Multiplatform and Compose Multiplatform. It is **offline-first**: everything works without an account or server, your data stays on your device with complete offline backups, and optional multi-device sync is provided by a lightweight self-hosted server in this repository.

[![CI](https://github.com/worldfei97/yiqi/actions/workflows/ci.yml/badge.svg)](https://github.com/worldfei97/yiqi/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/worldfei97/yiqi?display_name=tag&label=Release)](https://github.com/worldfei97/yiqi/releases)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
![Platform](https://img.shields.io/badge/platform-Windows%20%7C%20Android-4778E8)

**Get started**: [Documentation index (Chinese)](docs/README.md) · [Windows getting started](docs/user/windows-getting-started.md) · [Backup & migration](docs/user/backup-and-migration.md) · [Build from source](#development-and-build) · **Feedback**: [Issues](https://github.com/worldfei97/yiqi/issues) · [中文 README](README.md)

## Version notice

> ⚠️ **The current `master` source version is 1.4.0 and has NOT yet been released as an installable package.** The latest publicly available Windows package is still **v1.1.0** (v1.2.0 only has a source tag). The old Windows packages (v1.1.0 / v1.2.0 sources) contain legacy project-cleanup logic that may **unbind project tasks and soft-delete projects** on startup. **Do not open existing project data with them.**
>
> Keep an independent ZIP backup before upgrading or recovering. See the [Windows migration and cross-platform compatibility guide (Chinese)](docs/windows-migration.md) and [Backup & migration (Chinese)](docs/user/backup-and-migration.md) for recovery steps, protection mechanisms, and compatibility ranges. History: [CHANGELOG](CHANGELOG.md) / [Releases](https://github.com/worldfei97/yiqi/releases) (download entry will be updated after 1.4.0 passes release verification).

## Showcase (preview 1.4.0 · fictional demo data)

These images are rendered offscreen from the real Windows UI of the current source in an isolated profile with fictional demo data, and are labelled as a preview version. They are **not** screenshots of a published package and contain no real user data.

![Yiqi Windows main window](design/showcase/windows-main.png)

*Windows main window: Today's tasks, the four-domain sidebar, and "My projects".*

![Project status kanban](design/showcase/windows-project-kanban.png)

*Project status kanban: Todo / In progress / Waiting / Done.*

![Project relationship graph](design/showcase/windows-project-graph.png)

*Project graph: All projects → project → main tasks → multi-level subtasks.*

## One example: from an idea to the calendar

Take "Home move" as an example on Windows:

1. **Capture an idea**: Type or record "Call the moving company" in Ideas, convert it to a task and move it into the "Home move" project without a date — it becomes an **unscheduled project task**.
2. **Keep it out of the agenda**: Unscheduled project tasks stay inside the project; they never appear in Today / Next 7 days / Plan / Calendar and never trigger reminders.
3. **Break it down**: Split "Confirm Saturday's moving truck" into steps such as "Check the packing list" and "Confirm the elevator slot", with multi-level subtasks.
4. **Schedule it**: Once the time is confirmed, choose "+ Schedule" and pick Saturday 09:00. Only then does the task enter the agenda and calendar.
5. **Review in the calendar**: Use the week/day/month timeline in Calendar; the project calendar also has a bottom "Unscheduled" bar for one-click scheduling.
6. **Link a note**: Link or create a "Moving cost list" note inside the project and attach a quote image. Archiving or deleting a project never deletes linked notes or attachments.

**Another example**: use a status kanban for a "Product release" work project (Todo / In progress / Waiting / Done; "Waiting" can carry a follow-up date that never changes scheduling or reminders), combine weekly study tasks with Markdown reading notes in a "Reading & learning" project, and start from 6 built-in templates for travel prep, home renovation, client delivery, and more. Work, personal life, and learning share the same project model.

## Four core domains

| Domain | Purpose | Highlights |
|---|---|---|
| **Ideas** | Quick capture of fleeting thoughts | Text, photos/screenshots, hold-to-talk voice recording, Windows `Ctrl+Alt+Y` global quick-capture bar and `Ctrl+V` paste; convert to task, habit, note, or project main task |
| **Tasks** | Things to do on a definite date | **Regular tasks require a date** (optional time range, high/medium/low priority, multi-level subtasks, custom reminder offsets). On Windows: explicit multi-project model with five persisted project views (List / Status kanban / Calendar / Priority quadrants / 4-level Graph); **project tasks may be unscheduled**, and unscheduled tasks never enter the agenda or reminders; Today focus, five sections, next-7-days drag rescheduling, combined filters, multi-select batch actions, and 30-step undo |
| **Habits** | Long-term recurring practices | Daily / selected weekdays / N times per week, single or counted goals (e.g. 8 glasses of water), time-of-day groups, streaks, monthly backfill calendar and yearly heatmap; **rolls over each day without piling up overdue anxiety** |
| **Notes** | Anything worth keeping | Custom lists, pinning, Markdown body, **image / video / audio** attachments with two-way galleries, playback and native recording |

Also included:

- **Strong reminders**: Android alarm-level full-screen reminders, sound/vibrate options and background keep-alive; Windows single-instance tray resident app, always-on-top reminder window, wake-from-sleep catch-up and auto start.
- **Calm paper-like UI and desktop pets**: 8 accent colors, system dark/light, adaptive three-column shell starting at `840 × 580`, draggable sidebar/detail drawer, WCAG 2.1 automatic contrast tokens, comfortable/compact task lists. Windows includes 6 2.5D desktop pets (custom reminders, pomodoro timer, taskbar walking, window seating, cursor-following eyes) and experimental VRM 3D characters.
- **Offline escape hatches**: Local SQLite is always the source of truth (Schema v9, 12 synced fact tables plus internal `app_meta`). ZIP backups (`data.json + media/`, `Backup.SCHEMA = 19`) work across platforms and import legacy `schema = 13`–`18`; optional password encryption (PBKDF2-HMAC-SHA256 + AES-256-GCM, media included), daily rolling plaintext auto backups (keep 7 by default), and 30-day trash auto purge.
- **Upgrade and recovery protection**: Before opening an older database on Windows, a consistent `pre-upgrade-*` snapshot is created and verified; on failure migration is blocked. Importing old backups or upgrading detects legacy cleanup damage (project tombstones / unbinding) and protects those records so they are not propagated by sync.

## Platform differences

| Capability | Windows desktop | Android |
|---|---|---|
| UI | Adaptive desktop shell, draggable sidebar/drawer, dual-density lists, debounced global search | Bottom four-tab touch UI, drawer lists, bottom-sheet editors |
| Project management | Full five views, templates, bidirectional project-note links, batch move and undo | Project list and core project management on the same schema and sync contract |
| Reminders | Tray resident, always-on-top reminder window, wake catch-up, global hotkey `Ctrl+Alt+Y` | `AlarmManager` alarm-level full-screen reminders, background keep-alive |
| Media | Native recording and waveform playback, screenshot paste | Camera / recording / video picker, system share and SAF export |
| Extras | 2.5D desktop pets, experimental VRM 3D characters, branded Chinese MSI, portable ZIP | Lightweight standalone app, Android notifications and shortcuts |
| Data contracts | Shared: Schema v9, Backup v19, sync protocol v2 | Same |

## Offline backup and optional self-hosting

- **Offline-first**: all four domains, reminders, and local backups work without an account or server.
- **ZIP backup**: export plain or password-encrypted ZIPs containing projects, multi-level subtasks, kanban state, linked notes, templates, and media. A `pre-import-*` safety copy is created before import, media is validated in a temp directory before swapping, and a failed import never corrupts the current database.
- **Optional sync**: the `server` module (`yiqi-sync`) provides email/password auth, device management, monotonic `server_seq` incremental sync (LWW conflict resolution with out-of-order replay), and SHA-256 content-addressed media deduplication. A `pre-sync-*.zip` is generated before the first sync and merging pauses if it cannot be written. Sync protocol **v2** rejects legacy Windows clients pushing project tombstones or task unbinds.
- See [server deployment & upgrade (Chinese)](docs/self-hosting/deployment.md) and [architecture overview (Chinese)](docs/architecture/overview.md).

## Tech stack and modules

- **Kotlin Multiplatform**: `shared` / `androidApp` / `desktopApp` / `server`.
- **UI**: Compose Multiplatform (Jetpack Compose on Android, Compose Desktop on Windows).
- **Database**: SQLDelight 2.x (one schema for both clients); server uses SQLite in WAL mode.
- **Serialization**: kotlinx.serialization shared by ZIP backup and HTTP incremental sync.
- **Single business layer**: QuickAdd parser, HabitMath, TaskGrouper, TaskTime, TaskReschedule, TaskActions, Reminds, ProjectMath/ProjectActions/ProjectTemplates, TaskEditMerge, SubtaskEditing, Backup, and SyncEngine live in `shared` with JVM unit tests.
- **Platform differences** use `expect/actual`: alarms, notifications, recording/audio playback, auto start, preferences.

```text
shared/      cross-platform business core, SQLDelight Schema v9, Backup v19, SyncEngine v2
androidApp/  Android client (Jetpack Compose)
desktopApp/  Windows desktop client (Compose Desktop, tray, pets, MSI)
server/      yiqi-sync self-hosted server (Kotlin JVM 17 + SQLite WAL)
e2e/         layered E2E scripts and offline fixtures
design/      icon source, generator tools, public showcase images
docs/        user / self-hosting / development / architecture / archive docs
scripts/     doc & YAML checks, unified local verification, release rehearsal
```

## Development and build

Requirements: JDK 17 (`JAVA_HOME`), Android SDK (`ANDROID_HOME` or `local.properties`, `compileSdk 35` / `build-tools 35`), Gradle Wrapper 8.9. Versions: Kotlin 2.2.21 / Compose Multiplatform 1.9.0 / AGP 8.7.3 / material3 1.9.0 / SQLDelight 2.4.1. Add `--offline` when the Gradle cache is complete.

```powershell
# Shared core JVM tests (Schema v9 / Backup v19 / SyncEngine, etc.)
.\gradlew.bat :shared:jvmTest

# Server tests / Windows desktop tests
.\gradlew.bat :server:test
.\gradlew.bat :desktopApp:test

# Android debug build
.\gradlew.bat :androidApp:assembleDebug

# Run Windows desktop app / build distributable (exe + app + runtime)
.\gradlew.bat :desktopApp:run
.\gradlew.bat :desktopApp:createDistributable

# Self-hosted server distribution
.\gradlew.bat :server:installDist

# Unified local verification (doc check, YAML check, Gradle, E2E, release rehearsal)
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\verify.ps1
```

- Environment, debugging, offline builds: [Development setup (Chinese)](docs/development/setup.md)
- Test layers, verification entry, instrumentation discipline, verified scope: [Testing & verification (Chinese)](docs/development/testing.md)
- Windows MSI, signed APK, portable ZIP, controlled draft release workflow: [Release process (Chinese)](docs/development/release.md)
- Contributing: [CONTRIBUTING.md](CONTRIBUTING.md) · Security: [SECURITY.md](SECURITY.md) · Third-party notices: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)

## Documentation

- [Documentation index (Chinese)](docs/README.md)
- Users: [Windows getting started](docs/user/windows-getting-started.md) · [Backup & migration](docs/user/backup-and-migration.md) · [Multi-project guide](docs/windows-project-management.md) · [Migration & compatibility](docs/windows-migration.md)
- Self-hosting: [Server deployment & upgrade](docs/self-hosting/deployment.md)
- Contributors: [Development setup](docs/development/setup.md) · [Testing](docs/development/testing.md) · [Release](docs/development/release.md) · [Architecture](docs/architecture/overview.md) · [Windows UI guidelines](docs/windows-ui-guidelines.md)
- Archive: [Historical index](docs/archive/README.md) · [Roadmap](docs/roadmap.md) · [3D pet rendering](docs/pet3d.md)

## License

Licensed under the [MIT License](LICENSE). Third-party components and resources: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
