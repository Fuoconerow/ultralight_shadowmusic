package com.fuoconerow.shadowmusic

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextView

/**
 * Scheda Impostazioni, compatta come nell'app originale: ogni sezione è un riquadro chiuso
 * (icona lime, titolo, freccia) che si apre al tocco e mostra le sue voci.
 * "Informazioni" resta aperta in fondo. Tutto costruito qui, niente librerie.
 */
class SettingsScreen(
    root: View,
    /** "Esporta tutto": salva in Download/ShadowMusic. */
    onExport: () -> Unit,
    /** "Importa": si sceglie una cartella, l'app riconosce cosa contiene. */
    onImport: () -> Unit,
) {
    private val context = root.context
    private val inflater = LayoutInflater.from(context)
    private val list: LinearLayout = root.findViewById(R.id.settings_list)
    private val lime = context.getColor(R.color.lime)
    private val dim = context.getColor(R.color.text_dim)
    private val dp = context.resources.displayMetrics.density

    /** Dove finiscono le voci: il corpo del riquadro aperto per ultimo, o la lista. */
    private var target: LinearLayout = list

    init {
        list.setPadding(0, px(8), 0, list.paddingBottom)

        card(R.string.set_playback, R.drawable.ic_play)
        item(R.string.set_keep_playing, context.getString(R.string.set_keep_playing_desc)).apply {
            control().addView(Switch(context).apply {
                isChecked = Settings.keepPlayingOnClose
                thumbTintList = states(lime, Color.rgb(0xC8, 0xCC, 0xC6))
                trackTintList = states(Color.argb(0x80, 0xC6, 0xF4, 0x32), Color.argb(0x50, 0x8A, 0x8F, 0x8C))
                setOnCheckedChangeListener { _, on -> Settings.keepPlayingOnClose = on }
            })
            // si può toccare tutta la riga, non solo l'interruttore
            setOnClickListener { (control().getChildAt(0) as Switch).toggle() }
            setBackgroundResource(ripple())
        }

        card(R.string.set_home, R.drawable.ic_bolt)
        item(R.string.set_fast_order, context.getString(R.string.set_fast_order_desc))
        target.addView(RadioGroup(context).apply {
            setPadding(px(12), 0, px(16), px(6))
            listOf(
                Settings.FastOrder.NEWEST to R.string.set_fast_newest,
                Settings.FastOrder.RANDOM to R.string.set_fast_random,
                Settings.FastOrder.NEWEST_3_THEN_RANDOM to R.string.set_fast_newest3,
            ).forEach { (order, label) ->
                addView(RadioButton(context).apply {
                    id = View.generateViewId()
                    setText(label)
                    setTextColor(context.getColor(R.color.text))
                    textSize = 15f
                    buttonTintList = states(lime, dim)
                    minHeight = px(44)
                    setPadding(px(8), 0, 0, 0)
                    isChecked = Settings.fastOrder == order
                    setOnCheckedChangeListener { _, on -> if (on) Settings.fastOrder = order }
                }, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
        })

        card(R.string.set_data, R.drawable.ic_download)
        item(R.string.set_export, context.getString(R.string.set_export_desc)).apply {
            control().addView(chevron())
            setBackgroundResource(ripple())
            setOnClickListener { onExport() }
        }
        item(R.string.set_import, context.getString(R.string.set_import_desc)).apply {
            control().addView(chevron())
            setBackgroundResource(ripple())
            setOnClickListener { onImport() }
        }

        card(R.string.set_auto, R.drawable.ic_auto)
        androidAutoGuide()

        // Informazioni: sempre aperta, in fondo
        target = list
        section(R.string.set_info, R.drawable.ic_info)
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            .getOrNull().orEmpty()
        item(R.string.app_name, context.getString(R.string.set_version, version))
        list.addView(TextView(context).apply {
            setText(R.string.set_about)
            setTextColor(dim)
            textSize = 13f
            setLineSpacing(0f, 1.15f)
            setPadding(px(20), px(4), px(20), px(6))
        })
        list.addView(TextView(context).apply {
            setText(R.string.set_credits)
            setTextColor(lime)
            textSize = 12f
            setPadding(px(20), px(6), px(20), 0)
        })
    }

    // ---- Android Auto ----

    private val autoPackage = "com.google.android.projection.gearhead"

    /** Guida alla prima connessione (come nella vecchia app) e pulsante per aprire Android Auto. */
    private fun androidAutoGuide() {
        target.addView(note(context.getString(R.string.auto_intro)))
        // non si chiede se è installata: su alcuni telefoni (es. ASUS) Android Auto è un'app di
        // sistema "protetta" e risulta assente anche quando c'è. Si prova ad aprirla, poi il Play Store.
        target.addView(TextView(context).apply {
            setText(R.string.auto_open)
            setTextColor(context.getColor(R.color.text))
            textSize = 14f
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_pill_lime)
            setPadding(px(18), 0, px(18), 0)
            setOnClickListener { if (!openAndroidAuto()) openStore() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(40)).apply {
            marginStart = px(20)
            topMargin = px(4)
            bottomMargin = px(10)
        })
        listOf(R.string.auto_step1, R.string.auto_step2, R.string.auto_step3, R.string.auto_step4, R.string.auto_step5)
            .forEachIndexed { i, text -> step(i + 1, context.getString(text)) }
    }

    /** Impostazioni di Android Auto; se il telefono non le espone, la sua scheda di sistema. false = non c'è. */
    private fun openAndroidAuto(): Boolean {
        val tries = listOf(
            Intent(Intent.ACTION_APPLICATION_PREFERENCES).setPackage(autoPackage),
            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:$autoPackage")),
        )
        for (intent in tries) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return true
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        return false
    }

    private fun openStore() {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$autoPackage"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://play.google.com/store/apps/details?id=$autoPackage")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    /** Passaggio numerato: cerchio lime col numero, testo accanto. */
    private fun step(n: Int, text: String) {
        target.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(px(20), px(6), px(16), px(6))
            addView(TextView(context).apply {
                this.text = n.toString()
                setTextColor(lime)
                textSize = 13f
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                setBackgroundResource(R.drawable.bg_step)
            }, LinearLayout.LayoutParams(px(26), px(26)))
            addView(TextView(context).apply {
                this.text = text
                setTextColor(context.getColor(R.color.text))
                textSize = 14f
                setLineSpacing(0f, 1.12f)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = px(12) })
        })
    }

    // ---- Riquadri ----

    /**
     * Riquadro chiuso con icona, titolo e freccia; al tocco si apre (o si richiude).
     * Le voci aggiunte dopo finiscono dentro.
     */
    private fun card(title: Int, icon: Int) {
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, 0, 0, px(8))
        }
        val arrow = ImageView(context).apply {
            setImageResource(R.drawable.ic_expand_more)
            imageTintList = ColorStateList.valueOf(dim)
        }
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(16), px(14), px(14), px(14))
            setBackgroundResource(ripple())
            addView(ImageView(context).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(lime)
            }, LinearLayout.LayoutParams(px(24), px(24)))
            addView(TextView(context).apply {
                setText(title)
                setTextColor(context.getColor(R.color.text))
                textSize = 16f
                setTypeface(typeface, Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = px(16) })
            addView(arrow, LinearLayout.LayoutParams(px(24), px(24)))
            setOnClickListener {
                val open = body.visibility != View.VISIBLE
                body.visibility = if (open) View.VISIBLE else View.GONE
                arrow.animate().rotation(if (open) 180f else 0f).setDuration(180).start()
            }
        }
        list.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            clipToOutline = true
            addView(header)
            addView(body)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = px(12)
            marginEnd = px(12)
            topMargin = px(10)
        })
        target = body
    }

    /** Titolo di sezione aperta: bianco con l'icona lime, come nella Home. */
    private fun section(title: Int, icon: Int) {
        list.addView((inflater.inflate(R.layout.home_section_title, list, false) as TextView).apply {
            setText(title)
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
        })
    }

    private fun item(title: Int, subtitle: String): View =
        inflater.inflate(R.layout.settings_item, target, false).also {
            it.findViewById<TextView>(R.id.title).setText(title)
            it.findViewById<TextView>(R.id.subtitle).text = subtitle
            target.addView(it)
        }

    private fun note(text: String) = TextView(context).apply {
        this.text = text
        setTextColor(dim)
        textSize = 13f
        setLineSpacing(0f, 1.12f)
        setPadding(px(20), px(2), px(20), px(8))
    }

    private fun chevron() = ImageView(context).apply {
        setImageResource(R.drawable.ic_expand_more)
        rotation = -90f
        imageTintList = ColorStateList.valueOf(dim)
        layoutParams = FrameLayout.LayoutParams(px(22), px(22))
    }

    private fun View.control(): ViewGroup = findViewById(R.id.control)

    private fun px(v: Int) = (v * dp).toInt()

    private fun ripple(): Int {
        val a = context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
        return a.getResourceId(0, 0).also { a.recycle() }
    }

    private fun states(on: Int, off: Int) = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
        intArrayOf(on, off),
    )
}
