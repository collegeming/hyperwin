package dev.hyperwin.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import dev.hyperwin.app.Ui.dp
import dev.hyperwin.app.Ui.setSummary
import dev.hyperwin.app.Ui.spaced
import dev.hyperwin.app.Ui.themeColor
import com.google.android.material.R as M

/**
 * First-run slides: choose the ISO, size the machine, name the account, then watch the disk being
 * built. [onPrepare] gets the finished settings; progress comes back through [showProgress].
 */
class SetupFlow(
    private val ctx: Context,
    private val pickIso: () -> Unit,
    private val onPrepare: (Machine) -> Unit,
) {
    val machine: Machine = Machine.all(ctx).firstOrNull { !it.prepared } ?: Machine.create(ctx)
    private val hostCores = Runtime.getRuntime().availableProcessors()
    private val freeGb = (StatFs(ctx.filesDir.path).availableBytes shr 30).toInt()
    private var step = 0
    private var working = false

    private val stepLabel = Ui.text(ctx, M.attr.textAppearanceLabelLarge, M.attr.colorPrimary).apply { letterSpacing = 0.12f }
    private val headline = Ui.text(ctx, M.attr.textAppearanceHeadlineMedium)
    private val body = Ui.text(ctx, M.attr.textAppearanceBodyLarge, M.attr.colorOnSurfaceVariant)
    private val problem = Ui.text(ctx, M.attr.textAppearanceBodyMedium, M.attr.colorError).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE
    }
    private val page = FrameLayout(ctx)
    private val bar = LinearProgressIndicator(ctx).apply { max = 100; trackCornerRadius = ctx.dp(2) }
    private val back: MaterialButton = Ui.button(ctx, ctx.getString(R.string.shell_back), M.attr.materialButtonOutlinedStyle) { go(step - 1) }
    private val next: MaterialButton = Ui.button(ctx, ctx.getString(R.string.shell_next)) { advance() }

    // Page controls that outlive a page change.
    private var isoRow: LinearLayout? = null
    private val edition = Ui.field(ctx, ctx.getString(R.string.shell_setup_edition_hint), machine.imageIndex.toString(), InputType.TYPE_CLASS_NUMBER)
    private val user = Ui.field(ctx, ctx.getString(R.string.shell_setup_username_hint), machine.username, InputType.TYPE_CLASS_TEXT)
    private val password = Ui.field(ctx, ctx.getString(R.string.shell_setup_password_hint), machine.password,
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
    private val progressBar = LinearProgressIndicator(ctx).apply { max = 100; trackCornerRadius = ctx.dp(4); trackThickness = ctx.dp(8) }
    private val progressPercent = Ui.text(ctx, M.attr.textAppearanceDisplayMedium, M.attr.colorPrimary, "0%")
    private val progressMessage = Ui.text(ctx, M.attr.textAppearanceBodyLarge, M.attr.colorOnSurfaceVariant, ctx.getString(R.string.shell_setup_getting_ready)).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }

    private class Page(val title: String, val text: String, val next: String, val content: () -> View)

    private val pages = listOf(
        Page(ctx.getString(R.string.shell_setup_welcome_title),
            ctx.getString(R.string.shell_setup_welcome_text),
            ctx.getString(R.string.shell_setup_get_started)) { welcome() },
        Page(ctx.getString(R.string.shell_setup_iso_title),
            ctx.getString(R.string.shell_setup_iso_text),
            ctx.getString(R.string.shell_next)) { isoPage() },
        Page(ctx.getString(R.string.shell_setup_resources_title),
            ctx.getString(R.string.shell_setup_resources_text),
            ctx.getString(R.string.shell_next)) { resources() },
        Page(ctx.getString(R.string.shell_setup_account_title),
            ctx.getString(R.string.shell_setup_account_text),
            ctx.getString(R.string.shell_setup_set_up_windows)) { account() },
        Page(ctx.getString(R.string.shell_setup_progress_title),
            ctx.getString(R.string.shell_setup_progress_text),
            "") { progress() },
    )

    val view: View = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(themeColor(M.attr.colorSurface))
        addView(bar, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(Ui.column(ctx, stepLabel, headline.spaced(8), body.spaced(12), problem.spaced(12)).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(ctx.dp(32), ctx.dp(16), ctx.dp(24), ctx.dp(16))
            }, LinearLayout.LayoutParams(0, Ui.MATCH, 0.42f))
            addView(ScrollView(ctx).apply {
                isFillViewport = true
                addView(page.apply { setPadding(ctx.dp(8), ctx.dp(16), ctx.dp(32), ctx.dp(16)) })
            }, LinearLayout.LayoutParams(0, Ui.MATCH, 0.58f))
        }, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dp(32), ctx.dp(8), ctx.dp(32), ctx.dp(16))
            addView(back, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP))
            addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
            addView(next, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP))
        }, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
    }

    init {
        go(0)
    }

    /** True when Back was used inside the flow. */
    fun back(): Boolean {
        if (working || step == 0) return working
        go(step - 1)
        return true
    }

    private fun go(to: Int) {
        step = to.coerceIn(0, pages.lastIndex)
        val p = pages[step]
        stepLabel.text = when (step) {
            0 -> ctx.getString(R.string.shell_setup_step_welcome)
            pages.lastIndex -> ctx.getString(R.string.shell_setup_step_almost)
            else -> ctx.getString(R.string.shell_setup_step_of, step, pages.size - 2)
        }
        headline.text = p.title
        body.text = p.text
        problem.text = ""
        page.removeAllViews()
        page.addView(p.content(), FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.CENTER_VERTICAL))
        bar.setProgressCompat(step * 100 / pages.lastIndex, true)
        back.visibility = if (step in 1 until pages.lastIndex) View.VISIBLE else View.INVISIBLE
        next.visibility = if (step == pages.lastIndex) View.INVISIBLE else View.VISIBLE
        next.text = p.next
        headline.announceForAccessibility(p.title)
    }

    private fun advance() {
        val error = when (step) {
            1 -> if (machine.source.isEmpty()) ctx.getString(R.string.shell_setup_error_choose_iso) else null
            3 -> if (user.second.text.isNullOrBlank()) ctx.getString(R.string.shell_setup_error_enter_username) else null
            else -> null
        }
        if (error != null) {
            problem.text = error
            return
        }
        machine.imageIndex = edition.second.text.toString().toIntOrNull()?.coerceAtLeast(1) ?: 1
        machine.username = user.second.text.toString().trim().ifEmpty { machine.username }
        machine.password = password.second.text.toString()
        machine.save()
        if (step == pages.lastIndex - 1) startPrepare() else go(step + 1)
    }

    private fun startPrepare() {
        working = true
        go(pages.lastIndex)
        showProgress(0, ctx.getString(R.string.shell_setup_getting_ready))
        onPrepare(machine)
    }

    /** Jumps straight to the progress slide, for a prepare started from outside the flow. */
    fun showWorking() {
        working = true
        go(pages.lastIndex)
    }

    fun showProgress(percent: Int, message: String) {
        progressBar.setProgressCompat(percent, true)
        progressPercent.text = "$percent%"
        progressMessage.text = message
    }

    /** The build failed: say why and let the user go back and try again. */
    fun showFailure(message: String) {
        working = false
        problem.text = message
        back.visibility = View.VISIBLE
        problem.announceForAccessibility(message)
    }

    fun onIsoPicked(uri: Uri) {
        runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        machine.source = uri.toString()
        machine.sourceName = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: uri.lastPathSegment.orEmpty()
        machine.save()
        isoRow?.setSummary(machine.sourceName)
        problem.text = ""
    }

    private fun welcome() = Ui.section(ctx, ctx.getString(R.string.shell_setup_next_steps_title),
        Ui.row(ctx, ctx.getString(R.string.shell_setup_iso_title), ctx.getString(R.string.shell_setup_next_step_iso_text)),
        Ui.row(ctx, ctx.getString(R.string.shell_setup_next_step_hardware_title), ctx.getString(R.string.shell_setup_next_step_hardware_text)),
        Ui.row(ctx, ctx.getString(R.string.shell_setup_next_step_account_title), ctx.getString(R.string.shell_setup_next_step_account_text)),
    )

    private fun isoPage(): View {
        (edition.first.parent as? LinearLayout)?.removeView(edition.first)
        edition.first.helperText = ctx.getString(R.string.shell_setup_iso_helper)
        val row = Ui.row(ctx, ctx.getString(R.string.shell_setup_selected_file), machine.sourceName.ifEmpty { ctx.getString(R.string.shell_setup_none_yet) }).also { isoRow = it }
        return Ui.column(ctx,
            Ui.section(ctx, ctx.getString(R.string.shell_setup_iso_section), row),
            Ui.button(ctx, ctx.getString(R.string.shell_setup_choose_iso), M.attr.materialButtonOutlinedStyle, R.drawable.ic_folder) { pickIso() }.spaced(16, Ui.WRAP),
            edition.first.spaced(24),
        )
    }

    private fun gb(mb: Int) = if (mb % 1024 == 0) "${mb / 1024} GB" else "%.1f GB".format(mb / 1024f)

    private fun coreLabel(count: Int): String = when {
        count <= 1 -> ctx.getString(R.string.shell_setup_cores_one)
        count >= hostCores -> ctx.getString(R.string.shell_setup_cores_all, hostCores)
        hostCores >= 4 && count == hostCores / 2 -> ctx.getString(R.string.shell_setup_cores_half, count)
        else -> ctx.getString(R.string.shell_setup_cores, count)
    }

    private fun resources(): View {
        val clampedCores = machine.cpuCount.coerceIn(1, hostCores.coerceAtLeast(1))
        val coreValue = Ui.text(ctx, M.attr.textAppearanceBodyLarge, M.attr.colorPrimary, coreLabel(clampedCores))
        val memoryValue = Ui.text(ctx, M.attr.textAppearanceBodyLarge, M.attr.colorPrimary, gb(machine.memoryMb))
        // Whole 8 GB steps above the minimum, leaving a little of the phone's free space alone.
        val diskMax = Machine.MIN_DISK_GB + (minOf(256, maxOf(Machine.MIN_DISK_GB + 8, freeGb - 4)) - Machine.MIN_DISK_GB) / 8 * 8
        machine.diskSizeGb = machine.diskSizeGb.coerceIn(Machine.MIN_DISK_GB, diskMax)
        val diskValue = Ui.text(ctx, M.attr.textAppearanceBodyLarge, M.attr.colorPrimary, "${machine.diskSizeGb} GB")
        return Ui.section(ctx, ctx.getString(R.string.shell_setup_machine_section),
            Ui.row(ctx, ctx.getString(R.string.shell_setup_processor_cores), "", coreValue).apply { minimumHeight = ctx.dp(40) },
            Ui.slider(ctx, 1f, maxOf(2, hostCores).toFloat(), 1f, clampedCores.toFloat(), { coreLabel(it.toInt()) }) {
                machine.cpuCount = it.toInt().coerceIn(1, hostCores.coerceAtLeast(1))
                coreValue.text = coreLabel(machine.cpuCount)
            }.apply {
                contentDescription = ctx.getString(R.string.shell_setup_processor_cores_desc)
                isEnabled = hostCores > 1
                setPadding(ctx.dp(12), 0, ctx.dp(12), 0)
            },
            Ui.row(ctx, ctx.getString(R.string.shell_setup_memory), "", memoryValue).apply { minimumHeight = ctx.dp(40) },
            Ui.slider(ctx, Machine.MIN_MEMORY_MB.toFloat(), HomeScreen.maxMemoryMb(ctx).toFloat(), 512f, machine.memoryMb.toFloat(), { gb(it.toInt()) }) {
                machine.memoryMb = it.toInt()
                memoryValue.text = gb(machine.memoryMb)
            }.apply { contentDescription = ctx.getString(R.string.shell_setup_memory_desc); setPadding(ctx.dp(12), 0, ctx.dp(12), 0) },
            Ui.row(ctx, ctx.getString(R.string.shell_setup_disk_size), ctx.getString(R.string.shell_setup_free_space, freeGb), diskValue).apply { minimumHeight = ctx.dp(40) },
            Ui.slider(ctx, Machine.MIN_DISK_GB.toFloat(), diskMax.toFloat(), 8f, machine.diskSizeGb.toFloat(), { "${it.toInt()} GB" }) {
                machine.diskSizeGb = it.toInt()
                diskValue.text = "${machine.diskSizeGb} GB"
            }.apply { contentDescription = ctx.getString(R.string.shell_setup_disk_size_desc); setPadding(ctx.dp(12), 0, ctx.dp(12), ctx.dp(8)) },
        )
    }

    private fun account(): View {
        listOf(user.first, password.first).forEach { (it.parent as? LinearLayout)?.removeView(it) }
        password.first.endIconMode = com.google.android.material.textfield.TextInputLayout.END_ICON_PASSWORD_TOGGLE
        return Ui.column(ctx, user.first, password.first.spaced(16), tuning().spaced(20))
    }

    // Edit this installation's draft before advance() saves it, never the active Windows disk.
    private fun tuning(): View {
        fun option(title: Int, detail: Int, selected: Boolean, update: (Boolean) -> Unit) =
            Ui.switchRow(ctx, ctx.getString(title), ctx.getString(detail), selected) { update(it) }
        return Ui.section(ctx, ctx.getString(R.string.home_section_windows_setup),
            Ui.text(ctx, M.attr.textAppearanceBodySmall, M.attr.colorOnSurfaceVariant,
                ctx.getString(R.string.home_windows_setup_intro)).apply {
                setPadding(ctx.dp(20), ctx.dp(14), ctx.dp(20), ctx.dp(8))
            },
            option(R.string.home_db_telemetry, R.string.home_db_telemetry_summary, machine.dbTelemetry) { machine.dbTelemetry = it },
            option(R.string.home_db_cortana, R.string.home_db_cortana_summary, machine.dbCortana) { machine.dbCortana = it },
            option(R.string.home_db_superfetch, R.string.home_db_superfetch_summary, machine.dbSuperfetch) { machine.dbSuperfetch = it },
            option(R.string.home_db_search, R.string.home_db_search_summary, machine.dbSearch) { machine.dbSearch = it },
            option(R.string.home_db_background, R.string.home_db_background_summary, machine.dbBackground) { machine.dbBackground = it },
            option(R.string.home_db_gamebar, R.string.home_db_gamebar_summary, machine.dbGameBar) { machine.dbGameBar = it },
            option(R.string.home_db_tips, R.string.home_db_tips_summary, machine.dbTips) { machine.dbTips = it },
        )
    }

    private fun progress(): View {
        listOf(progressPercent, progressBar, progressMessage).forEach { (it.parent as? LinearLayout)?.removeView(it) }
        return Ui.column(ctx, progressPercent, progressBar.spaced(12), progressMessage.spaced(16))
    }
}
