// i18n: debug-build test hooks, never translate
package com.rrajath.grove.debug

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import com.flareins.app.data.ConflictCopyStore
import com.flareins.app.lan.ConflictType
import com.flareins.app.lan.FileState
import com.flareins.app.lan.LanSyncState
import com.flareins.app.lan.SyncConflictRecord
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.ui.notes.renameNote
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import com.rrajath.grove.BuildConfig
import com.rrajath.grove.vault.TestVaultHook
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Test-only activation of the directory-vault hook, driven by extras on
 * `MainActivity`'s launch intent so Maestro (Layer 3) and the `:macrobenchmark`
 * module (Layer 4) can start from a populated vault with no SAF picker and no
 * onboarding.
 *
 * ```
 * adb shell am start -n com.rrajath.grove.debug/com.rrajath.grove.MainActivity \
 *   --ez grove_test_direct_vault true --ez grove_test_seed true
 * ```
 *
 * Every entry point is a no-op unless [BuildConfig.TEST_HOOKS], which is on for
 * the `debug` and `benchmark` build types and off for `release` (R8 then
 * dead-strips this). The `.org` fixtures the small seed reads are only copied
 * into those two variants' assets (`copy{Debug,Benchmark}TestFixtures` in
 * `app/build.gradle.kts`).
 */
object DebugTestVault {

    const val EXTRA_DIRECT_VAULT = "grove_test_direct_vault"
    const val EXTRA_SEED = "grove_test_seed"

    /**
     * String extra naming a fixture set to seed instead of the flat `.org`
     * fixtures. `attachments` ([DebugTestAttachments]) seeds notes with their
     * attachment folders.
     */
    const val EXTRA_SEED_SET = "grove_test_seed_set"

    /** Boolean extra: wipe the test vault, so the next flow starts clean. */
    const val EXTRA_CLEANUP = "grove_test_cleanup"

    /**
     * Int extra: when > 0, seed a large *synthetic* vault instead of the bundled
     * fixtures — [size] small notebooks plus one [LARGE_OUTLINE_HEADINGS]-heading
     * outline, for the scroll benchmarks.
     */
    const val EXTRA_VAULT_SIZE = "grove_test_vault_size"

    /**
     * Int extra: seed this many Markdown notes into the FlareIns notes vault
     * (`files/flareins/vault/notes`) so perf runs can measure a large Notes
     * list on a release-like build. Implies skipping onboarding.
     */
    const val EXTRA_NOTES_SIZE = "grove_test_notes_size"

    /**
     * Int extra, with [EXTRA_NOTES_SIZE]: also write this many JPEG attachments
     * (1200x800) and embed them in the first N seeded notes, exercising the
     * list's thumbnail decode and prefetch path.
     */
    const val EXTRA_NOTES_IMAGES = "grove_test_notes_images"

    /**
     * Boolean extra: create a note with two imported attachments (through the
     * engine, so asset records exist) plus a second note that references one of
     * them. Used to verify delete-with-attachments and shared-attachment
     * protection on a device without touching the photo picker.
     */
    const val EXTRA_ASSET_NOTE = "grove_test_asset_note"

    /**
     * Boolean extra: seed two modify-modify conflicts with their remote JSON
     * copies, so the sync settings screen can exercise batch resolution on a
     * device without a live desktop.
     */
    const val EXTRA_CONFLICTS = "grove_test_conflicts"

    /**
     * Boolean extra: rename `rename-target.md` to `renamed-target` through the
     * real renameNote path, so a device can verify file naming and wiki-link
     * rewriting without driving the IME.
     */
    const val EXTRA_RENAME_TEST = "grove_test_rename"

    /**
     * Boolean extra, with [EXTRA_VAULT_SIZE]: the large vault also carries
     * clock data for the clock perf gate. Every notebook gets a scheduled TODO
     * with logged time (Agenda rows), and the outline opens with a long,
     * scheduled-today heading that has an open clock (one clock running).
     */
    const val EXTRA_CLOCK = "grove_test_clock"

