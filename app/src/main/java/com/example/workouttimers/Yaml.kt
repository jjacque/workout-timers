package com.example.workouttimers

import java.util.UUID

/**
 * Export / import of [AppData] as YAML.
 *
 * Format (ids are file-local; fresh ids are generated on import):
 *
 *   version: 1
 *   timers:
 *     - id: t1
 *       name: "Work"
 *       color: "#E53935"
 *       seconds: 40
 *   sequences:
 *     - id: s1
 *       name: "Round"
 *       items:
 *         - timer: t1
 *         - timer: t1      # a timer repeated 4 times
 *           times: 4
 *         - serie: s2      # a sequence repeated 3 times
 *           times: 3
 *   week:                # optional weekly plan
 *     monday:
 *       - s1                 # plain entry
 *       - seq: s2            # entry with a label
 *         label: "Morning"
 */
object Yaml {
    fun export(d: AppData): String {
        val tid = d.timers.mapIndexed { i, t -> t.id to "t${i + 1}" }.toMap()
        val sid = d.sequences.mapIndexed { i, s -> s.id to "s${i + 1}" }.toMap()
        val sb = StringBuilder()
        sb.append("# Simple Workout Timers Manager export\nversion: 1\n")
        if (d.timers.isEmpty()) sb.append("timers: []\n") else sb.append("timers:\n")
        for (t in d.timers) {
            sb.append("  - id: ${tid[t.id]}\n")
            sb.append("    name: ${quote(t.name)}\n")
            sb.append("    color: \"${hex(t.color)}\"\n")
            sb.append("    seconds: ${t.seconds}\n")
        }
        if (d.sequences.isEmpty()) sb.append("sequences: []\n") else sb.append("sequences:\n")
        for (s in d.sequences) {
            sb.append("  - id: ${sid[s.id]}\n")
            sb.append("    name: ${quote(s.name)}\n")
            val lines = s.items.mapNotNull { item ->
                when (item) {
                    is TimerItem -> tid[item.timerId]?.let { "      - timer: $it\n" }
                    is TimerSerieItem -> tid[item.timerId]?.let { "      - timer: $it\n        times: ${item.times}\n" }
                    is SerieItem -> sid[item.sequenceId]?.let { "      - serie: $it\n        times: ${item.times}\n" }
                }
            }
            if (lines.isEmpty()) sb.append("    items: []\n") else {
                sb.append("    items:\n")
                lines.forEach { sb.append(it) }
            }
        }
        if (d.week.any { it.isNotEmpty() }) {
            sb.append("week:\n")
            d.week.forEachIndexed { i, ids ->
                val refs = ids.mapNotNull { e -> sid[e.sequenceId]?.let { it to e.label } }
                if (refs.isNotEmpty()) {
                    sb.append("  ${DayKeys[i]}:\n")
                    for ((ref, label) in refs) {
                        if (label.isBlank()) sb.append("    - $ref\n")
                        else sb.append("    - seq: $ref\n      label: ${quote(label)}\n")
                    }
                }
            }
        }
        return sb.toString()
    }

