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