    private const val LARGE_OUTLINE_HEADINGS = 500

    /** Body lines under the clocked heading, so Read mode has something to scroll. */
    private const val CLOCKED_BODY_LINES = 150

    /** The open clock's age at seed time. */
    private const val CLOCK_AGE_MINUTES = 25L

    /** Hours per reseed bucket, well under `ClockService`'s 12 h stale threshold. */
    private const val CLOCK_RESEED_HOURS = 4

    /** Directory name under the app's external files dir used as the test vault root. */
    private const val VAULT_DIR = "testvault"

    /**
     * Non-`.org` marker file holding a signature of whatever seed last populated
     * [VAULT_DIR]. The scroll benchmarks launch COLD × 10 iterations, so
     * `applyFromLaunchIntent` runs ~10 times per test; without this guard each
     * run would `wipe` + rewrite ~560 files, bumping every mtime and forcing the
     * app to fully re-index the vault before the Notebooks list appears, which
     * blew past the launch timeout on a slow emulator. When the signature
     * already matches, seeding is a no-op and only the first iteration pays the
     * write + index cost.
     *
     * The signature covers the seed *shape* (kind + counts), not file contents,
     * so after changing the generated `.org` bodies below, delete the vault dir
     * (or bump a count) to force a reseed.
     */
    private const val SEED_MARKER = ".grove-seed"

    /** Called from `MainActivity.onCreate` before content is set. */
    fun applyFromLaunchIntent(context: Context, intent: Intent?) {
        if (!BuildConfig.TEST_HOOKS || intent == null) return
        if (!intent.getBooleanExtra(EXTRA_DIRECT_VAULT, false)) return

        val root = File(context.getExternalFilesDir(null), VAULT_DIR).apply { mkdirs() }
        val notesSize = intent.getIntExtra(EXTRA_NOTES_SIZE, 0)
        if (notesSize > 0) {
            seedNotes(
                context = context,
                count = notesSize,
                images = intent.getIntExtra(EXTRA_NOTES_IMAGES, 0),
            )
        }
        if (intent.getBooleanExtra(EXTRA_ASSET_NOTE, false)) seedAssetNote(context)
        if (intent.getBooleanExtra(EXTRA_CONFLICTS, false)) seedConflicts(context)
        if (intent.getBooleanExtra(EXTRA_RENAME_TEST, false)) {
            val app = context.applicationContext as? GroveApplication
            if (app != null && app.notesEngine.vault.exists("rename-target.md")) {
                runCatching { renameNote(app.notesEngine, "rename-target.md", "renamed-target") }
            }
        }
        val size = intent.getIntExtra(EXTRA_VAULT_SIZE, 0)
        when {
            intent.getBooleanExtra(EXTRA_CLEANUP, false) -> DebugTestAttachments.wipe(root)
            size > 0 -> seedLarge(root, size, intent.getBooleanExtra(EXTRA_CLOCK, false))
            intent.getStringExtra(EXTRA_SEED_SET) == DebugTestAttachments.SET_NAME -> DebugTestAttachments.seedVault(root)
            intent.getBooleanExtra(EXTRA_SEED, false) -> seed(context, root)
        }
        TestVaultHook.useDirectory(root)
    }

    /** Wipe [root] and rewrite it from the debug/benchmark APK's bundled `.org` fixtures. */
    private fun seed(context: Context, root: File) {
        val names = context.assets.list("fixtures").orEmpty().filter { it.endsWith(".org") }
        val signature = "fixtures:" + names.sorted().joinToString(",")
        if (isSeeded(root, signature)) return
        wipe(root)
        names.forEach { name ->
            context.assets.open("fixtures/$name").use { input ->
                File(root, name).outputStream().use { input.copyTo(it) }
            }
        }
        markSeeded(root, signature)
    }

