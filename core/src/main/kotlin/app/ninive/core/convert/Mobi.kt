package app.ninive.core.convert

import app.ninive.core.BookException
import app.ninive.core.DrmException
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset

/** Kindle MOBI, PRC, AZW e AZW3 (KF8), sem proteção. */
internal class Mobi(private val data: ByteArray) {
    constructor(file: File) : this(file.readBytes())

    private fun u16(d: ByteArray, i: Int) = (d[i].toInt() and 255 shl 8) or (d[i + 1].toInt() and 255)
    private fun u32(d: ByteArray, i: Int) = (u16(d, i) shl 16) or u16(d, i + 2)
    private fun latin(d: ByteArray, at: Int, n: Int) = if (at >= 0 && at + n <= d.size) String(d, at, n, Charsets.ISO_8859_1) else ""

    private val count: Int = u16(data, 76)
    private val offsets: IntArray

    init {
        if (count == 0) throw BookException("Arquivo Kindle vazio")
        offsets = IntArray(count + 1) { if (it < count) u32(data, 78 + it * 8) else data.size }
    }

    private fun record(i: Int): ByteArray {
        if (i !in 0 until count) return ByteArray(0)
        val a = offsets[i].coerceIn(0, data.size)
        return data.copyOfRange(a, offsets[i + 1].coerceIn(a, data.size))
    }

    private inner class Header(val start: Int) {
        val r = record(start)
        private val hasMobi = latin(r, 16, 4) == "MOBI"
        val length = if (hasMobi) u32(r, 20) else 0
        private fun field(at: Int) = if (hasMobi && at + 4 <= minOf(r.size, 16 + length)) u32(r, at) else -1
        val compression = u16(r, 0)
        val textRecords = u16(r, 8)
        val encryption = u16(r, 12)
        val charset: Charset = if (field(28) == 65001) Charsets.UTF_8 else runCatching { Charset.forName("windows-1252") }.getOrDefault(Charsets.ISO_8859_1)
        val version = field(36)
        val firstResource = field(108)
        val huff = field(112)
        val huffCount = field(116)
        val flags = if (hasMobi && length >= 228 && r.size >= 244) u16(r, 242) else 0
        val ncx = field(244)
        val fragments = field(248)
        val skeletons = field(252)
        val fdst = field(192)
        val exth: Map<Int, ByteArray> by lazy {
            val out = HashMap<Int, ByteArray>()
            val at = 16 + length
            if (hasMobi && field(128) and 0x40 != 0 && latin(r, at, 4) == "EXTH") {
                var p = at + 12
                for (i in 0 until u32(r, at + 8)) {
                    if (p + 8 > r.size) break
                    val type = u32(r, p)
                    val len = u32(r, p + 4)
                    if (len < 8 || p + len > r.size) break
                    val v = r.copyOfRange(p + 8, p + len)
                    val old = out[type]
                    out[type] = if (type == 100 && old != null) old + "; ".toByteArray() + v else v
                    p += len
                }
            }
            out
        }
        val name: String by lazy {
            val a = field(84)
            val n = field(88)
            exth[503]?.let { String(it, charset) }
                ?: if (a > 0 && n in 1..4096 && a + n <= r.size) String(r, a, n, charset) else latin(data, 0, 32).substringBefore('\u0000').replace('_', ' ')
        }
        fun number(type: Int) = exth[type]?.takeIf { it.size >= 4 }?.let { u32(it, 0) }
    }

    private val main = Header(0)

    /** Arquivos mistos trazem o MOBI antigo e, depois desta posição, a versão KF8. */
    private val boundary = main.number(121)?.takeIf { it in 1 until count && main.version != 8 } ?: -1
    private val book = (if (boundary > 0) runCatching { Header(boundary) }.getOrNull()?.takeIf { it.version == 8 } else null) ?: main

    val title get() = main.name.trim()
    val author get() = main.exth[100]?.let { String(it, main.charset).trim() }.orEmpty()

    private val resources: List<ByteArray> by lazy {
        val out = ArrayList<ByteArray>()
        val first = main.firstResource
        if (first > 0) for (i in first until (if (boundary > 0) boundary - 1 else count)) out += record(i)
        out
    }

    fun cover(): ByteArray? {
        val i = main.number(201) ?: book.number(201) ?: -1
        return resources.getOrNull(i)?.takeIf { HtmlBook.imageType(it) != null }
            ?: resources.firstOrNull { it.size > 8000 && HtmlBook.imageType(it) != null }
    }

    // ---- Texto