    /** Parse an export. Throws [IllegalArgumentException] with a readable message on bad input. */
    fun parseExport(text: String): AppData {
        val parsed: Any? = try {
            MiniYaml.parse(text)
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Exception) {
            throw IllegalArgumentException("Cannot parse YAML")
        }
        val root = parsed as? Map<*, *> ?: throw IllegalArgumentException("Not a Simple Workout Timers Manager file")

        val timerIds = mutableMapOf<String, String>()
        val timers = list(root["timers"]).mapNotNull { e ->
            val m = e as? Map<*, *> ?: return@mapNotNull null
            val fileId = m["id"] as? String ?: return@mapNotNull null
            val t = TimerDef(
                name = (m["name"] as? String)?.ifBlank { null } ?: "Timer",
                color = parseColor(m["color"] as? String),
                seconds = (m["seconds"] as? String)?.toIntOrNull()?.coerceIn(1, MAX_TIMER_SECONDS) ?: 30,
            )
            timerIds[fileId] = t.id
            t
        }

        val entries = list(root["sequences"]).mapNotNull { it as? Map<*, *> }.filter { it["id"] is String }
        val seqIds = entries.associate { (it["id"] as String) to UUID.randomUUID().toString() }
        var seqs = entries.map { m ->
            val items = list(m["items"]).mapNotNull { e ->
                val im = e as? Map<*, *> ?: return@mapNotNull null
                val timerRef = im["timer"] as? String
                val serieRef = im["serie"] as? String
                when {
                    timerRef != null -> timerIds[timerRef]?.let {
                        val n = (im["times"] as? String)?.toIntOrNull()?.coerceIn(1, 99) ?: 1
                        if (n > 1) TimerSerieItem(it, n) else TimerItem(it)
                    }
                    serieRef != null -> seqIds[serieRef]?.let {
                        SerieItem(it, (im["times"] as? String)?.toIntOrNull()?.coerceIn(1, 99) ?: 1)
                    }
                    else -> null
                }
            }
            WorkoutSequence(
                id = seqIds[m["id"] as String]!!,
                name = (m["name"] as? String)?.ifBlank { null } ?: "Sequence",
                items = items,
            )
        }
        if (timers.isEmpty() && seqs.isEmpty()) throw IllegalArgumentException("Nothing to import")

        // Drop series that would create a loop.
        for (idx in seqs.indices) {
            val current = AppData(timers, seqs)
            val s = seqs[idx]
            val ok = s.items.filter {
                it !is SerieItem || (it.sequenceId != s.id && !current.dependsOn(it.sequenceId, s.id))
            }
            seqs = seqs.toMutableList().also { it[idx] = s.copy(items = ok) }
        }
        val weekMap = root["week"] as? Map<*, *>
        val week = DayKeys.map { key ->
            list(weekMap?.get(key)).mapNotNull { e ->
                when (e) {
                    is String -> seqIds[e]?.let { WeekEntry(it) }
                    is Map<*, *> -> (e["seq"] as? String)?.let { ref ->
                        seqIds[ref]?.let { WeekEntry(it, (e["label"] as? String) ?: "") }
                    }
                    else -> null
                }
            }
        }
        return AppData(timers, seqs, week)
    }

    private fun list(x: Any?): List<Any?> = x as? List<*> ?: emptyList()

    private fun hex(c: Long) = "#%06X".format(c and 0xFFFFFF)

    private fun parseColor(s: String?): Long {
        val h = s?.trim()?.removePrefix("#") ?: return Palette[5]
        val v = h.toLongOrNull(16) ?: return Palette[5]
        return when (h.length) {
            6, 8 -> 0xFF000000 or (v and 0xFFFFFF)
            else -> Palette[5]
        }
    }

    private fun quote(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) when {
            c == '\\' -> sb.append("\\\\")
            c == '"' -> sb.append("\\\"")
            c == '\n' -> sb.append("\\n")
            c == '\r' -> sb.append("\\r")
            c == '\t' -> sb.append("\\t")
            c < ' ' -> sb.append("\\u%04x".format(c.code))
            else -> sb.append(c)
        }
        return sb.append('"').toString()
    }
}

/** Tiny block-style YAML reader: nested maps, lists, scalars (all returned as String). No anchors/flow. */
object MiniYaml {
    fun parse(src: String): Any? {
        val lines = ArrayList<Pair<Int, String>>()
        for (rawLine in src.removePrefix("\uFEFF").lines()) {
            // Tabs only count as indentation when leading; inside values they are kept as they are.
            val lead = rawLine.takeWhile { it == ' ' || it == '\t' }
            val raw = lead.replace("\t", "  ") + rawLine.substring(lead.length)
            val text = stripComment(raw).trimEnd()
            if (text.isBlank() || text.trim() == "---") continue
            lines += (text.length - text.trimStart().length) to text.trim()
        }
        if (lines.isEmpty()) return null
        val p = Parser(lines)
        val result = p.block(lines[0].first)
        if (p.i < lines.size) throw IllegalArgumentException("Unexpected indentation near: ${lines[p.i].second}")
        return result
    }