    /** Seeds two pending conflicts whose remote versions are stored beside the notes. */
    private fun seedConflicts(context: Context) {
        val app = context.applicationContext as? GroveApplication ?: return
        val engine = app.notesEngine
        val state = LanSyncState(context)
        state.clearConflicts()
        val now = System.currentTimeMillis()
        listOf("conflict-one", "conflict-two").forEachIndexed { index, stem ->
            val path = "$stem.md"
            val local = "# $stem\n\nlocal $index\n"
            val remote = "# $stem\n\nremote $index\n"
            engine.createNoteIfAbsent(path, local)
            val remoteCopy = ConflictCopyStore.pathFor(path, engine.vault::exists, now)
            ConflictCopyStore.write(
                engine = engine,
                sourcePath = path,
                targetPath = remoteCopy,
                content = remote.toByteArray(),
                side = "remote",
                createdAt = now,
            )
            state.addConflict(
                SyncConflictRecord(
                    path = path,
                    conflictPath = null,
                    remoteConflictPath = remoteCopy,
                    kind = "modify-modify",
                    localHash = sha256(local),
                    remoteHash = sha256(remote),
                    createdAt = now,
                    localState = FileState.LIVE,
                    remoteState = FileState.LIVE,
                    conflictType = ConflictType.MODIFY_MODIFY,
                ),
            )
        }
        // The service may have loaded the old list before this seed ran.
        app.notesSync.refreshConflicts()
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }

    /** Seeds a delete-attachments scenario through the real notes engine. */
    private fun seedAssetNote(context: Context) {
        val app = context.applicationContext as? GroveApplication ?: return
        val engine = app.notesEngine
        val note = "asset-delete-test.md"
        val sharedNote = "asset-delete-shared.md"
        engine.createNoteIfAbsent(
            note,
            "# asset-delete-test\n\n" +
                "![[attachments/test-asset.png]]\n\n![[attachments/test-shared.png]]\n",
        )
        engine.createNoteIfAbsent(
            sharedNote,
            "# asset-delete-shared\n\n![[attachments/test-shared.png]]\n",
        )
        listOf("test-asset.png", "test-shared.png").forEach { name ->
            val path = "attachments/$name"
            if (engine.vault.exists(path)) return@forEach
            val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
                .apply { eraseColor(Color.rgb(200, 80, 80)) }
            val bytes = ByteArrayOutputStream().use { output ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
                output.toByteArray()
            }
            bitmap.recycle()
            engine.importAsset(
                input = ByteArrayInputStream(bytes),
                path = path,
                name = name,
                mime = "image/png",
                linkedFrom = note,
            )
        }
    }