    /** Remove os bytes extras que alguns registros carregam no fim. */
    private fun trim(d: ByteArray, flags: Int): ByteArray {
        var end = d.size
        var f = flags shr 1
        while (f != 0) {
            if (f and 1 != 0) {
                var n = 0
                for (i in maxOf(0, end - 4) until end) {
                    val v = d[i].toInt() and 255
                    if (v and 0x80 != 0) n = 0
                    n = (n shl 7) or (v and 0x7F)
                }
                end -= n
                if (end <= 0) return ByteArray(0)
            }
            f = f shr 1
        }
        if (flags and 1 != 0) end -= (d[end - 1].toInt() and 3) + 1
        return if (end <= 0) ByteArray(0) else d.copyOf(end)
    }

    private fun rawText(h: Header): ByteArray {
        if (h.encryption != 0) throw DrmException()
        val huff = if (h.compression == 17480) HuffCdic(record(h.start + h.huff), (1 until h.huffCount).map { record(h.start + h.huff + it) }) else null
        val out = ByteArrayOutputStream()
        for (i in 1..h.textRecords) {
            val d = trim(record(h.start + i), h.flags)
            when (h.compression) {
                1 -> out.write(d)
                2 -> palmDoc(d, out)
                17480 -> out.write(huff!!.unpack(d))
                else -> throw BookException("Compressão desconhecida neste arquivo Kindle")
            }
        }
        return out.toByteArray()
    }

    private fun palmDoc(d: ByteArray, sink: ByteArrayOutputStream) {
        var o = ByteArray(8192)
        var n = 0
        fun put(b: Int) {
            if (n == o.size) o = o.copyOf(n * 2)
            o[n++] = b.toByte()
        }
        var i = 0
        while (i < d.size) {
            val c = d[i++].toInt() and 255
            when {
                c in 1..8 -> repeat(c) { if (i < d.size) put(d[i++].toInt()) }
                c < 0x80 -> put(c)
                c >= 0xC0 -> { put(32); put(c xor 0x80) }
                i < d.size -> {
                    val pair = (c shl 8) or (d[i++].toInt() and 255)
                    val back = pair shr 3 and 0x7FF
                    if (back in 1..n) repeat((pair and 7) + 3) { put(o[n - back].toInt()) }
                }
            }
        }
        sink.write(o, 0, n)
    }

    /** Dicionário HUFF/CDIC, usado nos MOBI de "alta compressão". */
    private inner class HuffCdic(huff: ByteArray, cdics: List<ByteArray>) {
        private val len1 = IntArray(256)
        private val term1 = BooleanArray(256)
        private val max1 = LongArray(256)
        private val min2 = LongArray(33)
        private val max2 = LongArray(33)
        private val slices = ArrayList<ByteArray?>()
        private val done = ArrayList<Boolean>()

        private fun l32(d: ByteArray, i: Int) = u32(d, i).toLong() and 0xFFFFFFFFL

        init {
            if (latin(huff, 0, 4) != "HUFF") throw BookException("Dicionário do arquivo Kindle corrompido")
            val off1 = u32(huff, 8)
            val off2 = u32(huff, 12)
            for (i in 0 until 256) {
                val v = l32(huff, off1 + i * 4)
                len1[i] = (v and 0x1F).toInt()
                term1[i] = v and 0x80 != 0L
                max1[i] = (((v shr 8) + 1) shl (32 - len1[i])) - 1
            }
            for (l in 1..32) {
                min2[l] = l32(huff, off2 + (l - 1) * 8) shl (32 - l)
                max2[l] = ((l32(huff, off2 + (l - 1) * 8 + 4) + 1) shl (32 - l)) - 1
            }
            for (c in cdics) {
                val total = u32(c, 8)
                val bits = u32(c, 12)
                for (k in 0 until minOf(1 shl bits, total - slices.size)) {
                    val off = u16(c, 16 + k * 2)
                    val b = u16(c, 16 + off)
                    slices += c.copyOfRange(18 + off, 18 + off + (b and 0x7FFF))
                    done += (b and 0x8000 != 0)
                }
            }
        }

        fun unpack(src: ByteArray, depth: Int = 0): ByteArray {
            if (depth > 32) throw BookException("Dicionário do arquivo Kindle corrompido")
            val d = src.copyOf(src.size + 8)
            fun word(p: Int) = if (p + 4 <= d.size) l32(d, p) else 0L
            var left = src.size * 8
            var pos = 0
            var hi = word(0)
            var lo = word(4)
            var n = 32
            val out = ByteArrayOutputStream()
            while (true) {
                if (n <= 0) {
                    pos += 4
                    hi = lo
                    lo = word(pos + 4)
                    n += 32
                }
                val code = if (n == 32) hi else ((hi shl (32 - n)) or (lo ushr n)) and 0xFFFFFFFFL
                val t = (code ushr 24).toInt()
                var l = len1[t]
                var max = max1[t]
                if (l == 0) break
                if (!term1[t]) {
                    while (l < 32 && code < min2[l]) l++
                    max = max2[l]
                }
                n -= l
                left -= l
                if (left < 0) break
                val r = ((max - code) ushr (32 - l)).toInt()
                val s = slices.getOrNull(r) ?: break
                if (!done[r]) {
                    slices[r] = null
                    slices[r] = unpack(s, depth + 1)
                    done[r] = true
                }
                out.write(slices[r]!!)
            }
            return out.toByteArray()
        }
    }