    private class Parser(val lines: MutableList<Pair<Int, String>>) {
        var i = 0

        private fun isDash(t: String) = t == "-" || t.startsWith("- ")

        fun block(indent: Int): Any? {
            if (i >= lines.size) return null
            return if (isDash(lines[i].second)) list(indent) else map(indent)
        }

        private fun list(indent: Int): List<Any?> {
            val out = mutableListOf<Any?>()
            while (i < lines.size && lines[i].first == indent && isDash(lines[i].second)) {
                val t = lines[i].second
                val rest = t.drop(1).trimStart()
                val childIndent = indent + (t.length - rest.length)
                when {
                    rest.isEmpty() -> {
                        i++
                        out += if (i < lines.size && lines[i].first > indent) block(lines[i].first) else null
                    }
                    splitKey(rest) != null -> {
                        lines[i] = childIndent to rest
                        out += map(childIndent)
                    }
                    else -> {
                        i++
                        out += scalar(rest)
                    }
                }
            }
            return out
        }

        private fun map(indent: Int): Map<String, Any?> {
            val m = linkedMapOf<String, Any?>()
            while (i < lines.size && lines[i].first == indent && !isDash(lines[i].second)) {
                val (k, v) = splitKey(lines[i].second)
                    ?: throw IllegalArgumentException("Expected 'key: value' near: ${lines[i].second}")
                i++
                if (v.isEmpty()) {
                    val next = lines.getOrNull(i)
                    m[k] = if (next != null && (next.first > indent || (next.first == indent && isDash(next.second)))) {
                        block(next.first)
                    } else null
                } else {
                    m[k] = scalar(v)
                }
            }
            return m
        }
    }

    private fun splitKey(t: String): Pair<String, String>? {
        if (t.startsWith("\"") || t.startsWith("'")) return null
        for (i in t.indices) {
            if (t[i] == ':' && (i == t.length - 1 || t[i + 1] == ' ')) {
                return t.substring(0, i).trim() to t.substring(i + 1).trim()
            }
        }
        return null
    }

    private fun scalar(s: String): String = when {
        s.startsWith("\"") -> {
            val sb = StringBuilder()
            var i = 1
            while (i < s.length && s[i] != '"') {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    i++
                    when (val e = s[i]) {
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        'r' -> sb.append('\r')
                        'u' -> if (i + 4 < s.length) {
                            sb.append(s.substring(i + 1, i + 5).toInt(16).toChar())
                            i += 4
                        }
                        else -> sb.append(e)
                    }
                } else sb.append(c)
                i++
            }
            if (i >= s.length) throw IllegalArgumentException("Unterminated quote near: $s")
            sb.toString()
        }
        s.startsWith("'") -> {
            val sb = StringBuilder()
            var i = 1
            while (i < s.length) {
                if (s[i] == '\'') {
                    if (i + 1 < s.length && s[i + 1] == '\'') { sb.append('\''); i += 2; continue }
                    break
                }
                sb.append(s[i])
                i++
            }
            if (i >= s.length) throw IllegalArgumentException("Unterminated quote near: $s")
            sb.toString()
        }
        else -> s
    }

    /** Remove a trailing " # comment", ignoring '#' inside quoted values. */
    private fun stripComment(s: String): String {
        var quote = ' '
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (quote != ' ') {
                if (quote == '"' && c == '\\') i++
                else if (c == quote) quote = ' '
            } else if (c == '"' || c == '\'') {
                val prev = s.substring(0, i).trimEnd().lastOrNull()
                if (prev == null || prev == ':' || prev == '-') quote = c
            } else if (c == '#' && (i == 0 || s[i - 1] == ' ')) {
                return s.substring(0, i)
            }
            i++
        }
        return s
    }
}
