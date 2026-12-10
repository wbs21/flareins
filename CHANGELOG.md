# Changelog

All notable changes to FlareIns are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

**Versioning:** `versionName` is the single source of truth. It's a manually
controlled SemVer string (`major.minor.patch`) in `gradle.properties`.
`versionCode` must equal `MAJOR*10000 + MINOR*100 + PATCH`; the build fails if
it doesn't. `scripts/release.sh` bumps both.

The full release history of the upstream Bloom project this app derives from
lives in the Bloom source tree, not here.

## [Unreleased]

### Changed
- Accounting entries now use a Category instead of Purpose, support an optional Note, and statistics group only by Category. The entry editor is a bottom sheet like the task options, and recent categories sit directly under the category field. New check-in projects use the same bottom-sheet editor.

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
- The unreachable Bloom settings pages for notebooks, legacy sync and sync log, notes, agenda, clocking, widget, sharing, Roam, attachments, backup, bug report, tips, What's New and developer options.
