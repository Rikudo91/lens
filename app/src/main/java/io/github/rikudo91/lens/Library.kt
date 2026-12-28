package io.github.rikudo91.lens

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** What Lens remembers about one file. [print] recognises it after another app moved or renamed it. */
@Serializable
data class Item(
    val path: String, val name: String, val size: Long = 0, val print: String = "",
    val opened: Long = 0, val label: Int = 0, val tags: List<String> = emptyList(),
) {
    val kept get() = label != 0 || tags.isNotEmpty()
}

@Serializable
data class Data(
    val items: List<Item> = emptyList(),
    /** Main app per extension, as "package/activity". */
    val mainApp: Map<String, String> = emptyMap(),
    val folders: List<String> = emptyList(),
    val rules: List<Rule> = emptyList(),
    val arabic: Boolean = false,
)

object Library {
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var store: File
    var data by mutableStateOf(Data()); private set

    @Synchronized fun init(c: Context) {
        val f = File(c.filesDir, "library.json")
        if (::store.isInitialized && store == f) return
        store = f
        data = if (!f.exists()) Data() else runCatching { json.decodeFromString<Data>(f.readText()) }.getOrElse {
            f.copyTo(File(f.path + ".damaged"), true); Data() // never throw tags away silently
        }
    }

    @Synchronized private fun save(d: Data) {
        data = d
        val tmp = File(store.path + ".new")
        tmp.writeText(json.encodeToString(Data.serializer(), d))
        tmp.renameTo(store)
    }

    fun find(path: String, print: String): Item? {
        data.items.firstOrNull { it.path == path }?.let { return it }
        // Same contents, and the place we knew is gone: it was moved.
        return data.items.firstOrNull { it.print == print && print.isNotEmpty() && !File(it.path).exists() }
    }

    @Synchronized fun opened(path: String, name: String, size: Long, print: String): Item {
        val old = find(path, print)
        val item = (old ?: Item(path, name)).copy(path = path, name = name, size = size, print = print, opened = System.currentTimeMillis())
        val rest = data.items.filter { it != old && it.path != path }
        val (kept, plain) = rest.partition { it.kept }
        save(data.copy(items = listOf(item) + (kept + plain.sortedByDescending { it.opened }.take(200))))
        return item
    }

    @Synchronized fun update(path: String, change: (Item) -> Item) = save(data.copy(items = data.items.map { if (it.path == path) change(it) else it }))
    @Synchronized fun forget(path: String) = save(data.copy(items = data.items.filter { it.path != path }))
    @Synchronized fun setMainApp(key: String, component: String) = save(data.copy(mainApp = data.mainApp + (key to component)))
    @Synchronized fun usedFolder(path: String) = save(data.copy(folders = (listOf(path) + data.folders.filter { it != path }).take(6)))

    @Synchronized fun setRule(r: Rule) = save(data.copy(rules = if (data.rules.any { it.id == r.id }) data.rules.map { if (it.id == r.id) r else it } else data.rules + r))
    @Synchronized fun dropRule(id: Long) = save(data.copy(rules = data.rules.filter { it.id != id }))
    @Synchronized fun setArabic(on: Boolean) = save(data.copy(arabic = on))

    val allTags get() = data.items.flatMap { it.tags }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }

    fun print(size: Long, s: InputStream): String {
        val b = ByteArray(65536); var n = 0
        while (n < b.size) { val k = s.read(b, n, b.size - n); if (k < 0) break; n += k }
        val d = MessageDigest.getInstance("SHA-256").apply { update(b, 0, n) }.digest()
        return "$size-" + d.take(12).joinToString("") { "%02x".format(it) }
    }
}