    // ---- Índices (INDX)

    private class Entry(val name: ByteArray, val tags: Map<Int, List<Int>>)

    private val nothing = emptyList<Entry>() to emptyMap<Int, String>()

    private fun index(h: Header, at: Int): Pair<List<Entry>, Map<Int, String>> {
        if (at <= 0 || h.start + at >= count) return nothing
        val head = record(h.start + at)
        if (latin(head, 0, 4) != "INDX" || head.size < 56) return nothing
        val records = u32(head, 24)
        val cncx = u32(head, 52)
        val tagx = u32(head, 4)
        if (latin(head, tagx, 4) != "TAGX") return nothing
        val first = u32(head, tagx + 4)
        val controls = u32(head, tagx + 8)
        val table = (12 until first step 4).map { o -> IntArray(4) { head[tagx + o + it].toInt() and 255 } }
        val entries = ArrayList<Entry>()
        for (i in 1..records) {
            val d = record(h.start + at + i)
            if (d.size < 28) continue
            val idxt = u32(d, 20)
            val n = u32(d, 24)
            val starts = (0 until n).map { u16(d, idxt + 4 + it * 2) } + idxt
            for (k in 0 until n) {
                val s = starts[k]
                val len = d[s].toInt() and 255
                entries += Entry(d.copyOfRange(s + 1, s + 1 + len), tags(d, s + 1 + len, starts[k + 1], controls, table))
            }
        }
        val strings = HashMap<Int, String>()
        for (i in 0 until cncx) {
            val d = record(h.start + at + records + 1 + i)
            var p = 0
            while (p < d.size && d[p].toInt() != 0) {
                val key = i * 0x10000 + p
                val (v, used) = varint(d, p)
                p += used
                if (p + v > d.size) break
                strings[key] = String(d, p, v, h.charset)
                p += v
            }
        }
        return entries to strings
    }

    private fun varint(d: ByteArray, at: Int): Pair<Int, Int> {
        var v = 0
        var n = 0
        while (at + n < d.size) {
            val b = d[at + n].toInt() and 255
            n++
            v = (v shl 7) or (b and 0x7F)
            if (b and 0x80 != 0) break
        }
        return v to n
    }

    private class Pending(val tag: Int, val values: Int, val bytes: Int, val per: Int)

    private fun tags(d: ByteArray, start: Int, end: Int, controls: Int, table: List<IntArray>): Map<Int, List<Int>> {
        val pending = ArrayList<Pending>()
        var c = 0
        var p = start + controls
        for ((tag, per, mask, endFlag) in table) {
            if (endFlag == 1) { c++; continue }
            if (start + c >= d.size) break
            val v = d[start + c].toInt() and mask
            if (v == 0) continue
            if (v == mask && Integer.bitCount(mask) > 1) {
                val (bytes, used) = varint(d, p)
                p += used
                pending += Pending(tag, -1, bytes, per)
            } else {
                pending += Pending(tag, v shr Integer.numberOfTrailingZeros(mask), 0, per)
            }
        }
        val out = HashMap<Int, List<Int>>()
        for (q in pending) {
            val values = ArrayList<Int>()
            val stop = if (q.values < 0) minOf(end, p + q.bytes) else end
            val most = if (q.values < 0) Int.MAX_VALUE else q.values * q.per
            while (values.size < most && p < stop) {
                val (v, used) = varint(d, p)
                p += used
                values += v
            }
            out[q.tag] = values
        }
        return out
    }

    // ---- Montagem

    sealed interface Result {
        class Book(val book: HtmlBook) : Result
        class Pdf(val data: ByteArray) : Result
    }

    fun convert(): Result {
        val raw = rawText(book)
        replica(raw)?.let { return Result.Pdf(it) }
        val out = HtmlBook(title, author)
        val images = HashMap<Int, String>()
        resources.forEachIndexed { i, d -> out.image("r%05d".format(i + 1), d)?.let { images[i + 1] = it } }
        if (book.version == 8) kf8(raw, out, images) else mobi6(raw, out, images)
        if (out.chapters.isEmpty()) throw BookException("Este arquivo Kindle não tem texto")
        return Result.Book(out)
    }

