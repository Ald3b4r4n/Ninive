package app.ninive.core.convert

import app.ninive.core.BookException
import app.ninive.core.DrmException
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream

/** Leitor do formato binário Amazon Ion, na medida do que o KFX usa. Símbolos viram "$123" ou o nome local. */
internal class Ion(private val d: ByteArray, private var p: Int, private val end: Int, private val symbols: (Int) -> String) {
    class Annotated(val names: List<String>, val value: Any?)

    fun readAll(): List<Any?> {
        val out = ArrayList<Any?>()
        while (p < end) {
            if (end - p >= 4 && u(p) == 0xE0 && u(p + 3) == 0xEA) { p += 4; continue }
            out += value()
        }
        return out
    }

    private fun u(i: Int) = d[i].toInt() and 255

    private fun varUInt(): Int {
        var v = 0
        while (true) {
            val b = u(p++)
            v = (v shl 7) or (b and 0x7F)
            if (b and 0x80 != 0) return v
        }
    }

    private fun magnitude(n: Int): Long {
        var v = 0L
        repeat(n) { v = (v shl 8) or u(p++).toLong() }
        return v
    }

    fun value(): Any? {
        val t = u(p++)
        val type = t shr 4
        val low = t and 15
        if (type == 15) throw BookException("KFX corrompido")
        if (low == 15) return null
        if (type == 1) return low == 1
        val len = if (low == 14 || (type == 13 && low == 1)) varUInt() else low
        val stop = p + len
        if (len < 0 || stop > end) throw BookException("KFX corrompido")
        val r: Any? = when (type) {
            2 -> magnitude(len)
            3 -> -magnitude(len)
            4 -> when (len) {
                8 -> java.lang.Double.longBitsToDouble(magnitude(8))
                4 -> java.lang.Float.intBitsToFloat(magnitude(4).toInt()).toDouble()
                else -> 0.0
            }
            5 -> decimal(stop)
            7 -> symbols(magnitude(len).toInt())
            8 -> String(d, p, len, Charsets.UTF_8)
            9, 10 -> d.copyOfRange(p, stop)
            11, 12 -> ArrayList<Any?>().also { while (p < stop) it += value() }
            13 -> LinkedHashMap<String, Any?>().also {
                while (p < stop) {
                    val k = symbols(varUInt())
                    it[k] = value()
                }
            }
            14 -> {
                val n = varUInt()
                val e = p + n
                val names = ArrayList<String>()
                while (p < e) names += symbols(varUInt())
                Annotated(names, value())
            }
            else -> null
        }
        p = stop
        return r
    }

    private fun decimal(stop: Int): Double {
        if (p >= stop) return 0.0
        var b = u(p++)
        val negative = b and 0x40 != 0
        var e = b and 0x3F
        while (b and 0x80 == 0) {
            b = u(p++)
            e = (e shl 7) or (b and 0x7F)
        }
        if (negative) e = -e
        var m = 0L
        var sign = 1
        var first = true
        while (p < stop) {
            var x = u(p++)
            if (first) {
                if (x and 0x80 != 0) { sign = -1; x = x and 0x7F }
                first = false
            }
            m = (m shl 8) or x.toLong()
        }
        return sign * m * Math.pow(10.0, e.toDouble())
    }
}

/** Kindle KFX sem proteção: texto, títulos, estilos básicos, imagens e links internos. */
internal class Kfx(file: File) {
    private val entities = HashMap<String, LinkedHashMap<String, Any?>>()
    private val media = HashMap<String, ByteArray>()

