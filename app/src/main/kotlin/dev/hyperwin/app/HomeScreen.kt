package dev.hyperwin.app

import android.app.ActivityManager
import android.content.Context
import com.google.android.material.materialswitch.MaterialSwitch
import android.widget.Toast
import android.os.Build
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.hyperwin.app.Ui.dp
import dev.hyperwin.app.Ui.setSummary
import dev.hyperwin.app.Ui.spaced
import dev.hyperwin.app.Ui.themeColor
import com.google.android.material.R as M

/** The settings screen: start Windows on the left, what can be changed on the right. */
class HomeScreen(
    private val ctx: Context,
    private val prefs: SharedPreferences,
    private val actions: Actions,
) {
    private val liveOptionTag = "hyperwin.settings.liveOption"

    interface Actions {
        fun startOrReturn()
        fun shutDown()
        fun forceStop()
        fun showLogs()
        fun reinstall()
        fun importDriver(done: ((String?) -> Unit)? = null)
        fun importDxvk(done: ((String?) -> Unit)? = null)
        fun updateGuestDrivers()
        fun onScreenSizeChanged()
    }

    private val title = Ui.text(ctx, M.attr.textAppearanceDisplaySmall)
    private val status = Ui.text(ctx, M.attr.textAppearanceBodyLarge, M.attr.colorOnSurfaceVariant).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val specs = Ui.text(ctx, M.attr.textAppearanceBodyMedium, M.attr.colorOnSurfaceVariant)
    private val primary: MaterialButton = Ui.button(ctx, ctx.getString(R.string.home_start_windows), icon = R.drawable.ic_play) { actions.startOrReturn() }
    private val shutDown: MaterialButton = Ui.button(ctx, ctx.getString(R.string.home_shut_down), M.attr.materialButtonOutlinedStyle, R.drawable.ic_power) { actions.shutDown() }
    private val restartNote = Ui.text(ctx, M.attr.textAppearanceBodySmall, M.attr.colorOnSurfaceVariant,
        ctx.getString(R.string.home_restart_note))
    private val settings = Ui.column(ctx)

    val view: View = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        setBackgroundColor(themeColor(M.attr.colorSurface))
        val left = Ui.column(ctx,
            Ui.text(ctx, M.attr.textAppearanceLabelLarge, M.attr.colorPrimary, "HYPERWIN").apply { letterSpacing = 0.12f },
            title.spaced(8),
            status.spaced(4),
            specs.spaced(12),
            primary.spaced(28),
            shutDown.spaced(8),
        ).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dp(32), ctx.dp(16), ctx.dp(24), ctx.dp(16))
        }
        addView(left, LinearLayout.LayoutParams(0, Ui.MATCH, 0.38f))
        addView(ScrollView(ctx).apply {
            isFillViewport = true
            clipToPadding = false
            addView(settings.apply { setPadding(ctx.dp(8), ctx.dp(8), ctx.dp(24), ctx.dp(32)) })
        }, LinearLayout.LayoutParams(0, Ui.MATCH, 0.62f))
    }

    /** Rebuilds the settings for the active machine and the VM's state. */
    fun refresh(running: Boolean, statusText: String) {
        val machine = Machine.active(ctx)
        title.text = machine?.name ?: ctx.getString(R.string.home_windows)
        status.text = statusText
        primary.text = if (running) ctx.getString(R.string.home_return_to_windows) else ctx.getString(R.string.home_start_windows)
        primary.isEnabled = machine?.prepared == true
        shutDown.visibility = if (running) View.VISIBLE else View.GONE
        settings.removeAllViews()
        if (machine == null) return
        showSpecs(machine)
        listOf(
            "display" to display(machine),
            "graphics" to graphics(),
            "input" to input(),
            "debloat" to debloat(machine),
            "network" to network(machine),
            "files" to files(),
            "performance" to performance(machine),
            "startup" to startup(),
            "advanced" to advanced(running, machine),
            "about" to about(),
        ).map { (key, section) ->
            preserveLiveOptions(section, key)
        }.forEach {
            settings.addView(it, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        }
        restartNote.visibility = if (running) View.VISIBLE else View.GONE
        settings.addView(restartNote.apply { setPadding(ctx.dp(20), ctx.dp(16), ctx.dp(20), 0) })
    }

    fun setStatus(text: String) { status.text = text }

    /** Hides non-live details behind a clear action; live controls stay in the section body. */
    private fun preserveLiveOptions(section: View, key: String): View {
        val sectionColumn = section as? LinearLayout ?: return section
        if (sectionColumn.childCount < 2) return section
        val titleView = sectionColumn.getChildAt(0) as? android.widget.TextView ?: return section
        val card = sectionColumn.getChildAt(1) as? android.view.ViewGroup ?: return section
        val rowsColumn = card.getChildAt(0) as? LinearLayout ?: return section
        val rows = (0 until rowsColumn.childCount).map { rowsColumn.getChildAt(it) }
        val liveRows = rows.filter { it.tag == liveOptionTag }
        val detailRows = rows.filterNot { it.tag == liveOptionTag }
        // A disclosure only helps when it hides a real group, not one lone row.
        if (detailRows.size < 2) return section

        val title = titleView.text.toString()
        val stateKey = "settings.section.$key.expanded"
        var expanded = prefs.getBoolean(stateKey, false)
        rowsColumn.removeAllViews()
        card.removeView(rowsColumn)
        val details = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            detailRows.forEach { addView(it, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP)) }
            visibility = if (expanded) View.VISIBLE else View.GONE
        }
        val toggle = MaterialButton(ctx, null, M.attr.materialButtonOutlinedStyle).apply {
            isAllCaps = false
            cornerRadius = ctx.dp(14)
            minimumHeight = ctx.dp(52)
            minHeight = ctx.dp(52)
            setPadding(ctx.dp(16), ctx.dp(8), ctx.dp(16), ctx.dp(8))
            text = sectionToggleLabel(title, expanded)
            contentDescription = text
        }
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, ctx.dp(4), 0, ctx.dp(4))
            liveRows.forEach { addView(it, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP)) }
            addView(details, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
            addView(toggle, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply {
                marginStart = ctx.dp(16)
                marginEnd = ctx.dp(16)
                topMargin = ctx.dp(8)
                bottomMargin = ctx.dp(4)
            })
        }
        card.addView(body, android.view.ViewGroup.LayoutParams(Ui.MATCH, Ui.WRAP))
        toggle.setOnClickListener {
            expanded = !expanded
            android.transition.TransitionManager.beginDelayedTransition(
                sectionColumn,
                android.transition.AutoTransition().setDuration(180),
            )
            details.visibility = if (expanded) View.VISIBLE else View.GONE
            toggle.text = sectionToggleLabel(title, expanded)
            toggle.contentDescription = toggle.text
            prefs.edit().putBoolean(stateKey, expanded).apply()
        }
        return section
    }

    private fun sectionToggleLabel(title: String, expanded: Boolean) =
        ctx.getString(
            if (expanded) R.string.home_show_fewer_settings else R.string.home_show_more_settings,
            title.lowercase(),
        )

    private fun <T : View> T.keepVisibleWhenCollapsed(): T = apply { tag = liveOptionTag }

    private fun showSpecs(machine: Machine) {
        val hostCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val count = machine.cpuCount.coerceIn(1, hostCores)
        val cores = if (count == 1) ctx.getString(R.string.home_core_one) else ctx.getString(R.string.home_core_count, count)
        specs.text = ctx.getString(
            R.string.home_specs_line,
            machine.screenSize.replace("x", " × "),
            cores,
            gb(machine.memoryMb),
        )
    }

    private fun gb(mb: Int) = if (mb % 1024 == 0) "${mb / 1024} GB" else "%.1f GB".format(mb / 1024f)

    private fun display(machine: Machine): View {
        lateinit var row: LinearLayout
        row = Ui.row(ctx, ctx.getString(R.string.home_aspect_ratio), sizeLabel(machine), Ui.chevron(ctx)) {
            val shapes = AvfPlan.SHAPES
            MaterialAlertDialogBuilder(ctx)
                .setTitle(ctx.getString(R.string.home_windows_screen_shape))
                .setSingleChoiceItems(shapes.map { shapeName(it) }.toTypedArray(), shapes.indexOf(machine.shape())) { dialog, which ->
                    if (AvfLaunch.setShape(ctx, machine, shapes[which])) actions.onScreenSizeChanged()
                    row.setSummary(sizeLabel(machine))
                    showSpecs(machine)
                    dialog.dismiss()
                }
                .setNegativeButton(ctx.getString(R.string.home_cancel), null)
                .show()
        }.keepVisibleWhenCollapsed()
        val vsync = Ui.switchRow(ctx, ctx.getString(R.string.home_limit_to_screen_refresh),
            ctx.getString(R.string.home_limit_to_screen_refresh_summary),
            HwGpu.vsync(ctx)) { on -> HwGpu.setVsync(ctx, on) }.keepVisibleWhenCollapsed()
        val cool = Ui.switchRow(ctx, ctx.getString(R.string.home_keep_phone_cool),
            ctx.getString(R.string.home_keep_phone_cool_summary),
            prefs.getBoolean(GameSettings.KEEP_COOL, true)) { on ->
            prefs.edit().putBoolean(GameSettings.KEEP_COOL, on).apply()
            GameSettings.onChange?.invoke()
        }.keepVisibleWhenCollapsed()
        val fast = Ui.switchRow(ctx, ctx.getString(R.string.home_fastest_cores),
            ctx.getString(R.string.home_fastest_cores_summary),
            HwGpu.fastCores(ctx)) { on -> HwGpu.setFastCores(ctx, on) }.keepVisibleWhenCollapsed()
        val fastSubmit = Ui.switchRow(ctx, ctx.getString(R.string.home_fast_submit_core),
            ctx.getString(R.string.home_fast_submit_core_summary),
            HwGpu.fastSubmitCore(ctx)) { on -> HwGpu.setFastSubmitCore(ctx, on) }.keepVisibleWhenCollapsed()
        return Ui.section(ctx, ctx.getString(R.string.home_section_display), row, vsync, cool, fast, fastSubmit)
    }

    private fun sizeLabel(machine: Machine) =
        ctx.getString(
            R.string.home_size_label,
            shapeName(machine.shape()),
            machine.screenSize.replace("x", " × "),
        )

    private fun shapeName(aspect: String) = if (aspect == "phone") AvfPlan.nativeScreen().let { (w, h) ->
        val g = gcd(w, h)
        ctx.getString(R.string.home_this_phone_ratio, w / g, h / g)
    } else aspect

    private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

    /**
     * The games' Vulkan stack, top first: layers, which stack and can be reordered, over the one
     * driver that is on. The desktop stays on the phone's Vulkan driver. Changes restart games only.
     */
    private var generalExpanded = false

    private fun graphics(): View {
        val list = HwGpu.stack(ctx).toMutableList()
        fun signature() = list.filter { it.on && !HwGpu.isLiveFsr(ctx, it) }.map { it.id }
        var applied = signature()
        fun apply() {
            HwGpu.saveStack(ctx, list)
            if (signature() == applied) return
            applied = signature()
            HwGpu.restartGames()
            if (HwGpu.running) setStatus(ctx.getString(R.string.home_status_games_use, HwGpu.describe(ctx)))
        }
        val box = stackEditor(list, ::apply)
        val general = Ui.section(ctx, ctx.getString(R.string.home_section_default),
            Ui.text(ctx, M.attr.textAppearanceBodyMedium, M.attr.colorOnSurfaceVariant,
                ctx.getString(R.string.home_default_intro)),
            openGlBackend(),
            Ui.text(ctx, M.attr.textAppearanceBodySmall, M.attr.colorOnSurfaceVariant,
                ctx.getString(R.string.home_default_vulkan_summary)),
            box,
            Ui.row(ctx, ctx.getString(R.string.home_add_layer_or_driver), ctx.getString(R.string.home_add_layer_or_driver_summary), Ui.chevron(ctx)) {
                actions.importDriver()
            },
            direct3d(),
            Ui.row(ctx, ctx.getString(R.string.home_add_dxvk_file), ctx.getString(R.string.home_add_dxvk_file_summary), Ui.chevron(ctx)) {
                actions.importDxvk()
            },
        ).apply {
            setPadding(ctx.dp(12), 0, ctx.dp(12), ctx.dp(12))
            val card = getChildAt(1) as com.google.android.material.card.MaterialCardView
            val header = getChildAt(0) as android.widget.TextView
            card.setCardBackgroundColor(themeColor(M.attr.colorSurfaceContainerHigh))
            fun updateExpanded() {
                card.visibility = if (generalExpanded) View.VISIBLE else View.GONE
                header.text = ctx.getString(R.string.home_section_default) + if (generalExpanded) "  ▾" else "  ▸"
                header.contentDescription = ctx.getString(
                    if (generalExpanded) R.string.home_default_expanded else R.string.home_default_collapsed)
            }
            header.isClickable = true
            header.isFocusable = true
            header.setOnClickListener { generalExpanded = !generalExpanded; updateExpanded() }
            updateExpanded()
        }
        return Ui.section(ctx, ctx.getString(R.string.home_section_graphics),
            general,
            Ui.row(ctx, ctx.getString(R.string.home_per_app), ctx.getString(R.string.home_per_app_summary), Ui.chevron(ctx)) {
                showPerAppGraphics()
            },
            shaderCacheRow(),
        )
    }

    /**
     * The Vulkan stack editor: drag to reorder layers, one switch per layer, exactly one driver on.
     * [changed] runs after every edit; the default saves at once, a program saves with its dialog.
     */
    private fun stackEditor(list: MutableList<HwGpu.Entry>, changed: () -> Unit): LinearLayout {
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        lateinit var render: () -> Unit

        fun removeEntry(e: HwGpu.Entry, layer: HwGpu.Layer?) {
            MaterialAlertDialogBuilder(ctx)
                .setTitle(
                    if (layer != null && e.builtIn) ctx.getString(R.string.home_use_app_own_x_question, e.label(ctx))
                    else ctx.getString(R.string.home_remove_x_question, e.label(ctx))
                )
                .setMessage(ctx.getString(R.string.home_can_add_again))
                .setNegativeButton(ctx.getString(R.string.home_cancel), null)
                .setPositiveButton(
                    if (layer != null && e.builtIn) ctx.getString(R.string.home_use_app_own)
                    else ctx.getString(R.string.home_remove)
                ) { _, _ ->
                    if (layer != null) HwGpu.removeLayer(ctx, layer.library) else HwGpu.deleteDriver(ctx, e.id)
                    // Keep this list's order and switches; only drop what is gone.
                    val known = HwGpu.stack(ctx).associateBy { it.id }
                    val kept = list.filter { it.id in known }
                    list.clear()
                    list += kept + known.values.filter { k -> kept.none { it.id == k.id } }.map { it.copy(on = false) }
                    if (list.none { !it.isLayer && it.on }) list.replaceAll { if (it.id == HwGpu.PHONE) it.copy(on = true) else it }
                    render()
                    if (layer != null) HwGpu.restartGames()
                    changed()
                }
                .show()
        }

        fun row(e: HwGpu.Entry): LinearLayout = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ctx.dp(64)
            setPadding(ctx.dp(8), ctx.dp(6), ctx.dp(8), ctx.dp(6))
            val row = this
            addView(ImageView(ctx).apply {
                setImageResource(R.drawable.ic_drag)
                imageTintList = ColorStateList.valueOf(themeColor(M.attr.colorOnSurfaceVariant))
                contentDescription = ctx.getString(R.string.home_drag_x_up_down, e.label(ctx))
                setPadding(ctx.dp(12), ctx.dp(12), ctx.dp(12), ctx.dp(12))
                setOnTouchListener(dragHandle(row, box, list) { changed() })
            }, LinearLayout.LayoutParams(ctx.dp(48), ctx.dp(48)))
            val layer = HwGpu.layerFor(ctx, e)
            val manifest = if (e.isLayer) LayerSettings.manifest(ctx, e) else null
            val label = if (layer != null && e.builtIn) ctx.getString(R.string.home_label_added_file, e.label(ctx)) else e.label(ctx)
            val summary = when {
                layer != null -> ctx.getString(
                    if (e.builtIn) R.string.home_layer_summary_builtin else R.string.home_layer_summary_added,
                    "${layer.name} ${layer.version}".trim(),
                    layer.sha1.take(12),
                )
                e.id == "vortek" -> ctx.getString(R.string.home_layer_vortek_summary)
                e.id == "bcn" -> ctx.getString(R.string.home_layer_bcn_summary)
                e.id == "fsr1" -> ctx.getString(R.string.home_layer_fsr1_summary)
                e.id == "malivk" -> ctx.getString(R.string.home_layer_malivk_summary)
                e.id == HwGpu.PHONE -> ctx.getString(R.string.home_layer_phone_summary)
                else -> ctx.getString(R.string.home_layer_added_driver_summary)
            }
            addView(Ui.column(ctx,
                Ui.text(ctx, M.attr.textAppearanceBodyLarge, value = label),
                Ui.text(ctx, M.attr.textAppearanceBodyMedium, M.attr.colorOnSurfaceVariant,
                    ctx.getString(if (e.isLayer) R.string.home_kind_layer else R.string.home_kind_driver) + summary),
            ), LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { marginStart = ctx.dp(4); marginEnd = ctx.dp(8) })
            val action = if (manifest?.settings?.any { it.view != "HIDDEN" } == true) {
                Ui.iconButton(ctx, R.drawable.ic_build, ctx.getString(R.string.home_configure_x, e.label(ctx))) {
                    LayerSettingsDialog.show(
                        ctx, e, manifest, LayerSettings.values(ctx, e, manifest),
                        AvfLaunch.machine != null && !HwGpu.isLiveFsr(ctx, e),
                        onApply = { values ->
                            val changedValues = LayerSettings.save(ctx, e, manifest, values)
                            if (HwGpu.isLiveFsr(ctx, e)) HwGpu.writeFsrLive(ctx)
                            else if (changedValues && e.on) {
                                HwGpu.restartGames()
                                if (HwGpu.running) setStatus(ctx.getString(R.string.home_status_settings_applied, e.label(ctx)))
                            }
                        },
                        onRemove = if (layer != null) ({ removeEntry(e, layer) }) else null,
                    )
                }
            } else if (e.builtIn && layer == null) {
                View(ctx)
            } else {
                Ui.iconButton(ctx, R.drawable.ic_close, ctx.getString(R.string.home_remove_x, label)) { removeEntry(e, layer) }
            }
            addView(action, LinearLayout.LayoutParams(ctx.dp(48), ctx.dp(48)))
            addView(Ui.switch(ctx, e.on) { on ->
                val at = list.indexOfFirst { it.id == e.id }
                when {
                    e.isLayer -> list[at] = list[at].copy(on = on)
                    on -> list.replaceAll { if (it.isLayer) it else it.copy(on = it.id == e.id) }
                    // A driver must stay on: the phone's takes over, and stays on by itself.
                    else -> list.replaceAll { if (it.isLayer) it else it.copy(on = it.id == HwGpu.PHONE) }
                }
                post { render() }
                changed()
            }.apply { contentDescription = ctx.getString(R.string.home_x_on, e.label(ctx)) })
        }
        render = {
            box.removeAllViews()
            list.forEach { box.addView(row(it), LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP)) }
        }
        render()
        return box
    }

    /** OpenGL renderer choice applies to game channels only; changing it replaces :games, not DWM. */
    private fun openGlBackend(): View {
        val selected = HwGpu.openGlBackend(ctx)
        val picker = Ui.segmented(
            ctx,
            listOf("Zink", "Gladio"),
            if (selected == HwGpu.OPENGL_GLADIO) 1 else 0,
        ) { choice ->
            val backend = if (choice == 1) HwGpu.OPENGL_GLADIO else HwGpu.OPENGL_ZINK
            if (backend == HwGpu.openGlBackend(ctx)) return@segmented
            HwGpu.setOpenGlBackend(ctx, backend)
            if (HwGpu.running) {
                setStatus(ctx.getString(
                    R.string.home_status_opengl_backend,
                    if (backend == HwGpu.OPENGL_GLADIO) "Gladio (GLES)" else "Zink (Vulkan)",
                ))
            }
        }
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = ctx.dp(64)
            setPadding(ctx.dp(20), ctx.dp(10), ctx.dp(16), ctx.dp(10))
            addView(Ui.text(ctx, M.attr.textAppearanceBodyLarge, value = ctx.getString(R.string.home_opengl_renderer)))
            addView(Ui.text(ctx, M.attr.textAppearanceBodyMedium, M.attr.colorOnSurfaceVariant,
                ctx.getString(R.string.home_opengl_renderer_summary)))
            addView(picker, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = ctx.dp(10) })
        }
    }

    private var direct3dBox: LinearLayout? = null

    /** Which DXVK draws Direct3D: exactly one on. Switching restarts the renderer, like a driver swap. */
    private fun direct3d(): View {
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        direct3dBox = box
        fillDirect3d()
        return box
    }

    fun refreshGraphics() = fillDirect3d()

    private fun fillDirect3d() {
        val box = direct3dBox ?: return
        dxvkRows(box, HwGpu.dxvkChoice(ctx)) { d ->
            HwGpu.useDxvk(ctx, d.id)
            HwGpu.restartGames()
            if (HwGpu.running) setStatus(ctx.getString(R.string.home_status_games_dxvk_unchanged, d.name))
        }
    }

    /** One switch per DXVK, exactly one on. [pick] runs when another is switched on. */
    private fun dxvkRows(box: LinearLayout, chosen: String, pick: (HwGpu.Dxvk) -> Unit) {
        box.removeAllViews()
        var choice = chosen
        for (d in HwGpu.dxvkList(ctx)) {
            box.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = ctx.dp(64)
                setPadding(ctx.dp(20), ctx.dp(6), ctx.dp(8), ctx.dp(6))
                addView(Ui.column(ctx,
                    Ui.text(ctx, M.attr.textAppearanceBodyLarge, value = ctx.getString(R.string.home_games_dxvk, d.name)),
                    Ui.text(ctx, M.attr.textAppearanceBodyMedium, M.attr.colorOnSurfaceVariant,
                        if (d.builtIn) ctx.getString(R.string.home_dxvk_default_summary) else ctx.getString(R.string.home_dxvk_added_summary)),
                ), LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { marginEnd = ctx.dp(8) })
                addView(Ui.switch(ctx, d.id == choice) { on ->
                    if (on && d.id != choice) { choice = d.id; pick(d) }
                    post { dxvkRows(box, choice, pick) }
                }.apply { contentDescription = ctx.getString(R.string.home_games_dxvk_on, d.name) })
                if (d.builtIn) addView(View(ctx), LinearLayout.LayoutParams(ctx.dp(48), ctx.dp(48)))
                else addView(Ui.iconButton(ctx, R.drawable.ic_close, ctx.getString(R.string.home_remove_x, d.name)) {
                    MaterialAlertDialogBuilder(ctx)
                        .setTitle(ctx.getString(R.string.home_remove_x_question, d.name))
                        .setMessage(ctx.getString(R.string.home_can_add_again))
                        .setNegativeButton(ctx.getString(R.string.home_cancel), null)
                        .setPositiveButton(ctx.getString(R.string.home_remove)) { _, _ ->
                            if (d.id == HwGpu.dxvkChoice(ctx)) HwGpu.restartGames()
                            HwGpu.deleteDxvk(ctx, d.id)
                            if (d.id == choice) choice = HwGpu.dxvkChoice(ctx)
                            dxvkRows(box, choice, pick)
                        }
                        .show()
                }, LinearLayout.LayoutParams(ctx.dp(48), ctx.dp(48)))
            }, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        }
    }

    private fun showPerAppGraphics() {
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dp(8), ctx.dp(4), ctx.dp(8), ctx.dp(4))
        }
        val dialog = MaterialAlertDialogBuilder(ctx).setTitle(R.string.home_per_app)
            .setView(ScrollView(ctx).apply { addView(content) })
            .setNegativeButton(R.string.home_close, null).create()
        content.addView(Ui.row(ctx, ctx.getString(R.string.home_desktop_environment), ctx.getString(R.string.home_desktop_environment_summary), Ui.chevron(ctx)) {
            dialog.dismiss()
            showDesktopGraphics()
        })
        content.addView(View(ctx).apply { setBackgroundColor(themeColor(M.attr.colorOutlineVariant)) },
            LinearLayout.LayoutParams(Ui.MATCH, ctx.dp(1)))
        val programs = HwGpu.shaderCacheEntries(ctx).filterNot { it.shared }
        if (programs.isEmpty()) content.addView(Ui.text(ctx, M.attr.textAppearanceBodyMedium,
            M.attr.colorOnSurfaceVariant, ctx.getString(R.string.home_per_app_empty)).apply {
            setPadding(ctx.dp(20), ctx.dp(16), ctx.dp(20), ctx.dp(16))
        })
        programs.forEach { entry ->
            content.addView(Ui.row(ctx, entry.name, ctx.getString(R.string.home_shader_cache_subtitle, cacheSizeLabel(entry.bytes)), Ui.chevron(ctx)) {
                dialog.dismiss()
                showProgramGraphics(entry)
            })
        }
        dialog.show()
    }

    /** Puts a file just added into [list]: a layer switched on above the drivers, a driver as the one on. */
    private fun addImported(list: MutableList<HwGpu.Entry>, id: String) {
        val fresh = HwGpu.stack(ctx).firstOrNull { it.id == id } ?: return
        if (list.none { it.id == id }) {
            if (fresh.isLayer) list.add(list.indexOfFirst { !it.isLayer }.takeIf { it >= 0 } ?: list.size, fresh)
            else list += fresh
        }
        if (fresh.isLayer) list.replaceAll { if (it.id == id) it.copy(on = true) else it }
        else list.replaceAll { if (it.isLayer) it else it.copy(on = it.id == id) }
    }

    private fun setEnabledDeep(v: View, on: Boolean) {
        v.isEnabled = on
        v.alpha = if (on) 1f else 0.5f
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) setEnabledDeep(v.getChildAt(i), on)
    }

    /** [draft] carries unsaved choices across a trip to the file picker. */
    private fun showProgramGraphics(entry: HwGpu.ShaderCacheEntry, draft: HwGpu.ProgramGraphics? = null) {
        val running = AvfLaunch.machine != null
        val settings = draft ?: HwGpu.programGraphics(ctx, entry.id)
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dp(8), ctx.dp(8), ctx.dp(8), ctx.dp(8))
        }
        content.addView(Ui.text(ctx, M.attr.textAppearanceBodyMedium, M.attr.colorOnSurfaceVariant,
            if (running) ctx.getString(R.string.home_per_app_running)
            else ctx.getString(R.string.home_per_app_intro)))
        lateinit var dialog: androidx.appcompat.app.AlertDialog
        // Same controls as Default, each part behind its own "Use default" switch.
        val list = (settings.stack ?: HwGpu.stack(ctx)).toMutableList()
        var useDefaultStack = settings.stack == null
        val stackBox = stackEditor(list) {}
        content.addView(Ui.switchRow(ctx, ctx.getString(R.string.home_use_default_vulkan),
            ctx.getString(R.string.home_use_default_vulkan_summary), useDefaultStack) { on ->
            useDefaultStack = on
            setEnabledDeep(stackBox, !on)
        })
        content.addView(stackBox)
        setEnabledDeep(stackBox, !useDefaultStack)
        var dxvk: String? = null
        var useDefaultDxvk = true
        fun current() = HwGpu.ProgramGraphics(
            if (useDefaultDxvk) null else dxvk ?: HwGpu.dxvkChoice(ctx),
            if (useDefaultStack) null else list.toList())
        content.addView(Ui.row(ctx, ctx.getString(R.string.home_add_layer_or_driver), ctx.getString(R.string.home_add_layer_or_driver_summary), Ui.chevron(ctx)) {
            val d = current()
            dialog.dismiss()
            actions.importDriver { id ->
                val l = (d.stack ?: HwGpu.stack(ctx)).toMutableList()
                if (id != null) addImported(l, id)
                showProgramGraphics(entry, if (id != null) d.copy(stack = l) else d)
            }
        })
        dxvk = settings.dxvk?.takeIf { id -> HwGpu.dxvkList(ctx).any { it.id == id } }
        useDefaultDxvk = dxvk == null
        val dxvkBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        dxvkRows(dxvkBox, dxvk ?: HwGpu.dxvkChoice(ctx)) { dxvk = it.id }
        content.addView(Ui.switchRow(ctx, ctx.getString(R.string.home_use_default_dxvk),
            ctx.getString(R.string.home_use_default_dxvk_summary, HwGpu.dxvkName(ctx)), useDefaultDxvk) { on ->
            useDefaultDxvk = on
            setEnabledDeep(dxvkBox, !on)
        })
        content.addView(dxvkBox)
        setEnabledDeep(dxvkBox, !useDefaultDxvk)
        content.addView(Ui.row(ctx, ctx.getString(R.string.home_add_dxvk_file), ctx.getString(R.string.home_add_dxvk_file_summary), Ui.chevron(ctx)) {
            val d = current()
            dialog.dismiss()
            actions.importDxvk { id -> showProgramGraphics(entry, if (id != null) d.copy(dxvk = id) else d) }
        })
        content.addView(Ui.text(ctx, M.attr.textAppearanceBodyMedium, M.attr.colorOnSurfaceVariant,
            ctx.getString(R.string.home_shader_cache_size_line, cacheSizeLabel(entry.bytes)) +
                if (running) ctx.getString(R.string.home_shader_cache_delete_running) else "").apply {
                setPadding(0, ctx.dp(12), 0, ctx.dp(8))
            })
        dialog = MaterialAlertDialogBuilder(ctx).setTitle(entry.name)
            .setView(ScrollView(ctx).apply { addView(content) })
            .setNegativeButton(ctx.getString(R.string.shell_back)) { _, _ -> showPerAppGraphics() }
            .setNeutralButton(ctx.getString(R.string.home_delete_cache), null)
            .setPositiveButton(ctx.getString(R.string.shell_save), null).create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).apply {
                isEnabled = !running
                setOnClickListener {
                    val choice = current()
                    val choices = HwGpu.configuredProgramIds(ctx).filter { it != entry.id }
                        .map { HwGpu.programGraphics(ctx, it) }.toMutableSet()
                    if (choice.dxvk != null || choice.stack != null) choices.add(choice)
                    if (choices.size > HwGpu.MAX_APP_RENDERERS) {
                        MaterialAlertDialogBuilder(ctx).setTitle(R.string.home_too_many_configs_title)
                            .setMessage(R.string.home_too_many_configs_message)
                            .setPositiveButton(R.string.shell_ok, null).show()
                    } else {
                        HwGpu.setProgramGraphics(ctx, entry.id, choice)
                        dialog.dismiss()
                        showPerAppGraphics()
                    }
                }
            }
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEUTRAL).apply {
                isEnabled = !running
                setOnClickListener {
                    MaterialAlertDialogBuilder(ctx).setTitle(ctx.getString(R.string.home_delete_x_cache_question, entry.name))
                        .setMessage(ctx.getString(R.string.home_delete_program_cache_message))
                        .setNegativeButton(ctx.getString(R.string.home_cancel), null)
                        .setPositiveButton(ctx.getString(R.string.home_delete)) { _, _ ->
                            if (!HwGpu.deleteShaderCache(ctx, entry.id)) setStatus(ctx.getString(R.string.home_shader_cache_delete_failed))
                            dialog.dismiss()
                            showPerAppGraphics()
                        }.show()
                }
            }
        }
        dialog.show()
    }

    private var desktopDialog: androidx.appcompat.app.AlertDialog? = null

    /** Same controls as Default, for the desktop. [draftStack]/[draftDxvk] survive a trip to the file picker. */
    fun showDesktopGraphics(draftStack: List<HwGpu.Entry>? = null, draftDxvk: String? = null) {
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dp(8), ctx.dp(8), ctx.dp(8), ctx.dp(8))
        }
        content.addView(Ui.text(ctx, M.attr.textAppearanceBodyMedium, M.attr.colorOnSurfaceVariant,
            ctx.getString(R.string.home_desktop_intro)))
        val list = (draftStack ?: HwGpu.desktopStack(ctx)).filter { it.id != "fsr1" }.toMutableList()
        content.addView(stackEditor(list) {})
        var dxvk = draftDxvk ?: HwGpu.desktopDxvk(ctx)
        content.addView(Ui.row(ctx, ctx.getString(R.string.home_add_layer_or_driver), ctx.getString(R.string.home_add_layer_or_driver_summary), Ui.chevron(ctx)) {
            val d = list.toList()
            desktopDialog?.dismiss()
            actions.importDriver { id ->
                val l = d.toMutableList()
                if (id != null) addImported(l, id)
                showDesktopGraphics(l, dxvk)
            }
        })
        val dxvkBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        dxvkRows(dxvkBox, dxvk) { dxvk = it.id }
        content.addView(dxvkBox)
        content.addView(Ui.row(ctx, ctx.getString(R.string.home_add_dxvk_file), ctx.getString(R.string.home_add_dxvk_file_summary), Ui.chevron(ctx)) {
            val d = list.toList()
            desktopDialog?.dismiss()
            actions.importDxvk { id -> showDesktopGraphics(d, id ?: dxvk) }
        })
        fun saveSelections() {
            HwGpu.setDesktopDxvk(ctx, dxvk)
            HwGpu.setDesktopStack(ctx, list)
        }
        val shared = HwGpu.shaderCacheEntries(ctx).firstOrNull { it.shared }
        val cache = Ui.row(ctx, ctx.getString(R.string.home_shared_shader_cache),
            shared?.let { ctx.getString(R.string.home_shared_cache_detail, cacheSizeLabel(it.bytes)) }
                ?: ctx.getString(R.string.home_shared_cache_empty))
        val delete = Ui.button(ctx, ctx.getString(R.string.home_delete), M.attr.borderlessButtonStyle) {
            MaterialAlertDialogBuilder(ctx).setTitle(R.string.home_shared_cache_delete_question)
                .setMessage(R.string.home_shared_cache_delete_message)
                .setNegativeButton(R.string.home_cancel, null)
                .setPositiveButton(R.string.home_delete) { _, _ ->
                    if (HwGpu.deleteShaderCache(ctx, "shared")) {
                        cache.setSummary(ctx.getString(R.string.home_shared_cache_empty))
                        cache.findViewWithTag<View>("deleteSharedCache")?.isEnabled = false
                    } else setStatus(ctx.getString(R.string.home_shared_cache_delete_failed))
                }.show()
        }.apply {
            tag = "deleteSharedCache"
            isEnabled = shared != null && AvfLaunch.machine == null
        }
        cache.addView(delete)
        content.addView(cache)
        if (AvfLaunch.machine != null) content.addView(Ui.text(ctx, M.attr.textAppearanceBodySmall,
            M.attr.colorOnSurfaceVariant, ctx.getString(R.string.home_shared_cache_running)))
        val scroll = ScrollView(ctx).apply { addView(content) }
        desktopDialog = MaterialAlertDialogBuilder(ctx).setTitle(R.string.home_desktop_environment)
            .setView(scroll).setNegativeButton(R.string.home_cancel, null)
            .setPositiveButton(R.string.shell_save) { _, _ ->
                saveSelections()
                if (AvfLaunch.machine != null) setStatus(ctx.getString(R.string.home_desktop_graphics_applied))
            }.show()
    }

    /** Compiled shader caches, listed by game and deletable individually when Windows is off. */
    private fun shaderCacheRow(): View {
        fun summary() = HwGpu.shaderCacheSummary(ctx) ?: ctx.getString(R.string.home_shader_cache_empty)
        lateinit var row: LinearLayout
        val manage = Ui.button(ctx, ctx.getString(R.string.home_manage), M.attr.borderlessButtonStyle) { showShaderCacheDialog(row) }
        row = Ui.row(ctx, ctx.getString(R.string.home_shader_cache), summary(), manage)
        return row
    }

    private fun showShaderCacheDialog(summaryRow: LinearLayout) {
        val entries = HwGpu.shaderCacheEntries(ctx)
        val windowsRunning = AvfLaunch.machine != null
        var managerDialog: androidx.appcompat.app.AlertDialog? = null
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dp(8), ctx.dp(4), ctx.dp(8), ctx.dp(4))
        }
        content.addView(Ui.text(
            ctx, M.attr.textAppearanceBodyMedium, M.attr.colorOnSurfaceVariant,
            if (windowsRunning) ctx.getString(R.string.home_shader_cache_windows_running)
            else ctx.getString(R.string.home_shader_cache_info)
        ).apply { setPadding(ctx.dp(16), ctx.dp(12), ctx.dp(16), ctx.dp(12)) })

        if (entries.isEmpty()) {
            content.addView(Ui.text(ctx, M.attr.textAppearanceBodyMedium, M.attr.colorOnSurfaceVariant,
                ctx.getString(R.string.home_shader_cache_none)).apply {
                setPadding(ctx.dp(16), ctx.dp(18), ctx.dp(16), ctx.dp(18))
            })
        } else entries.forEachIndexed { index, entry ->
            val name = if (entry.shared) ctx.getString(R.string.home_shared) else entry.name
            val item = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(ctx.dp(12), ctx.dp(8), ctx.dp(4), ctx.dp(8))
                minimumHeight = ctx.dp(68)
            }
            val icon = ImageView(ctx).apply {
                setImageResource(if (entry.shared) R.drawable.ic_folder else R.drawable.ic_gamepad)
                imageTintList = ColorStateList.valueOf(themeColor(M.attr.colorOnSurfaceVariant))
                contentDescription = null
            }
            item.addView(icon, LinearLayout.LayoutParams(ctx.dp(32), ctx.dp(32)).apply { marginEnd = ctx.dp(12) })
            val labels = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(Ui.text(ctx, M.attr.textAppearanceBodyLarge, value = name))
            labels.addView(Ui.text(ctx, M.attr.textAppearanceBodySmall, M.attr.colorOnSurfaceVariant,
                if (entry.shared) ctx.getString(R.string.home_programs_without_known_path) else ctx.getString(R.string.home_per_game_shader_cache)))
            item.addView(labels, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            item.addView(Ui.text(ctx, M.attr.textAppearanceLabelMedium, value = cacheSizeLabel(entry.bytes)).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(ctx.dp(8), 0, ctx.dp(4), 0)
            })
            val delete = Ui.iconButton(ctx, R.drawable.ic_delete, ctx.getString(R.string.home_delete_x_shader_cache, name)) {
                if (windowsRunning) return@iconButton
                MaterialAlertDialogBuilder(ctx)
                    .setTitle(ctx.getString(R.string.home_delete_x_cache_question, name))
                    .setMessage(ctx.getString(R.string.home_shader_cache_recompile_single))
                    .setNegativeButton(ctx.getString(R.string.home_cancel), null)
                    .setPositiveButton(ctx.getString(R.string.home_delete)) { _, _ ->
                        HwGpu.deleteShaderCache(ctx, entry.id)
                        summaryRow.setSummary(HwGpu.shaderCacheSummary(ctx) ?: ctx.getString(R.string.home_shader_cache_empty))
                        managerDialog?.dismiss()
                        showShaderCacheDialog(summaryRow)
                    }
                    .show()
            }.apply { isEnabled = !windowsRunning }
            item.addView(delete, LinearLayout.LayoutParams(ctx.dp(48), ctx.dp(48)))
            content.addView(item, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
            if (index != entries.lastIndex) {
                content.addView(View(ctx).apply { setBackgroundColor(themeColor(M.attr.colorOutlineVariant)) },
                    LinearLayout.LayoutParams(Ui.MATCH, ctx.dp(1)))
            }
        }

        val scroll = ScrollView(ctx).apply {
            isFillViewport = true
            addView(content, android.widget.FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        }
        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(ctx.getString(R.string.home_shader_caches))
            .setView(scroll)
            .setNegativeButton(ctx.getString(R.string.home_close), null)
            .apply { if (entries.isNotEmpty() && !windowsRunning) setPositiveButton(ctx.getString(R.string.home_delete_all), null) }
            .create()
        dialog.setOnShowListener {
            if (entries.isNotEmpty() && !windowsRunning) {
                dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    MaterialAlertDialogBuilder(ctx)
                        .setTitle(ctx.getString(R.string.home_delete_all_shader_caches_question))
                        .setMessage(ctx.getString(R.string.home_delete_all_shader_caches_message))
                        .setNegativeButton(ctx.getString(R.string.home_cancel), null)
                        .setPositiveButton(ctx.getString(R.string.home_delete_all)) { _, _ ->
                            HwGpu.clearShaderCache(ctx)
                            summaryRow.setSummary(ctx.getString(R.string.home_shader_cache_empty))
                            dialog.dismiss()
                            showShaderCacheDialog(summaryRow)
                        }
                        .show()
                }
            }
        }
        managerDialog = dialog
        dialog.show()
    }

    private fun cacheSizeLabel(bytes: Long): String = when {
        bytes < (1L shl 20) -> ctx.getString(R.string.home_cache_under_1mb)
        else -> "${bytes / (1L shl 20)} MB"
    }

    /**
     * Drag by the handle: the row follows the finger and trades places with a neighbour once past
     * its middle. Layers only trade with layers and drivers with drivers, since layers always run on top.
     */
    private fun dragHandle(row: View, box: LinearLayout, list: MutableList<HwGpu.Entry>, done: () -> Unit): View.OnTouchListener {
        var lastY = 0f
        return View.OnTouchListener { handle, ev ->
            if (!handle.isEnabled) return@OnTouchListener false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    handle.parent.requestDisallowInterceptTouchEvent(true)
                    row.elevation = ctx.dp(6).toFloat()
                    lastY = ev.rawY
                }
                MotionEvent.ACTION_MOVE -> {
                    row.translationY += ev.rawY - lastY
                    lastY = ev.rawY
                    val at = box.indexOfChild(row)
                    val next = box.getChildAt(at + 1)
                    val prev = box.getChildAt(at - 1)
                    fun same(i: Int) = i in list.indices && list[i].isLayer == list[at].isLayer
                    if (next != null && same(at + 1) && row.translationY > next.height / 2f) {
                        java.util.Collections.swap(list, at, at + 1)
                        box.removeView(next)
                        box.addView(next, at)
                        row.translationY -= next.height
                    } else if (prev != null && same(at - 1) && row.translationY < -prev.height / 2f) {
                        java.util.Collections.swap(list, at, at - 1)
                        box.removeView(prev)
                        box.addView(prev, at)
                        row.translationY += prev.height
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    row.animate().translationY(0f).withEndAction { row.elevation = 0f }.start()
                    done()
                }
            }
            true
        }
    }

    private fun input() = Ui.section(ctx, ctx.getString(R.string.home_section_touch_mouse),
        Ui.switchRow(ctx, ctx.getString(R.string.home_trackpad_mode),
            ctx.getString(R.string.home_trackpad_mode_summary),
            prefs.getBoolean(MainActivity.TRACKPAD, false)) { on ->
            prefs.edit().putBoolean(MainActivity.TRACKPAD, on).apply()
            VsockInput.touchMode = if (on) VsockInput.TouchMode.TRACKPAD else VsockInput.TouchMode.TOUCH
        }.keepVisibleWhenCollapsed(),
        Ui.row(ctx, ctx.getString(R.string.keyfilter_title),
            ctx.getString(
                if (KeyFilter.isEnabled(ctx)) R.string.keyfilter_on
                else R.string.keyfilter_off
            ), Ui.chevron(ctx)) {
            val detail = android.content.Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
                .putExtra(android.content.Intent.EXTRA_COMPONENT_NAME,
                    android.content.ComponentName(ctx, KeyFilterService::class.java).flattenToString())
            runCatching { ctx.startActivity(detail) }.onFailure {
                ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }.keepVisibleWhenCollapsed(),
        Ui.switchRow(ctx, ctx.getString(R.string.home_rumble), ctx.getString(R.string.home_rumble_summary),
            prefs.getBoolean(GamepadInput.RUMBLE, true)) { on ->
            prefs.edit().putBoolean(GamepadInput.RUMBLE, on).apply()
            if (!on) GamepadInput.stopAllRumble()
        }.keepVisibleWhenCollapsed(),
        Ui.row(ctx, ctx.getString(R.string.home_player1_rumble),
            ctx.getString(R.string.home_player1_rumble_summary)).keepVisibleWhenCollapsed(),
        Ui.segmented(ctx, listOf(
            ctx.getString(R.string.home_auto),
            ctx.getString(R.string.home_phone),
            ctx.getString(R.string.home_controller_only),
        ),
            GamepadInput.PHONE_RUMBLE_MODES.indexOf(prefs.getString(GamepadInput.PHONE_RUMBLE, "auto")).coerceAtLeast(0)) { i ->
            prefs.edit().putString(GamepadInput.PHONE_RUMBLE, GamepadInput.PHONE_RUMBLE_MODES[i]).apply()
        }.keepVisibleWhenCollapsed(),
        Ui.row(ctx, ctx.getString(R.string.home_player1_controller),
            ctx.getString(R.string.home_player1_controller_summary)).keepVisibleWhenCollapsed(),
        Ui.segmented(ctx, listOf("Xbox", "DualShock 4"),
            if (prefs.getString(GamepadInput.PLAYER1, "xbox") == "ds4") 1 else 0) { i ->
            prefs.edit().putString(GamepadInput.PLAYER1, if (i == 1) "ds4" else "xbox").apply()
            GamepadInput.player1Changed()
        }.keepVisibleWhenCollapsed(),
        Ui.row(ctx, ctx.getString(R.string.home_mouse_speed), ctx.getString(R.string.home_mouse_speed_summary)).keepVisibleWhenCollapsed(),
        Ui.slider(ctx, 0.25f, 4f, 0.25f, prefs.getFloat(MainActivity.GAME_SPEED, 1f), { "%.2fx".format(it) }) { v ->
            prefs.edit().putFloat(MainActivity.GAME_SPEED, v).apply()
            VsockInput.gameSpeed = v
        }.keepVisibleWhenCollapsed())

    private fun network(machine: Machine) = Ui.section(ctx, ctx.getString(R.string.home_section_network),
        Ui.switchRow(ctx, ctx.getString(R.string.home_lan_mode),
            ctx.getString(R.string.home_lan_mode_summary),
            machine.lanMode) { on ->
            machine.lanMode = on
            machine.save()
            GuestAgent.setLanMode(on)
        }.keepVisibleWhenCollapsed())

    /**
     * Debloat toggles: things a gaming VM does not need. Applied at first boot by hwmanager,
     * which reads C:\HyperWin\debloat.cfg written during machine prep. Changes here are saved
     * to the machine and take effect the next time Windows is installed from an ISO.
     */
    private fun debloat(machine: Machine): View {
        fun db(label: Int, summary: Int, get: () -> Boolean, set: (Boolean) -> Unit) =
            Ui.switchRow(ctx, ctx.getString(label), ctx.getString(summary), get()) { on -> set(on); machine.save() }
        return Ui.section(ctx, ctx.getString(R.string.home_section_windows_setup),
            Ui.text(ctx, M.attr.textAppearanceBodySmall, M.attr.colorOnSurfaceVariant,
                ctx.getString(R.string.home_windows_setup_intro)).apply {
                setPadding(ctx.dp(20), ctx.dp(14), ctx.dp(20), ctx.dp(8))
            },
            db(R.string.home_db_defender,
                R.string.home_db_defender_summary,
                { machine.dbDefender }) { machine.dbDefender = it },
            db(R.string.home_db_updates,
                R.string.home_db_updates_summary,
                { machine.dbUpdates }) { machine.dbUpdates = it },
            db(R.string.home_db_onedrive,
                R.string.home_db_onedrive_summary,
                { machine.dbOneDrive }) { machine.dbOneDrive = it },
            db(R.string.home_db_telemetry,
                R.string.home_db_telemetry_summary,
                { machine.dbTelemetry }) { machine.dbTelemetry = it },
            db(R.string.home_db_cortana,
                R.string.home_db_cortana_summary,
                { machine.dbCortana }) { machine.dbCortana = it },
            db(R.string.home_db_superfetch,
                R.string.home_db_superfetch_summary,
                { machine.dbSuperfetch }) { machine.dbSuperfetch = it },
            db(R.string.home_db_search,
                R.string.home_db_search_summary,
                { machine.dbSearch }) { machine.dbSearch = it },
            db(R.string.home_db_background,
                R.string.home_db_background_summary,
                { machine.dbBackground }) { machine.dbBackground = it },
            db(R.string.home_db_gamebar,
                R.string.home_db_gamebar_summary,
                { machine.dbGameBar }) { machine.dbGameBar = it },
            db(R.string.home_db_tips,
                R.string.home_db_tips_summary,
                { machine.dbTips }) { machine.dbTips = it },
        )
    }

    private fun files() = Ui.section(ctx, ctx.getString(R.string.home_section_files),
        Ui.switchRow(ctx, ctx.getString(R.string.home_phone_storage),
            if (FileShare.permitted()) ctx.getString(R.string.home_phone_storage_summary_allowed)
            else ctx.getString(R.string.home_phone_storage_summary_need_access),
            FileShare.enabled(ctx) && FileShare.permitted()) { on ->
            prefs.edit().putBoolean(FileShare.PREF, on).apply()
            if (on && !FileShare.permitted()) FileShare.askPermission(ctx)
            FileShare.publish(ctx)
        }.keepVisibleWhenCollapsed(),
        Ui.row(ctx, ctx.getString(R.string.home_fast_drive),
            ctx.getString(R.string.home_fast_drive_summary)))

    private fun coreLabel(count: Int, hostCores: Int): String = when {
        count <= 1 -> ctx.getString(R.string.home_core_one)
        count >= hostCores -> ctx.getString(R.string.home_core_count_all, hostCores)
        hostCores >= 4 && count == hostCores / 2 -> ctx.getString(R.string.home_core_count_half, count)
        else -> ctx.getString(R.string.home_core_count, count)
    }

    private fun performance(machine: Machine): View {
        val hostCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val clampedCores = machine.cpuCount.coerceIn(1, hostCores)
        val coreValue = Ui.text(ctx, M.attr.textAppearanceBodyLarge, M.attr.colorPrimary, coreLabel(clampedCores, hostCores))
        val coreSlider = Ui.slider(ctx, 1f, maxOf(2, hostCores).toFloat(), 1f, clampedCores.toFloat(), { coreLabel(it.toInt(), hostCores) }) {
            machine.cpuCount = it.toInt().coerceIn(1, hostCores)
            machine.save()
            coreValue.text = coreLabel(machine.cpuCount, hostCores)
            showSpecs(machine)
        }.apply {
            contentDescription = ctx.getString(R.string.home_processor_cores_cd)
            isEnabled = hostCores > 1
        }
        val cores = Ui.column(ctx,
            Ui.row(ctx, ctx.getString(R.string.home_processor_cores), "", coreValue).apply { minimumHeight = ctx.dp(40) },
            coreSlider.apply { setPadding(ctx.dp(12), 0, ctx.dp(12), ctx.dp(4)) },
        )
        val value = Ui.text(ctx, M.attr.textAppearanceBodyLarge, M.attr.colorPrimary, gb(machine.memoryMb))
        val slider = Ui.slider(ctx, Machine.MIN_MEMORY_MB.toFloat(), maxMemoryMb(ctx).toFloat(), 512f, machine.memoryMb.toFloat(), { gb(it.toInt()) }) {
            machine.memoryMb = it.toInt()
            machine.save()
            value.text = gb(machine.memoryMb)
            showSpecs(machine)
        }.apply { contentDescription = ctx.getString(R.string.home_memory_cd) }
        val memory = Ui.column(ctx,
            Ui.row(ctx, ctx.getString(R.string.home_memory), "", value).apply { minimumHeight = ctx.dp(40) },
            slider.apply { setPadding(ctx.dp(12), 0, ctx.dp(12), ctx.dp(8)) },
        )
        // The disk only grows: shrinking would cut off Windows' files.
        val diskNow = (machine.disk.length() shr 30).toInt()
        val diskMax = diskNow + ((machine.dir.usableSpace shr 30).toInt() - 4).coerceAtLeast(0) / 8 * 8
        val diskValue = Ui.text(ctx, M.attr.textAppearanceBodyLarge, M.attr.colorPrimary, "${machine.diskSizeGb} GB")
        val disk = Ui.column(ctx,
            Ui.row(ctx, ctx.getString(R.string.home_disk_size), ctx.getString(R.string.home_disk_size_summary), diskValue).apply { minimumHeight = ctx.dp(40) },
        )
        if (diskNow > 0 && diskMax > diskNow) disk.addView(
            Ui.slider(ctx, diskNow.toFloat(), diskMax.toFloat(), 8f,
                machine.diskSizeGb.coerceIn(diskNow, diskMax).let { diskNow + (it - diskNow) / 8 * 8 }.toFloat(), { "${it.toInt()} GB" }) {
                machine.diskSizeGb = it.toInt()
                machine.save()
                diskValue.text = "${machine.diskSizeGb} GB"
            }.apply { contentDescription = ctx.getString(R.string.home_disk_size_cd); setPadding(ctx.dp(12), 0, ctx.dp(12), ctx.dp(8)) })
        val cpuStatus = Ui.text(ctx, M.attr.textAppearanceBodySmall, M.attr.colorOnSurfaceVariant,
            if (ExperimentalCpuPerformance.enabled(ctx) && !GuestAgent.connected) ctx.getString(R.string.home_cpu_will_apply) else ExperimentalCpuPerformance.status).apply {
            tag = liveOptionTag
        }
        val listener: (String) -> Unit = { cpuStatus.text = if (ExperimentalCpuPerformance.enabled(ctx) && !GuestAgent.connected) ctx.getString(R.string.home_cpu_will_apply) else it }
        cpuStatus.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { ExperimentalCpuPerformance.listen(listener) }
            override fun onViewDetachedFromWindow(v: View) { ExperimentalCpuPerformance.unlisten(listener) }
        })
        val experimental = Ui.switchRow(ctx, ctx.getString(R.string.home_experimental_cpu),
            ctx.getString(R.string.home_experimental_cpu_summary),
            ExperimentalCpuPerformance.enabled(ctx)) { on -> ExperimentalCpuPerformance.setEnabled(ctx, on) }.keepVisibleWhenCollapsed()
        experimental.gravity = Gravity.TOP
        (experimental.getChildAt(1).layoutParams as LinearLayout.LayoutParams).topMargin = ctx.dp(2)
        cpuStatus.setPadding(ctx.dp(20), 0, ctx.dp(20), ctx.dp(12))
        val rows = listOfNotNull(cores, memory, memoryLimit(), disk, experimental, cpuStatus)
        return Ui.section(ctx, ctx.getString(R.string.home_section_performance), *rows.toTypedArray())
    }

    /** Android 17 and newer only: older Android has no per-app memory limiter. */
    private fun memoryLimit(): View? {
        val activity = ctx as? android.app.Activity
        if (Build.VERSION.SDK_INT < 37 || activity == null) return null
        val about = ctx.getString(R.string.home_memory_limit_summary)
        fun summary() = about + (VmAccess.memoryLimitProblem?.let { ctx.getString(R.string.home_memory_limit_problem, it) } ?: "")
        fun wanted() = prefs.getBoolean(VmAccess.PREF_MEMORY_LIMIT, false)
        lateinit var row: LinearLayout
        row = Ui.switchRow(ctx, ctx.getString(R.string.home_memory_limit_title), summary(), wanted()) { on ->
            // Also reached when a failed try flips the switch back: nothing is on, so nothing to undo.
            if (!on && !wanted()) return@switchRow
            val toggle = row.getChildAt(1) as MaterialSwitch
            row.isEnabled = false
            toggle.isEnabled = false
            // Off stops the reapplying even if Shizuku can't undo it now; a phone restart does.
            if (!on) prefs.edit().putBoolean(VmAccess.PREF_MEMORY_LIMIT, false).apply()
            VmAccess.setMemoryLimitLifted(activity, on) { worked ->
                row.isEnabled = true
                toggle.isEnabled = true
                if (on && worked) {
                    prefs.edit().putBoolean(VmAccess.PREF_MEMORY_LIMIT, true).apply()
                    Toast.makeText(ctx, R.string.home_memory_limit_toast, Toast.LENGTH_LONG).show()
                } else if (on) {
                    toggle.isChecked = false
                }
                row.setSummary(summary())
                row.contentDescription = ctx.getString(R.string.home_memory_limit_cd, summary())
            }
        }
        return row.keepVisibleWhenCollapsed()
    }

    private fun startup() = Ui.section(ctx, ctx.getString(R.string.home_section_startup),
        Ui.row(ctx, ctx.getString(R.string.home_open_to), "", Ui.segmented(ctx, listOf(
            ctx.getString(R.string.home_settings),
            ctx.getString(R.string.home_windows),
        ),
            if (prefs.getBoolean(MainActivity.BOOT_ON_LAUNCH, false)) 1 else 0) {
            prefs.edit().putBoolean(MainActivity.BOOT_ON_LAUNCH, it == 1).apply()
        }))

    private fun advanced(running: Boolean, machine: Machine): View {
        val rows = mutableListOf<View>(
            Ui.row(ctx, ctx.getString(R.string.home_logs), ctx.getString(R.string.home_logs_summary), Ui.chevron(ctx)) { actions.showLogs() }
                .keepVisibleWhenCollapsed(),
            Ui.switchRow(ctx, ctx.getString(R.string.home_update_drivers),
                ctx.getString(R.string.home_update_drivers_summary),
                prefs.getBoolean(GuestAgent.PREF_UPDATES, true)) { on ->
                prefs.edit().putBoolean(GuestAgent.PREF_UPDATES, on).apply()
                GuestAgent.applyManagerSettings(ctx)
            },
            Ui.switchRow(ctx, ctx.getString(R.string.home_adjust_aspect),
                ctx.getString(R.string.home_adjust_aspect_summary),
                prefs.getBoolean(GuestAgent.PREF_SCREEN, true)) { on ->
                prefs.edit().putBoolean(GuestAgent.PREF_SCREEN, on).apply()
                GuestAgent.applyManagerSettings(ctx)
            },
        )
        if (running) {
            rows += Ui.row(ctx, ctx.getString(R.string.home_force_stop), ctx.getString(R.string.home_force_stop_summary), Ui.chevron(ctx)) {
                MaterialAlertDialogBuilder(ctx)
                    .setTitle(ctx.getString(R.string.home_force_stop_question))
                    .setMessage(ctx.getString(R.string.home_force_stop_message))
                    .setNegativeButton(ctx.getString(R.string.home_cancel), null)
                    .setPositiveButton(ctx.getString(R.string.home_force_stop)) { _, _ -> actions.forceStop() }
                    .show()
            }.keepVisibleWhenCollapsed()
        } else {
            rows += Ui.row(
                ctx,
                ctx.getString(R.string.home_repair_drivers),
                ctx.getString(R.string.home_repair_drivers_summary),
                Ui.chevron(ctx),
            ) { actions.updateGuestDrivers() }
            rows += Ui.row(ctx, ctx.getString(R.string.home_reinstall_windows), ctx.getString(R.string.home_reinstall_windows_summary), Ui.chevron(ctx)) {
                MaterialAlertDialogBuilder(ctx)
                    .setTitle(ctx.getString(R.string.home_reinstall_windows_question))
                    .setMessage(ctx.getString(R.string.home_reinstall_windows_message))
                    .setNegativeButton(ctx.getString(R.string.home_cancel), null)
                    .setPositiveButton(ctx.getString(R.string.home_continue)) { _, _ -> actions.reinstall() }
                    .show()
            }
        }
        if (Updater.enabled(ctx)) {
            val skipped = Updater.declined(ctx)
            val summary = if (skipped == null) "HyperWin ${Updater.current(ctx)}"
            else ctx.getString(R.string.home_update_skipped, Updater.current(ctx), skipped)
            rows += Ui.row(ctx, ctx.getString(R.string.home_check_updates), summary, Ui.chevron(ctx)) {
                (ctx as? android.app.Activity)?.let { Updater.check(it, manual = true) }
            }
        }
        return Ui.section(ctx, ctx.getString(R.string.home_section_advanced), *rows.toTypedArray())
    }

    /** The projects whose code ships in the app, each with its own license text (assets/licenses). */
    private fun about() = Ui.section(ctx, ctx.getString(R.string.home_section_about),
        Ui.row(ctx, ctx.getString(R.string.home_open_source_licenses), ctx.getString(R.string.home_open_source_licenses_summary), Ui.chevron(ctx)) {
            // index.txt: file|name|what it does here|license
            val entries = ctx.assets.open("licenses/index.txt").bufferedReader().readLines().map { it.split('|') }.filter { it.size == 4 }
            MaterialAlertDialogBuilder(ctx)
                .setTitle(ctx.getString(R.string.home_open_source_licenses))
                .setItems(entries.map { "${it[1]}\n${it[2]} · ${it[3]}" }.toTypedArray()) { _, i ->
                    MaterialAlertDialogBuilder(ctx)
                        .setTitle(entries[i][1])
                        .setMessage(ctx.assets.open("licenses/${entries[i][0]}").bufferedReader().readText())
                        .setPositiveButton(ctx.getString(R.string.home_close), null)
                        .show()
                }
                .setPositiveButton(ctx.getString(R.string.home_close), null)
                .show()
        })

    companion object {
        /** Most memory a machine may ask for: two thirds of the phone's, in 512 MB steps. */
        fun maxMemoryMb(ctx: Context): Int {
            val info = ActivityManager.MemoryInfo()
            (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
            val twoThirds = (info.totalMem / (1024 * 1024) * 2 / 3).toInt() / 512 * 512
            return maxOf(twoThirds, Machine.MIN_MEMORY_MB)
        }
    }
}
