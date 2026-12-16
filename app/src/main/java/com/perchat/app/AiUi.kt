package com.perchat.app

import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import kotlin.concurrent.thread

/** Screens for choosing the AI and managing API keys and web AIs. */
class AiUi(private val a: AppCompatActivity, private val onChanged: () -> Unit) {
    private fun dp(v: Int) = Pal.dp(v)
    private fun toast(m: String) = Toast.makeText(a, m, Toast.LENGTH_LONG).show()

    private fun describe(p: Prov): String = when (p.kind) {
        Ai.PERCHANCE -> "Perchance (built in, free)"
        Ai.API -> {
            val k = ApiKeys.find(a, p.id.removePrefix("api:"))
            p.name + " (API)" + (k?.let { " · " + it.model } ?: "") + (if (k != null && !ApiKeys.usable(k)) "  ⚠" else "")
        }
        else -> p.name
    }

    /** Quick picker: which AI answers from now on. */
    fun chooser() {
        val provs = Ai.all(a)
        val labels = mutableListOf("Auto (try them one after another)")
        provs.forEach { labels.add(describe(it)) }
        labels.add("Manage AI models…")
        val cur = Ai.choice(a)
        val idx = if (cur == Ai.AUTO) 0 else (provs.indexOfFirst { it.id == cur } + 1).coerceAtLeast(1)
        Pal.dialog(a).setTitle("Which AI should answer?")
            .setSingleChoiceItems(labels.toTypedArray(), idx) { d, i ->
                d.dismiss()
                when {
                    i == 0 -> { Ai.setChoice(a, Ai.AUTO); onChanged() }
                    i <= provs.size -> { Ai.setChoice(a, provs[i - 1].id); onChanged() }
                    else -> manage()
                }
            }.setNegativeButton("Close", null).show()
    }

    fun manage() {
        val keys = ApiKeys.keys(a)
        val ready = WebSites.all(a).count { WebSites.ready(a, it.id) }
        showRows(a, "AI models", listOf(
            MenuRow("Active AI: " + Ai.name(a, Ai.choice(a)), R.drawable.ic_chat) { chooser() },
            MenuRow("If one fails, try another: " + (if (Ai.fallbackOn(a)) "ON" else "OFF"), R.drawable.ic_refresh) {
                Ai.setFallback(a, !Ai.fallbackOn(a)); manage()
            },
            MenuRow("API keys (${keys.size})", R.drawable.ic_link) { apiList() },
            MenuRow("Add an API key", R.drawable.ic_add) { addApi() },
            MenuRow("Web AIs ($ready set up)", R.drawable.ic_globe) { webList() },
            MenuRow("Add your own web AI", R.drawable.ic_add) { addWeb() }
        ))
    }

    // ---------- API keys ----------
    private fun apiList() {
        val keys = ApiKeys.keys(a)
        if (keys.isEmpty()) { addApi(); return }
        showRows(a, "API keys", keys.map { k ->
            MenuRow((k.label.ifBlank { k.model }) + " · " + k.model + "\n" + ApiKeys.status(k) + " · used ${k.uses}×",
                if (ApiKeys.usable(k)) R.drawable.ic_check else R.drawable.ic_close) { keyMenu(k) }
        } + MenuRow("Add an API key", R.drawable.ic_add) { addApi() }, "Back") { manage() }
    }

    private fun keyMenu(k: ApiKey) {
        Pal.dialog(a).setTitle(k.label.ifBlank { k.model }).setMessage(k.baseUrl + "\n" + ApiKeys.mask(k.key) + "\n" + ApiKeys.status(k))
            .setRows(listOf(
                MenuRow("Use this AI", R.drawable.ic_check) { Ai.setChoice(a, "api:" + k.id); onChanged(); toast("Now using ${k.label.ifBlank { k.model }}") },
                MenuRow("Test it", R.drawable.ic_play) {
                    toast("Testing…")
                    thread { val r = ApiClient.test(k); a.runOnUiThread { toast(r) } }
                },
                MenuRow("Edit", R.drawable.ic_pencil) { apiForm(k, null) },
                MenuRow("Clear error / quota status", R.drawable.ic_refresh) { ApiKeys.reset(a, k); apiList() },
                MenuRow("Delete", R.drawable.ic_trash) {
                    Pal.dialog(a).setTitle("Delete this key?").setMessage(k.label.ifBlank { k.model })
                        .setPositiveButton("Delete") { _, _ ->
                            ApiKeys.keys(a).remove(k); ApiKeys.save(a)
                            if (Ai.choice(a) == "api:" + k.id) Ai.setChoice(a, Ai.PERCHANCE_ID)
                            onChanged(); apiList()
                        }.setNegativeButton("Cancel", null).show()
                }
            )).setNegativeButton("Back") { _, _ -> apiList() }.show()
    }

    private fun addApi() {
        showRows(a, "Pick a service", ApiKeys.presets.map { p ->
            MenuRow(p.name + "\n" + p.model, R.drawable.ic_link) { apiForm(null, p) }
        }, "Back") { manage() }
    }

