package app.ninive.core

/** Nome de exibição, série e número extraídos do nome do arquivo. */
data class ParsedName(val title: String, val series: String, val number: Double?, val volume: Int?, val year: Int?)

object Names {
    private val extension = Regex("""\.(fb2\.zip|[A-Za-z0-9-]{1,8})$""")
    private val brackets = Regex("""\[[^\]]*\]|\{[^}]*\}""")
    private val parens = Regex("""\(([^)]*)\)""")
    private val year = Regex("""\b(19[2-9]\d|20\d\d)\b""")
    private val volume = Regex("""(?iu)(?:^|[\s_\-,.(])(?:volume|vol|v|tomo|livro|book|tome)\.?\s*(\d{1,3})(?=$|[\s_\-,.)])""")
    private const val NUM = """(\d{1,4}(?:[.,]\d{1,2})?)"""
    private val issueMarks = listOf(
        Regex("""#\s*$NUM"""),
        Regex("""(?iu)(?:^|[\s_\-,.(])(?:n[º°o]\.?|num(?:ero)?\.?|número|issue|edição|edicao|ed\.?|cap(?:[íi]tulo)?\.?|chapter|ch\.?|c|ep\.?|epis[óo]dio|parte|part|pt\.?)\s*$NUM(?=$|[\s_\-,.)])"""),
    )

    /** "01 de 12", "1 of 6". */
    private val ofTotal = Regex("""(?iu)\b(\d{1,3})\s*(?:de|of)\s*(\d{1,3})\b""")
    private val trailing = Regex("""(?:^|[\s_\-])$NUM\s*$""")
    private val beforeDash = Regex("""^(.*\D)\s+$NUM\s*-\s+(.+)$""")
    private val leading = Regex("""^$NUM\s*[-.)]\s+(.+)$""")

    fun parse(fileName: String, comic: Boolean): ParsedName {
        val base = fileName.substringAfterLast('/').substringAfterLast('\\').replace(extension, "")
        var s = base.replace('_', ' ').replace("%20", " ")
        if (' ' !in s.trim()) s = s.replace('.', ' ').replace(Regex("(?<=\\p{L})-(?=\\d)"), " ")
        var foundYear: Int? = null
        s = brackets.replace(s, " ")
        s = parens.replace(s) { m ->
            val inner = m.groupValues[1]
            year.find(inner)?.let { foundYear = foundYear ?: it.value.toInt() }
            // "(1 de 6)" e "(#3)" trazem o número; o resto (tradutor, formato) é ruído.
            if (ofTotal.containsMatchIn(inner) || inner.startsWith("#")) " $inner " else " "
        }
        s = squeeze(s)

        var number: Double? = null
        var vol: Int? = null
        var series = s
        var subtitle = ""

        fun cut(range: IntRange) {
            series = s.substring(0, range.first)
            subtitle = s.substring(range.last + 1)
        }

        val mark = issueMarks.firstNotNullOfOrNull { it.find(s) }
        val total = ofTotal.find(s)
        when {
            mark != null -> { number = num(mark.groupValues[1]); cut(mark.range) }
            total != null && comic -> { number = num(total.groupValues[1]); cut(total.range) }
        }
        volume.find(series)?.let { m ->
            vol = m.groupValues[1].toIntOrNull()
            // Só "Vol. 3", sem outro número: é o próprio número da edição.
            val after = s.substring(minOf(s.length, m.range.last + 1))
            val issue = Regex("""^[\s\-]*$NUM\s*$""").find(after)
            if (number == null && comic && issue != null) {
                number = num(issue.groupValues[1])
                series = s.substring(0, m.range.first)
            } else if (number == null) {
                number = vol?.toDouble()
                vol = null
                cut(m.range)
            } else {
                series = series.removeRange(m.range)
            }
        }
        if (number == null && comic) {
            val t = trailing.find(s)
            val d = beforeDash.find(s)
            val l = leading.find(s)
            when {
                t != null && !looksLikeYear(t.groupValues[1]) && t.range.first > 0 -> { number = num(t.groupValues[1]); cut(t.range) }
                d != null && !looksLikeYear(d.groupValues[2]) -> {
                    number = num(d.groupValues[2])
                    series = d.groupValues[1]
                    subtitle = d.groupValues[3]
                }
                l != null && !looksLikeYear(l.groupValues[1]) -> { number = num(l.groupValues[1]); series = l.groupValues[2] }
            }
        }
        if (foundYear == null) year.findAll(s).lastOrNull()?.let { foundYear = it.value.toInt() }
        if (number != null) series = series.replace(Regex("""\s(19[2-9]\d|20\d\d)\s*$"""), "")
        series = tidy(series)
        subtitle = tidy(subtitle)
        val name = when {
            number == null -> tidy(s)
            subtitle.isNotBlank() && series.isNotBlank() -> subtitle
            series.isNotBlank() -> "$series #${label(number)}"
            else -> tidy(base)
        }
        if (series.isBlank()) number = null
        return ParsedName(name.ifBlank { base }, if (number != null) series else "", number, vol, foundYear)
    }

    /** 12.0 -> "12"; 1.5 -> "1,5". */
    fun label(n: Double?): String = when {
        n == null -> ""
        n == Math.floor(n) -> n.toLong().toString()
        else -> n.toString().replace('.', ',')
    }

    /** Chave de agrupamento: ignora acentos, caixa, pontuação e artigo inicial. */
    fun seriesKey(name: String): String {
        val plain = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        return plain.lowercase().replace('&', 'e').replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
            .replace(Regex("^(o|a|os|as|the)\\s+(?=\\S)"), "").replace(" ", "")
    }

    private fun num(s: String) = s.replace(',', '.').toDoubleOrNull()
    private fun looksLikeYear(s: String) = s.length == 4 && s.toIntOrNull()?.let { it in 1920..2099 } == true
    private fun squeeze(s: String) = s.replace(Regex("\\s+"), " ").trim()
    private fun tidy(s: String) = squeeze(s).trim(' ', '-', '–', '—', ',', '.', ':', ';', '#', '(').trim()

    /** Ordem natural: "pag2" vem antes de "pag10". */
    val natural: Comparator<String> = Comparator { a, b ->
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                var ea = i
                while (ea < a.length && a[ea].isDigit()) ea++
                var eb = j
                while (eb < b.length && b[eb].isDigit()) eb++
                val na = a.substring(i, ea).trimStart('0')
                val nb = b.substring(j, eb).trimStart('0')
                val c = if (na.length != nb.length) na.length - nb.length else na.compareTo(nb)
                if (c != 0) return@Comparator c
                i = ea
                j = eb
            } else {
                val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (c != 0) return@Comparator c
                i++
                j++
            }
        }
        (a.length - i) - (b.length - j)
    }
}