    /** Writes [count] synthetic Markdown notes for the Notes-list benchmarks. */
    private fun seedNotes(context: Context, count: Int, images: Int) {
        val dir = File(context.filesDir, "flareins/vault/notes").apply { mkdirs() }
        val signature = "notes:$count:$images:v2"
        val marker = File(dir, SEED_MARKER)
        if (runCatching { marker.readText() }.getOrNull() == signature) return
        dir.listFiles()?.forEach { file ->
            if (file.name != SEED_MARKER) file.deleteRecursively()
        }
        repeat(count) { index ->
            val number = index + 1
            File(dir, "seed-%04d.md".format(number)).writeText(
                "# Seed note $number\n\nBody line for note $number.\n\n#seed\n",
            )
        }
        if (images > 0) {
            val attachments = File(dir, "attachments").apply { mkdirs() }
            val bitmap = Bitmap.createBitmap(1200, 800, Bitmap.Config.ARGB_8888)
                .apply { eraseColor(Color.rgb(80, 140, 220)) }
            try {
                val imageCount = images.coerceAtMost(count)
                repeat(imageCount) { index ->
                    val name = "seed-image-$index.jpg"
                    File(attachments, name).outputStream().use { output ->
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, output)
                    }
                    // Put images on the newest notes so they appear at the top
                    // of the UPDATED-sorted list.
                    val number = count - imageCount + index + 1
                    File(dir, "seed-%04d.md".format(number)).writeText(
                        "# Seed note $number\n\n![[attachments/$name]]\n\n#seed\n",
                    )
                }
            } finally {
                bitmap.recycle()
            }
        }
        marker.writeText(signature)
    }

    /**
     * Wipe [root] and fill it with generated content sized for the scroll
     * benchmarks: [notebooks] short files plus one long single-file outline.
     */
    private fun seedLarge(root: File, notebooks: Int, clock: Boolean = false) {
        val now = LocalDateTime.now()
        // The clocked seed dates its schedules and open clock from now, so it
        // reseeds per day and per [CLOCK_RESEED_HOURS] bucket: the clock never
        // goes stale (which would raise the resolve dialog mid-benchmark).
        val clockTag = if (clock) ":clock:${now.toLocalDate()}:${now.hour / CLOCK_RESEED_HOURS}" else ""
        val signature = "large:$notebooks:$LARGE_OUTLINE_HEADINGS$clockTag"
        if (isSeeded(root, signature)) return
        wipe(root)
        val today = now.toLocalDate()
        File(root, "big-outline.org").writeText(
            buildString {
                append("#+TITLE: Big Outline\n\n")
                if (clock) {
                    append("* TODO Clocked heading\n")
                    append("SCHEDULED: ${active(today)}\n")
                    append(":LOGBOOK:\n")
                    append("CLOCK: ${inactive(now.minusMinutes(CLOCK_AGE_MINUTES))}\n")
                    append(closedClock(now.minusDays(1), 60))
                    append(":END:\n")
                    repeat(CLOCKED_BODY_LINES) { i -> append("Body paragraph ${i + 1} of the clocked heading.\n\n") }
                }
                repeat(LARGE_OUTLINE_HEADINGS) { i ->
                    append("* Heading ${i + 1}\n")
                    append("  Body line for heading ${i + 1}.\n")
                }
            },
        )
        repeat(notebooks) { i ->
            val task = if (!clock) {
                ""
            } else {
                "* TODO Task ${i + 1}\nSCHEDULED: ${active(today.plusDays((i % 7).toLong()))}\n" +
                    ":LOGBOOK:\n" + closedClock(now.minusDays(2L + i % 5), 15 + (i % 4) * 15) + ":END:\n"
            }
            File(root, "notebook-%03d.org".format(i + 1)).writeText(
                "#+TITLE: Notebook ${i + 1}\n\n* Item A\n  Note body.\n* Item B\n$task",
            )
        }
        markSeeded(root, signature)
    }

    private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd EEE", Locale.ENGLISH)
    private val MINUTE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd EEE HH:mm", Locale.ENGLISH)

    private fun active(day: LocalDate): String = "<${DAY.format(day)}>"

    private fun inactive(at: LocalDateTime): String = "[${MINUTE.format(at)}]"

    /** A closed `CLOCK:` line of [minutes] starting at [start], newline-terminated. */
    private fun closedClock(start: LocalDateTime, minutes: Int): String {
        val cookie = "%d:%02d".format(minutes / 60, minutes % 60)
        return "CLOCK: ${inactive(start)}--${inactive(start.plusMinutes(minutes.toLong()))} =>  $cookie\n"
    }

    /** True when [root] was last seeded with exactly [signature] (see [SEED_MARKER]). */
    private fun isSeeded(root: File, signature: String): Boolean =
        runCatching { File(root, SEED_MARKER).takeIf { it.isFile }?.readText() }.getOrNull() == signature

    private fun markSeeded(root: File, signature: String) {
        runCatching { File(root, SEED_MARKER).writeText(signature) }
    }

    private fun wipe(root: File) {
        root.listFiles()?.forEach { it.deleteRecursively() }
    }
}
