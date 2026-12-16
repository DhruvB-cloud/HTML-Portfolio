package app.checkout

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateListOf
import app.checkout.core.Verdict
import app.checkout.core.WardrobeItem
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class Todo(val id: String, val title: String, val notes: String, val list: String, val source: String, val done: Boolean, val created: Long)
data class Item(val id: String, val name: String, val category: String, val colors: String, val notes: String, val description: String, val hasPhoto: Boolean)
data class HistoryEntry(val id: String, val at: Long, val score: Int, val headline: String, val decision: String, val hasPhoto: Boolean)

/** Everything is stored on the phone: settings in SharedPreferences, lists as JSON files, photos as JPEG files. */
object Store {
    private lateinit var dir: File
    private lateinit var prefs: SharedPreferences

    val todos = mutableStateListOf<Todo>()
    val wardrobe = mutableStateListOf<Item>()
    val history = mutableStateListOf<HistoryEntry>()

    fun init(context: Context) {
        dir = context.filesDir
        prefs = context.getSharedPreferences("checkout", Context.MODE_PRIVATE)
        File(dir, "wardrobe").mkdirs(); File(dir, "history").mkdirs()
        todos.addAll(readArray("todos.json").map { o ->
            Todo(o.getString("id"), o.getString("title"), o.optString("notes"), o.optString("list", "shopping"), o.optString("source", "manual"), o.optBoolean("done"), o.optLong("created"))
        })
        wardrobe.addAll(readArray("wardrobe.json").map { o ->
            Item(o.getString("id"), o.getString("name"), o.optString("category"), o.optString("colors"), o.optString("notes"), o.optString("description"), o.optBoolean("hasPhoto"))
        })
        history.addAll(readArray("history.json").map { o ->
            HistoryEntry(o.getString("id"), o.getLong("at"), o.getInt("score"), o.optString("headline"), o.optString("decision"), o.optBoolean("hasPhoto"))
        })
    }

    // ------------------------------------------------------------ settings
    private fun str(key: String, def: String) = prefs.getString(key, def) ?: def
    var apiKey: String get() = str("apiKey", ""); set(v) = prefs.edit().putString("apiKey", v.trim()).apply()
    var effort: String get() = str("effort", "medium"); set(v) = prefs.edit().putString("effort", v).apply()
    var lang: String get() = str("lang", "en-IN"); set(v) = prefs.edit().putString("lang", v).apply()
    var city: String get() = str("city", ""); set(v) = prefs.edit().putString("city", v.trim()).apply()
    var mirrorOn: Boolean get() = prefs.getBoolean("mirrorOn", false); set(v) = prefs.edit().putBoolean("mirrorOn", v).apply()

    // ------------------------------------------------------------ to-dos
    fun addTodo(title: String, notes: String = "", list: String = "shopping", source: String = "manual") {
        todos.add(0, Todo(newId(), title, notes, list, source, false, System.currentTimeMillis())); saveTodos()
    }
    fun toggleTodo(id: String) { replace(todos, { it.id == id }) { it.copy(done = !it.done) }; saveTodos() }
    fun removeTodo(id: String) { todos.removeAll { it.id == id }; saveTodos() }
    fun clearDone(list: String) { todos.removeAll { it.done && it.list == list }; saveTodos() }
    private fun saveTodos() = writeArray("todos.json", todos.map {
        JSONObject().put("id", it.id).put("title", it.title).put("notes", it.notes).put("list", it.list).put("source", it.source).put("done", it.done).put("created", it.created)
    })

    // ------------------------------------------------------------ wardrobe
    fun addItem(name: String, category: String, colors: String, notes: String, photoJpeg: ByteArray?): Item {
        val item = Item(newId(), name, category, colors, notes, "", photoJpeg != null)
        if (photoJpeg != null) itemPhoto(item.id).writeBytes(photoJpeg)
        wardrobe.add(0, item); saveWardrobe(); return item
    }
    fun setDescription(id: String, description: String) { replace(wardrobe, { it.id == id }) { it.copy(description = description) }; saveWardrobe() }
    fun removeItem(id: String) { wardrobe.removeAll { it.id == id }; itemPhoto(id).delete(); saveWardrobe() }
    fun itemPhoto(id: String) = File(dir, "wardrobe/$id.jpg")
    fun wardrobeForClaude(): List<WardrobeItem> = wardrobe.toList().map {
        WardrobeItem(it.id, it.name, it.category, it.colors, it.notes, it.description, if (it.hasPhoto) itemPhoto(it.id).takeIf { f -> f.exists() }?.readBytes() else null)
    }
    private fun saveWardrobe() = writeArray("wardrobe.json", wardrobe.map {
        JSONObject().put("id", it.id).put("name", it.name).put("category", it.category).put("colors", it.colors).put("notes", it.notes).put("description", it.description).put("hasPhoto", it.hasPhoto)
    })

    // ------------------------------------------------------------ history
    fun addHistory(v: Verdict, thumbJpeg: ByteArray?) {
        val e = HistoryEntry(newId(), System.currentTimeMillis(), v.score, v.headline, v.decision, thumbJpeg != null)
        if (thumbJpeg != null) historyPhoto(e.id).writeBytes(thumbJpeg)
        history.add(0, e)
        while (history.size > 30) history.removeAt(history.lastIndex).also { historyPhoto(it.id).delete() }
        writeArray("history.json", history.map {
            JSONObject().put("id", it.id).put("at", it.at).put("score", it.score).put("headline", it.headline).put("decision", it.decision).put("hasPhoto", it.hasPhoto)
        })
    }
    fun historyPhoto(id: String) = File(dir, "history/$id.jpg")

    // ------------------------------------------------------------ helpers
    private fun newId() = UUID.randomUUID().toString().substring(0, 8)
    private fun <T> replace(list: MutableList<T>, match: (T) -> Boolean, change: (T) -> T) {
        val i = list.indexOfFirst(match); if (i >= 0) list[i] = change(list[i])
    }
    private fun readArray(name: String): List<JSONObject> = runCatching {
        val a = JSONArray(File(dir, name).readText()); (0 until a.length()).map { a.getJSONObject(it) }
    }.getOrDefault(emptyList())
    private fun writeArray(name: String, items: List<JSONObject>) {
        val tmp = File(dir, "$name.tmp"); tmp.writeText(JSONArray(items).toString()); tmp.renameTo(File(dir, name))
    }
}
