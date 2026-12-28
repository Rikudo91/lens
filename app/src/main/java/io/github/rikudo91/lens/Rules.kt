package io.github.rikudo91.lens

import io.github.rikudo91.lens.core.Kinds
import kotlinx.serialization.Serializable
import java.io.File

/** "Files like this go to that folder." Every condition that is filled in must hold. */
@Serializable
data class Rule(val id: Long, val exts: List<String> = emptyList(), val contains: String = "", val tag: String = "", val label: Int = 0, val from: String = "", val to: String) {
    val usable get() = exts.isNotEmpty() || contains.isNotBlank() || tag.isNotEmpty() || label != 0
}

object Rules {
    fun fits(r: Rule, name: String, item: Item?): Boolean = r.usable &&
        (r.exts.isEmpty() || Kinds.ext(name) in r.exts) && (r.contains.isBlank() || name.contains(r.contains.trim(), true)) &&
        (r.tag.isEmpty() || item?.tags?.any { it.equals(r.tag, true) } == true) && (r.label == 0 || item?.label == r.label)

    /** What the rule would move: files in its starting folder, or else every file Lens knows. */
    fun matches(r: Rule): List<File> {
        val known = Library.data.items.associateBy { it.path }
        val files = if (r.from.isNotEmpty()) File(r.from).listFiles()?.filter { it.isFile && !it.name.startsWith(".") }.orEmpty() else known.keys.filter { !it.startsWith("shared:") }.map(::File).filter { it.isFile }
        return files.filter { it.parent != r.to && fits(r, it.name, known[it.path]) }.sortedBy { it.name.lowercase() }
    }

    fun parseExts(s: String) = s.lowercase().split(' ', ',', ';', '،').map { it.trim().trimStart('*', '.') }.filter { it.isNotEmpty() }.distinct()
}