    private fun field(hint: String, text: String, secret: Boolean = false) = EditText(a).apply {
        this.hint = hint; setText(text); setTextColor(Pal.text); setHintTextColor(Pal.dim); textSize = 15f; setSingleLine()
        background = Pal.round(Pal.bubble, 14); setPadding(dp(14), dp(10), dp(14), dp(10))
        inputType = InputType.TYPE_CLASS_TEXT or (if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_URI)
    }

    private fun apiForm(existing: ApiKey?, preset: ApiPreset?) {
        val label = field("Name (for example My OpenRouter)", existing?.label ?: preset?.name ?: "")
        val url = field("Base URL", existing?.baseUrl ?: preset?.baseUrl ?: "")
        val model = field("Model", existing?.model ?: preset?.model ?: "")
        val key = field("API key (leave empty for a local server)", existing?.key ?: "", secret = true)
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        listOf(label, url, model, key).forEach { box.addView(it, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }) }
        fun build(): ApiKey? {
            val u = url.text.toString().trim(); val m = model.text.toString().trim()
            if (!u.startsWith("http") || m.isEmpty()) { toast("A base URL starting with http and a model name are needed"); return null }
            return ApiKey(existing?.id ?: java.util.UUID.randomUUID().toString(), label.text.toString().trim().ifBlank { m }, u.trimEnd('/'), m, key.text.toString().trim())
        }
        Pal.dialog(a).setTitle(if (existing == null) "Add API key" else "Edit API key").setView(box)
            .setPositiveButton("Save") { _, _ ->
                val k = build() ?: return@setPositiveButton
                val list = ApiKeys.keys(a)
                val i = list.indexOfFirst { it.id == k.id }
                if (i >= 0) { k.uses = list[i].uses; list[i] = k } else list.add(k)
                ApiKeys.save(a); onChanged()
                toast("Saved. Pick it under “Active AI” to use it.")
                apiList()
            }
            .setNeutralButton("Test") { _, _ ->
                val k = build() ?: return@setNeutralButton
                toast("Testing…")
                thread { val r = ApiClient.test(k); a.runOnUiThread { toast(r) } }
            }
            .setNegativeButton("Cancel", null).show()
    }

    // ---------- web AIs ----------
    private fun webList() {
        showRows(a, "Web AIs", WebSites.all(a).map { s ->
            val ok = WebSites.ready(a, s.id)
            MenuRow(s.name + (if (s.custom) " (yours)" else "") + "\n" + (if (ok) "Ready" else "Not set up. Tap to log in"), if (ok) R.drawable.ic_check else R.drawable.ic_close) { siteMenu(s) }
        } + MenuRow("Add your own web AI", R.drawable.ic_add) { addWeb() }, "Back") { manage() }
    }

    private fun siteMenu(s: WebSite) {
        val ok = WebSites.ready(a, s.id)
        val rows = mutableListOf<MenuRow>()
        if (ok) rows.add(MenuRow("Use this AI", R.drawable.ic_check) { Ai.setChoice(a, "web:" + s.id); onChanged(); toast("Now using ${s.name}") })
        rows.add(MenuRow(if (ok) "Log in again / change account" else "Log in and set up", R.drawable.ic_link) {
            WebLoginUi(a, s) { onChanged(); toast("${s.name} is ready"); webList() }.show()
        })
        if (ok) rows.add(MenuRow("Log out and forget this site", R.drawable.ic_close) {
            WebSites.clearSite(a, s)
            if (Ai.choice(a) == "web:" + s.id) Ai.setChoice(a, Ai.PERCHANCE_ID)
            onChanged(); webList()
        })
        if (s.custom) rows.add(MenuRow("Remove this site", R.drawable.ic_trash) {
            WebSites.clearSite(a, s); WebSites.removeCustom(a, s.id)
            if (Ai.choice(a) == "web:" + s.id) Ai.setChoice(a, Ai.PERCHANCE_ID)
            onChanged(); webList()
        })
        Pal.dialog(a).setTitle(s.name)
            .setMessage("Runs in a hidden browser, so it needs a login once. Each reply takes a few seconds longer than an API. Some sites (like Google) may refuse sign-in inside an app.")
            .setRows(rows).setNegativeButton("Back") { _, _ -> webList() }.show()
    }

    private fun addWeb() {
        val name = field("Name (for example Poe)", "")
        val url = field("Website address", "")
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        listOf(name, url).forEach { box.addView(it, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }) }
        Pal.dialog(a).setTitle("Add your own web AI").setMessage("Any website with a chat box. PerChat types into it and reads the reply.").setView(box)
            .setPositiveButton("Add & log in") { _, _ ->
                if (WebSites.addCustom(a, name.text.toString(), url.text.toString())) {
                    val s = WebSites.customSites(a).last()
                    WebLoginUi(a, s) { onChanged(); toast("${s.name} is ready"); webList() }.show()
                } else toast("Enter a name and a valid website address")
            }.setNegativeButton("Cancel", null).show()
    }
}