    /** AZW4 ("print replica") é um PDF dentro do contêiner do Kindle. */
    private fun replica(raw: ByteArray): ByteArray? {
        if (latin(raw, 0, 4) != "%MOP") return null
        val s = String(raw, Charsets.ISO_8859_1)
        val a = s.indexOf("%PDF-")
        val b = s.lastIndexOf("%%EOF")
        return if (a >= 0 && b > a) raw.copyOfRange(a, b + 5) else throw BookException("Réplica impressa sem PDF")
    }

    /** Insere âncoras em posições de bytes, sempre fora de tags. */
    private fun anchored(raw: ByteArray, from: Int, to: Int, marks: List<Pair<Int, String>>): String {
        val lt = '<'.code.toByte()
        val gt = '>'.code.toByte()
        val sb = StringBuilder()
        var last = from
        for ((pos, id) in marks.sortedBy { it.first }) {
            var p = pos.coerceIn(last, to)
            // Dentro de uma tag: volta até o "<".
            var q = p - 1
            while (q >= last && raw[q] != lt && raw[q] != gt) q--
            if (q >= last && raw[q] == lt) p = q
            sb.append(String(raw, last, p - last, book.charset)).append("<a id=\"$id\"></a>")
            last = p
        }
        return sb.append(String(raw, last, to - last, book.charset)).toString()
    }

    private fun mobi6(raw: ByteArray, out: HtmlBook, images: Map<Int, String>) {
        val probe = String(raw, Charsets.ISO_8859_1)
        val targets = Regex("""filepos=["']?(\d+)""").findAll(probe).mapNotNull { it.groupValues[1].toIntOrNull() }.filter { it < raw.size }.toSortedSet()
        val (entries, strings) = index(book, book.ncx)
        val nav = entries.mapNotNull { e ->
            val pos = e.tags[1]?.firstOrNull() ?: return@mapNotNull null
            val label = e.tags[3]?.firstOrNull()?.let { strings[it] } ?: return@mapNotNull null
            Triple(pos, label, e.tags[4]?.firstOrNull() ?: 0)
        }.filter { it.first in raw.indices }
        nav.forEach { targets += it.first }

        val cuts = arrayListOf(0)
        Regex("(?iu)<mbp:pagebreak").findAll(probe).forEach { m -> if (m.range.first - cuts.last() > 200) cuts += m.range.first }
        cuts += raw.size
        val files = (0 until cuts.size - 1).map { "c%04d.xhtml".format(it) }
        fun fileOf(pos: Int) = files[cuts.binarySearch(pos).let { if (it >= 0) it else -it - 2 }.coerceIn(0, files.size - 1)]

        for (i in files.indices) {
            var h = anchored(raw, cuts[i], cuts[i + 1], targets.subSet(cuts[i], cuts[i + 1]).map { it to "p$it" })
            h = h.replace(Regex("(?iu)</?mbp:[^>]*>"), "").replace(Regex("(?is)<head\\b.*?</head>"), "").replace(Regex("(?iu)</?(html|body|guide|reference)\\b[^>]*>"), "")
            h = Regex("""(?iu)filepos=["']?(\d+)["']?""").replace(h) { m ->
                val p = m.groupValues[1].toIntOrNull() ?: 0
                "href=\"${fileOf(p)}#p$p\""
            }
            h = Regex("""(?iu)<img\b[^>]*?recindex=["']?(\d+)["']?[^>]*>""").replace(h) { m ->
                images[m.groupValues[1].toInt()]?.let { "<img src=\"$it\"/>" }.orEmpty()
            }
            h = Regex("""(?iu)<(p|div|blockquote)\b([^>]*)>""").replace(h) { m ->
                val a = m.groupValues[2]
                fun v(n: String) = Regex("(?iu)\\b$n=[\"']?(-?[\\d.]+(?:em|pt|px|%)?)").find(a)?.groupValues?.get(1)?.let { if (it.last().isDigit()) "${it}px" else it }
                val style = buildString {
                    v("height")?.let { append("margin-top:$it;") }
                    v("width")?.let { append("text-indent:$it;") }
                    Regex("(?iu)\\balign=[\"']?(\\w+)").find(a)?.let { append("text-align:${it.groupValues[1].lowercase()};") }
                }
                "<${m.groupValues[1]} style=\"margin-bottom:0;$style\">"
            }
            if ("<img" in h || h.replace(Regex("<[^>]*>"), "").isNotBlank()) out.chapter(h, files[i])
        }
        val present = out.chapters.map { it.file }.toSet()
        nav.forEach { (pos, label, depth) ->
            val f = fileOf(pos)
            if (f in present) out.toc += HtmlBook.TocEntry(label, "$f#p$pos", depth)
        }
    }

