package io.github.rikudo91.lens.core

/** Small Markdown to HTML converter for the common syntax. */
object Markdown {
    private fun inline(s: String): String {
        val codes = ArrayList<String>()
        var t = Regex("`([^`]+)`").replace(s) { codes.add(it.groupValues[1]); "\u0001${codes.size - 1}\u0001" }
        t = Office.esc(t)
        t = Regex("!\\[([^\\]]*)]\\(([^)\\s]+)[^)]*\\)").replace(t) { "<i>[${it.groupValues[1].ifEmpty { "image" }}]</i>" }
        t = Regex("\\[([^\\]]+)]\\(([^)\\s]+)[^)]*\\)").replace(t, "<a>$1</a>")
        t = Regex("\\*\\*(.+?)\\*\\*|__(.+?)__").replace(t) { "<b>${it.groupValues[1]}${it.groupValues[2]}</b>" }
        t = Regex("(?<![*\\w])\\*([^*\\s][^*]*)\\*|(?<![_\\w])_([^_\\s][^_]*)_(?!\\w)").replace(t) { "<i>${it.groupValues[1]}${it.groupValues[2]}</i>" }
        t = Regex("~~(.+?)~~").replace(t, "<s>$1</s>")
        return Regex("\u0001(\\d+)\u0001").replace(t) { "<code>${Office.esc(codes[it.groupValues[1].toInt()])}</code>" }
    }

    fun toHtml(src: String): String {
        val out = StringBuilder(); val para = ArrayList<String>()
        val lines = src.replace("\r\n", "\n").split('\n')
        fun flush() { if (para.isNotEmpty()) { out.append("<p dir=auto>${para.joinToString(" ") { inline(it) }}</p>"); para.clear() } }
        val item = Regex("^(\\s*)([-*+]|\\d+[.)])\\s+(.*)$")
        var i = 0
        while (i < lines.size) {
            val line = lines[i]; val t = line.trim()
            when {
                t.startsWith("```") || t.startsWith("~~~") -> {
                    flush(); val fence = t.take(3); val code = StringBuilder(); i++
                    while (i < lines.size && !lines[i].trim().startsWith(fence)) { code.append(lines[i]).append('\n'); i++ }
                    out.append("<pre dir=ltr>${Office.esc(code.toString())}</pre>")
                }
                t.isEmpty() -> flush()
                Regex("^#{1,6}\\s.*").matches(t) -> { flush(); val n = t.takeWhile { it == '#' }.length; out.append("<h$n dir=auto>${inline(t.drop(n).trim().trimEnd('#').trim())}</h$n>") }
                Regex("^([-*_])(\\s*\\1){2,}$").matches(t) -> { flush(); out.append("<hr>") }
                t.startsWith(">") -> { flush(); out.append("<blockquote dir=auto>${inline(t.trimStart('>', ' '))}</blockquote>") }
                t.startsWith("|") && i + 1 < lines.size && Regex("^\\|?[\\s:|-]*-[\\s:|-]*$").matches(lines[i + 1].trim()) -> {
                    flush(); out.append("<table>"); var head = true
                    while (i < lines.size && lines[i].trim().startsWith("|")) {
                        if (!Regex("^[\\s:|-]+$").matches(lines[i])) {
                            val c = if (head) "th" else "td"; head = false
                            out.append("<tr>")
                            lines[i].trim().trim('|').split('|').forEach { out.append("<$c dir=auto>${inline(it.trim())}</$c>") }
                            out.append("</tr>")
                        }
                        i++
                    }
                    out.append("</table>"); i--
                }
                item.matches(line) -> {
                    flush(); val (pad, mark, text) = item.find(line)!!.destructured
                    val body = when { text.startsWith("[ ] ") -> "☐ " + inline(text.drop(4)); text.startsWith("[x] ", true) -> "☑ " + inline(text.drop(4)); else -> (if (mark[0].isDigit()) "$mark " else "• ") + inline(text) }
                    out.append("<div class=li dir=auto style='margin-inline-start:${pad.length / 2 * 1.2}em'>$body</div>")
                }
                else -> para.add(t)
            }
            i++
        }
        flush()
        return out.toString()
    }
}