    init {
        val bytes = file.readBytes()
        if (bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (!e.isDirectory) z.readBytes().let { if (it.size > 18) container(it) }
                }
            }
        } else if (bytes.size > 18) {
            container(bytes)
        }
        if (entities.isEmpty()) throw BookException("KFX sem conteúdo legível")
    }

    private fun le(d: ByteArray, i: Int, n: Int): Long {
        var v = 0L
        for (k in n - 1 downTo 0) v = (v shl 8) or (d[i + k].toLong() and 255)
        return v
    }

    private fun container(d: ByteArray) {
        if (d[0] == 0xEA.toByte() && d[1] == 'D'.code.toByte()) throw DrmException()
        if (String(d, 0, 4, Charsets.ISO_8859_1) != "CONT") return
        val header = le(d, 6, 4).toInt()
        val infoAt = le(d, 10, 4).toInt()
        val infoLen = le(d, 14, 4).toInt()
        val plain = { i: Int -> "$" + i }
        val info = Ion(d, infoAt, infoAt + infoLen, plain).readAll().firstNotNullOfOrNull { map(it) } ?: return
        if ((int(info["$411"]) ?: 0) != 0) throw DrmException()
        val indexAt = int(info["$413"]) ?: return
        val indexLen = int(info["$414"]) ?: return
        val locals = ArrayList<String>()
        var base = 0
        val symAt = int(info["$415"])
        val symLen = int(info["$416"]) ?: 0
        if (symAt != null && symLen > 0) {
            // Tabela local: os símbolos próprios começam depois dos compartilhados (YJ_symbols).
            val t = Ion(d, symAt, symAt + symLen, plain).readAll().firstNotNullOfOrNull { map(it) }
            base = 10 + list(t?.get("$6")).sumOf { int(map(it)?.get("$8")) ?: 0 }
            list(t?.get("$7")).forEach { locals += it as? String ?: "" }
        }
        val names = { i: Int -> if (base > 0 && i >= base) locals.getOrNull(i - base) ?: ("$" + i) else "$" + i }
        for (o in indexAt until indexAt + indexLen step 24) {
            val id = names(le(d, o, 4).toInt())
            val type = "$" + le(d, o + 4, 4)
            val at = header + le(d, o + 8, 8).toInt()
            val len = le(d, o + 16, 8).toInt()
            if (at < 0 || len < 10 || at + len > d.size || String(d, at, 4, Charsets.ISO_8859_1) != "ENTY") continue
            val body = at + le(d, at + 6, 4).toInt()
            if (type == "$417" || type == "$418") {
                media[id] = d.copyOfRange(body, at + len)
            } else {
                val v = runCatching { Ion(d, body, at + len, names).readAll().firstOrNull() }.getOrNull()
                entities.getOrPut(type) { LinkedHashMap() }[id] = unwrap(v)
            }
        }
    }

    private fun unwrap(v: Any?): Any? = if (v is Ion.Annotated) unwrap(v.value) else v
    private fun map(v: Any?): Map<*, *>? = unwrap(v) as? Map<*, *>
    private fun list(v: Any?): List<*> = unwrap(v) as? List<*> ?: emptyList<Any?>()
    private fun str(v: Any?): String? = unwrap(v) as? String
    private fun int(v: Any?): Int? = (unwrap(v) as? Number)?.toInt()
    private fun entity(type: String, id: String?): Map<*, *>? = id?.let { map(entities[type]?.get(it)) }
    private fun all(type: String): Collection<Any?> = entities[type]?.values ?: emptyList()

    private val metadata: Map<String, String> by lazy {
        val out = HashMap<String, String>()
        for (e in all("$490")) for (c in list(map(e)?.get("$491"))) for (kv in list(map(c)?.get("$258"))) {
            val k = str(map(kv)?.get("$492")) ?: continue
            val v = str(map(kv)?.get("$307")) ?: continue
            out.merge(k, v) { a, b -> if (k == "author") "$a; $b" else a }
        }
        out
    }
    val title get() = metadata["title"].orEmpty()
    val author get() = metadata["author"].orEmpty()

    private fun resource(name: String?): ByteArray? {
        val r = entity("$164", name) ?: return null
        return media[str(r["$165"])] ?: media[name]
    }

    fun cover(): ByteArray? = (resource(metadata["cover_image"]) ?: entities["$164"]?.keys?.firstNotNullOfOrNull { resource(it) })
        ?.takeIf { HtmlBook.imageType(it) != null }

    fun convert(): HtmlBook {
        val out = HtmlBook(title, author)
        val order = (all("$538") + all("$258"))
            .flatMap { list(map(it)?.get("$169")) }
            .map { o -> list(map(o)?.get("$170")).mapNotNull(::str) }
            .firstOrNull { it.isNotEmpty() }
            ?: entities["$260"]?.keys?.toList().orEmpty()
        val positions = HashMap<Int, String>()
        val bodies = ArrayList<String>()
        for (section in order) {
            val sb = StringBuilder()
            list(entity("$260", section)?.get("$141")).forEach { node(it, sb, out, 0) }
            if (sb.isBlank()) continue
            val file = "c%04d.xhtml".format(bodies.size)
            Regex("id=\"k(\\d+)\"").findAll(sb).forEach { positions[it.groupValues[1].toInt()] = file }
            bodies += sb.toString()
        }
        val anchors = HashMap<String, String>()
        entities["$266"]?.forEach { (id, v) ->
            val m = map(v)
            str(m?.get("$186"))?.let { anchors[id] = it }
            int(map(m?.get("$183"))?.get("$155"))?.let { eid -> positions[eid]?.let { anchors[id] = "$it#k$eid" } }
        }
        for (b in bodies) out.chapter(Regex("href=\"kfx:([^\"]*)\"").replace(b) { m -> anchors[m.groupValues[1]]?.let { "href=\"${Xml.esc(it)}\"" } ?: "" })
        for (nav in all("$389")) for (g in if (unwrap(nav) is List<*>) list(nav) else listOf(nav)) {
            list(map(g)?.get("$392")).forEach { toc(it, out, positions) }
        }
        all("$391").forEach { toc(it, out, positions) }
        if (out.chapters.isEmpty()) throw BookException("KFX sem texto legível")
        return out
    }

    private fun toc(container: Any?, out: HtmlBook, positions: Map<Int, String>) {
        val c = map(container) ?: entity("$391", str(container)) ?: return
        if (str(c["$235"]) != "$212" || out.toc.isNotEmpty()) return
        fun walk(items: List<*>, depth: Int) {
            for (item in items) {
                val m = map(item) ?: entity("$393", str(item)) ?: continue
                val label = str(map(m["$241"])?.get("$244"))
                val eid = int(map(m["$246"])?.get("$155"))
                val file = eid?.let { positions[it] }
                if (label != null && file != null) out.toc += HtmlBook.TocEntry(label, "$file#k$eid", depth)
                walk(list(m["$247"]), depth + 1)
            }
        }
        walk(list(c["$247"]), 0)
    }

    private fun style(name: String?, own: Map<*, *>): String {
        val s = entity("$157", name)
        fun v(k: String) = unwrap(own[k]) ?: unwrap(s?.get(k))
        return buildString {
            if (v("$13") == "$361") append("font-weight:bold;")
            if (v("$12") == "$382" || v("$12") == "$381") append("font-style:italic;")
            when (v("$34")) {
                "$320" -> append("text-align:center;")
                "$61" -> append("text-align:right;")
                "$321" -> append("text-align:justify;")
            }
        }
    }

    private fun node(value: Any?, sb: StringBuilder, out: HtmlBook, depth: Int) {
        if (depth > 60) return
        val v = unwrap(value)
        if (v is String) {
            entity("$608", v)?.let { node(it, sb, out, depth + 1) }
            return
        }
        val n = v as? Map<*, *> ?: return
        val id = int(n["$155"])?.let { " id=\"k$it\"" }.orEmpty()
        val css = style(str(n["$157"]), n).let { if (it.isEmpty()) "" else " style=\"$it\"" }
        val type = str(n["$159"])
        val own = text(n)
        if (type == "$271") {
            val name = str(n["$175"])
            val path = resource(name)?.let { out.image("k$name", it) } ?: return
            sb.append("<p$id class=\"c\"><img src=\"$path\"/></p>")
            return
        }
        if (type == "$269" && own.isNotEmpty()) {
            val tag = int(n["$790"])?.coerceIn(1, 6)?.let { "h$it" } ?: "p"
            sb.append("<$tag$id$css>").append(inline(own, n)).append("</$tag>\n")
            return
        }
        val tag = when (type) {
            "$276" -> if (str(n["$100"]) == "$343") "ol" else "ul"
            "$277" -> "li"
            "$278" -> "table"
            "$279" -> "tr"
            else -> "div"
        }
        val inner = StringBuilder()
        if (own.isNotEmpty()) inner.append(inline(own, n))
        for (c in list(n["$146"])) {
            if (tag == "tr") inner.append("<td>")
            node(c, inner, out, depth + 1)
            if (tag == "tr") inner.append("</td>")
        }
        list(entity("$259", str(n["$176"]))?.get("$146")).forEach { node(it, inner, out, depth + 1) }
        if (inner.isNotEmpty()) sb.append("<$tag$id$css>").append(inner).append("</$tag>\n")
    }

    private fun text(n: Map<*, *>): String {
        val c = unwrap(n["$145"])
        if (c is String) return c
        val m = c as? Map<*, *> ?: return ""
        return str(list(entity("$145", str(m["name"] ?: m["$4"]))?.get("$146")).getOrNull(int(m["$403"]) ?: 0)).orEmpty()
    }

    private class Span(val a: Int, val b: Int, val open: String, val close: String)

    /** Aplica os trechos com estilo ou link. Os deslocamentos contam caracteres Unicode, não unidades UTF-16. */
    private fun inline(text: String, n: Map<*, *>): String {
        val total = text.codePointCount(0, text.length)
        val spans = list(n["$142"]).mapNotNull { e ->
            val m = map(e) ?: return@mapNotNull null
            val a = (int(m["$143"]) ?: return@mapNotNull null).coerceIn(0, total)
            val b = (a + (int(m["$144"]) ?: 0)).coerceIn(a, total)
            val css = style(str(m["$157"]), m)
            val link = str(m["$179"])
            when {
                a == b -> null
                link != null -> Span(a, b, "<a href=\"kfx:${Xml.esc(link)}\" style=\"$css\">", "</a>")
                css.isNotEmpty() -> Span(a, b, "<span style=\"$css\">", "</span>")
                else -> null
            }
        }
        if (spans.isEmpty()) return Xml.esc(text)
        // Corta em todos os limites e envolve cada pedaço: evita tags cruzadas.
        val cuts = (spans.flatMap { listOf(it.a, it.b) } + 0 + total).toSortedSet().toList()
        return buildString {
            for ((a, b) in cuts.zipWithNext()) {
                val on = spans.filter { it.a <= a && it.b >= b }.sortedByDescending { it.b - it.a }
                on.forEach { append(it.open) }
                append(Xml.esc(text.substring(text.offsetByCodePoints(0, a), text.offsetByCodePoints(0, b))))
                on.asReversed().forEach { append(it.close) }
            }
        }
    }
}