    private class Part(val file: String, val start: Int, val bytes: ByteArray) {
        val marks = LinkedHashMap<String, Int>()
    }

    private class Fragment(val insert: Int, val length: Int)

    private fun kf8(raw: ByteArray, out: HtmlBook, images: Map<Int, String>) {
        val flows = ArrayList<ByteArray>()
        if (book.fdst > 0) {
            val d = record(book.start + book.fdst)
            if (latin(d, 0, 4) == "FDST") {
                for (i in 0 until u32(d, 8)) {
                    val a = u32(d, 12 + i * 8).coerceIn(0, raw.size)
                    flows += raw.copyOfRange(a, u32(d, 16 + i * 8).coerceIn(a, raw.size))
                }
            }
        }
        if (flows.isEmpty()) flows += raw
        val text = flows[0]
        val (skeletons, _) = index(book, book.skeletons)
        val (fragments, _) = index(book, book.fragments)
        val frags = fragments.map { e -> Fragment(String(e.name, Charsets.ISO_8859_1).trim().toIntOrNull() ?: 0, e.tags[6]?.getOrNull(1) ?: 0) }
        val parts = ArrayList<Part>()
        var next = 0
        for ((i, s) in skeletons.withIndex()) {
            val n = s.tags[1]?.firstOrNull() ?: 0
            val (pos, len) = s.tags[6]?.takeIf { it.size >= 2 } ?: continue
            var base = pos + len
            if (base > text.size) break
            var part = text.copyOfRange(pos, base)
            for (k in 0 until n) {
                val f = frags.getOrNull(next++) ?: break
                val end = minOf(text.size, base + f.length)
                val at = (f.insert - pos).coerceIn(0, part.size)
                part = part.copyOf(at) + text.copyOfRange(base, end) + part.copyOfRange(at, part.size)
                base = end
            }
            parts += Part("part%04d.xhtml".format(i), pos, part)
        }
        if (parts.isEmpty()) parts += Part("part0000.xhtml", 0, text)

        fun base32(s: String) = s.toIntOrNull(32) ?: -1
        fun link(fid: Int, off: Int): String? {
            val f = frags.getOrNull(fid) ?: return null
            val pos = f.insert + off
            val part = parts.lastOrNull { it.start <= pos } ?: return null
            val id = "nv_${fid}_$off"
            part.marks[id] = pos - part.start
            return "${part.file}#$id"
        }
        val posLink = Regex("""kindle:pos:fid:([0-9A-V]+):off:([0-9A-V]+)""")
        val hrefs = HashMap<String, String>()
        for (p in parts) {
            for (m in posLink.findAll(String(p.bytes, Charsets.ISO_8859_1))) {
                hrefs.getOrPut(m.value) { link(base32(m.groupValues[1]), base32(m.groupValues[2])) ?: p.file }
            }
        }
        val (entries, strings) = index(book, book.ncx)
        for (e in entries) {
            val label = e.tags[3]?.firstOrNull()?.let { strings[it] } ?: continue
            val at = e.tags[6]?.takeIf { it.size >= 2 } ?: continue
            link(at[0], at[1])?.let { out.toc += HtmlBook.TocEntry(label, it, e.tags[4]?.firstOrNull() ?: 0) }
        }

        fun refs(s: String): String {
            val r = Regex("""kindle:embed:([0-9A-V]+)(\?mime=[^"')\s]*)?""").replace(s) { m -> images[base32(m.groupValues[1])] ?: "" }
            return Regex("""kindle:flow:([0-9A-V]+)(\?mime=([^"')\s]*))?""").replace(r) { m ->
                val i = base32(m.groupValues[1])
                if ("svg" in m.groupValues[3]) "flow$i.svg" else "flow$i.css"
            }
        }
        flows.forEachIndexed { i, f ->
            if (i > 0) {
                val s = refs(String(f, book.charset))
                out.files[if (s.trimStart().startsWith("<")) "flow$i.svg" else "flow$i.css"] = s.toByteArray()
            }
        }
        for (p in parts) {
            val h = anchored(p.bytes, 0, p.bytes.size, p.marks.map { it.value to it.key })
            out.chapter(refs(posLink.replace(h) { m -> hrefs[m.value] ?: "" }), p.file)
        }
    }
}
