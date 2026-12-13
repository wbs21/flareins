# Changelog

All notable changes to FlareIns are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

**Versioning:** `versionName` is the single source of truth. It's a manually
controlled SemVer string (`major.minor.patch`) in `gradle.properties`.
`versionCode` must equal `MAJOR*10000 + MINOR*100 + PATCH`; the build fails if
it doesn't. `scripts/release.sh` bumps both.

The full release history of the upstream project this app derives from
lives in the upstream source tree, not here.

## [Unreleased]

## [1.4.3] - 2026-12-13

### Changed
- The Bloom attribution in Settings > About now shows the upstream project address as plain text instead of opening a browser.

## [1.4.2] - 2026-12-12

### Changed
- Restored the upstream Bloom attribution row in Settings > About.
- Bundled the license, notice, third-party and font-license files in the APK, and added an Open-source licenses viewer with a link to the unified GitHub page.

## [1.4.1] - 2026-12-12

### Changed
- The default light/dark themes are now shown as **FlareIns Light** and **FlareIns Dark**.
- Renamed the remaining internal theme, launcher-icon, deep-link and feature identifiers to FlareIns. Existing theme selections fall back to the FlareIns defaults, old deep links are no longer accepted, and the launcher icon is repaired on app update.

## [1.4.0] - 2026-12-11

### Added
- Vault backup catalog and restore flow with selectable restore points.
- Search filter panel and result views.
- Startup tasks for deferred initialization and clock-start recovery.

### Changed
- Modularized the codebase: attachment, agenda and Flare record code moved into dedicated modules, and the document/editor engines and LAN sync pipeline were split into smaller components.
- The Obsidian plugin now lives in its own repository, `wbs21/FlareIns-Companion`; plugin releases are versioned independently.
- Restored the Obsidian plugin identity to `flareins-companion` / **FlareIns Companion**.
- Renamed the distribution bundle to `flareins-companion-<version>.zip` and moved diagnostics to the companion plugin folder.

### Removed
- The `flareins-vault` plugin identity and its installation path. No settings, keys or device data are migrated.

## [1.3.1] - 2026-12-11

### Added
- Obsidian plugin localization: English, Simplified Chinese, Traditional Chinese, Japanese, German, Spanish and French, following the Obsidian language setting.
- A FlareIns sidebar icon with a custom capital F.
- Obsidian Tasks view: quick add, priority, scheduled/deadline dates, tags, grouped Overdue/Today/Upcoming lists.
- Obsidian Check-ins view: streak and best-streak stats plus an 84-day heatmap.
- Obsidian Accounting view: month navigation, category bars, six-month trend and per-month records.

### Changed
- Rebuilt all three Obsidian views with Obsidian-native tabs, cards, empty states and theme-aware CSS.
- The FlareIns sidebar icon now opens the Tasks view directly; check-ins and accounting remain available from the view tabs and command palette.

## [1.2.0] - 2026-12-11

### Added
- Full-vault Obsidian sync: the phone now browses, edits and syncs the whole `Vault/`, while Flare data lives under `Vault/FlareIns/`.
- Record-level task, check-in and accounting merges with stable ids, canonical-content hashes and shared tombstone journals.
- Deterministic record merges on both Android and the Obsidian plugin, plus tombstone GC gated by peer knowledge and a 30-day grace period.
- Explicit first-sync review with file counts and sample paths; the first sync never deletes.
- Native Obsidian Tasks, Check-ins and Accounting views with add, edit, delete, search and filters.
- Plugin server fallback record merge and hidden conflict copies under `.flareins/conflicts/`.
- A real-device LAN test path using `adb reverse` and the standalone plugin server.

### Changed
- Renamed the storage layout to `Vault/FlareIns/{tasks,checkins,account,notes}` and moved the notes engine root to the whole vault.
- Flare backups are limited to `Vault/FlareIns/`; note attachments stay beside their notes.
- The Obsidian plugin is now `flareins-vault` / **FlareIns** 1.2.0 with full-vault sync and views.
- `.org` and `.json` files transfer as UTF-8 text instead of base64.
- Accounting entries now use a Category instead of Purpose, support an optional Note, and statistics group only by Category. The entry editor is a bottom sheet like the task options, and recent categories sit directly under the category field. New check-in projects use the same bottom-sheet editor.

### Removed
- The old `flareins-companion` plugin id, its 0.8.6 zip, and notes-only sync assumptions. No data or protocol migration is provided.

## [1.1.0] - 2026-12-10

### Added
- Automatic settings backup in Settings > Backup: choose a folder and a cadence of 1 day, 3 days, 1 week, 2 weeks or 4 weeks.
- Accounting uses the same bottom-right add FAB as the task and note screens.

### Changed
- Sharing text or a link from another app now creates a normal Markdown note under `notes/` instead of routing into Capture/Inbox.
- Task quick-add and the task FAB always write `tasks.org`.

### Removed
- The entire Capture feature: templates, picker/editor, capture deep links, capture notification and widget, launcher shortcuts, settings page and backup fields.
- `inbox.org` as a special capture target.
- The unreachable full-screen attachment viewer, Settings search/reveal, untitled quick-add method, Notebook management/tree models, and empty Help/Tips/Bug/What's New resources.
- Dead settings setters for clocking, notes/editor, auto-archive, agenda widget and task sync; their runtime settings remain.

## [1.0.0] - 2026-12-09

### Added
- Tasks as local `.org` files under `tasks/`, with agenda, reminders, planning dates, completion and archiving.
- Obsidian-compatible Markdown notes under `notes/`, with frontmatter, Wiki links, tags, search, reading and editing.
- Notes-only LAN sync: device pairing, vector clocks, conflict copies, recovery and background sync.
- Local task backup and restore, plus an optional settings backup.

### Changed
- Split the task and note data roots so the two stores never mix.
- Simplified the settings surface to storage, notes sync, reminders and appearance.

### Removed
- The unreachable retired settings pages for notebooks, legacy sync and sync log, notes, agenda, clocking, widget, sharing, Roam, attachments, backup, bug report, tips, What's New and developer options.
