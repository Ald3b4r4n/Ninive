package app.ninive.desktop

import androidx.compose.ui.geometry.Offset
import app.ninive.ui.EditTool
import app.ninive.ui.ViewMode
import java.io.File
import kotlin.math.abs
import kotlin.system.exitProcess

private const val COLS = 20
private const val ROWS = 28

/** PDF em que a cor de cada quadrado diz a coluna (verde), a linha (vermelho) e a página (azul). */
private fun grid(file: File, pages: Int) {
    val objs = mutableListOf("<</Type/Catalog/Pages 2 0 R>>", "<</Type/Pages/Count $pages/Kids[${(0 until pages).joinToString(" ") { "${4 + it * 2} 0 R" }}]>>", "<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>")
    for (p in 0 until pages) {
        val s = buildString {
            for (r in 0 until ROWS) for (c in 0 until COLS) {
                append("${r * 8 / 255f} ${c * 12 / 255f} ${p * 60 / 255f} rg ${c * 30} ${840 - (r + 1) * 30} 30 30 re f\n")
                append("1 g BT /F 7 Tf ${c * 30 + 2} ${840 - r * 30 - 8} Td (${p + 1}:$r,$c) Tj ET\n")
            }
        }
        objs += "<</Type/Page/Parent 2 0 R/MediaBox[0 0 600 840]/Contents ${5 + p * 2} 0 R/Resources<</Font<</F 3 0 R>>>>>>"
        objs += "<</Length ${s.length}>>stream\n$s\nendstream"
    }
    val out = StringBuilder("%PDF-1.4\n")
    val at = objs.mapIndexed { i, o -> out.length.also { out.append("${i + 1} 0 obj$o endobj\n") } }
    val x = out.length
    out.append("xref\n0 ${objs.size + 1}\n0000000000 65535 f \n")
    at.forEach { out.append("%010d 00000 n \n".format(it)) }
    out.append("trailer<</Size ${objs.size + 1}/Root 1 0 R>>\nstartxref\n$x\n%%EOF")
    file.writeText(out.toString(), Charsets.ISO_8859_1)
}

private var failures = 0
private fun check(name: String, ok: Boolean, detail: String) {
    println("${if (ok) "ok   " else "FALHA"} $name — $detail")
    if (!ok) failures++
}

/** Cada tamanho de tela e modo de leitura roda no seu processo, todos ao mesmo tempo. */
private fun all(out: File) {
    out.deleteRecursively()
    val java = File(System.getProperty("java.home"), "bin/java").path
    val runs = listOf("celular", "mouse").flatMap { k -> listOf("SCROLL", "SINGLE").map { k to it } }.map { (k, m) ->
        val dir = File(out, "$k-$m").apply { mkdirs() }
        val log = File(dir, "saida.txt")
        log to ProcessBuilder(
            java, "-Djava.library.path=" + System.getProperty("java.library.path"), "-Xmx1g", "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8",
            "-cp", System.getProperty("java.class.path"), "app.ninive.desktop.GesturesKt", dir.path, k, m,
        ).redirectErrorStream(true).redirectOutput(log).start()
    }
    val bad = runs.count { (log, p) -> val code = p.waitFor(); print(log.readText()); code != 0 }
    exitProcess(if (bad == 0) 0 else 1)
}

fun main(args: Array<String>) {
    if (args.size == 1) return all(File(args[0]))
    val out = File(args[0]).apply { deleteRecursively(); mkdirs() }
    val dir = File(out, "pdf").apply { mkdirs() }
    grid(File(dir, "Grade.pdf"), 4)
    var code = 0
    try {
        for (mobile in listOf(args[1] == "celular")) Stage(dir, if (mobile) 1080 else 1600, if (mobile) 2340 else 1000, scale = if (mobile) 2.75f else 1.25f, mobile = mobile).use { s ->
            val who = if (mobile) "celular" else "mouse"
            s.idle()
            s.open("Grade")
            val r = s.app.reader!!
            val mid = Offset(s.w / 2f, s.h / 2f)

            /** Coluna e linha (contando as páginas anteriores) a [up] do meio da tela: a cor mais comum em volta do ponto. */
            fun cell(up: Float = 0f): Pair<Int, Int> = s.look { img ->
                val y = (mid.y - up * s.h).toInt()
                val c = (-30..30 step 3).flatMap { i -> (-30..30 step 3).map { j -> img.getColor(mid.x.toInt() + i, y + j) } }
                    .filter { (it and 0xFF) < 195 }.groupingBy { it }.eachCount().maxBy { it.value }.key
                Math.round((c shr 8 and 0xFF) / 12f) to Math.round((c shr 16 and 0xFF) / 8f) + Math.round((c and 0xFF) / 60f) * ROWS
            }

            /** Cores espalhadas pelo miolo da tela, para saber se a página saiu do lugar. */
            fun sight(): List<Int> = s.look { img ->
                (0 until 40).flatMap { i -> (0 until 40).map { j -> img.getColor(s.w * (30 + i) / 100, s.h * (30 + j) / 100) } }
            }
            fun same(a: List<Int>, b: List<Int>): Int = 100 * a.indices.count { i ->
                listOf(0, 8, 16).all { k -> abs((a[i] shr k and 0xFF) - (b[i] shr k and 0xFF)) <= 3 }
            } / a.size

            fun move(dx: Float, dy: Float, hold: Boolean = false): Pair<Pair<Int, Int>, Pair<Int, Int>> {
                val a = cell()
                val d = Offset(dx * s.w, dy * s.h)
                s.drag(mid - d / 2f, mid + d / 2f, mobile, hold)
                s.idle()
                return a to cell()
            }
            for (mode in listOf(ViewMode.valueOf(args[2]))) {
                s.ui { r.changeMode(mode); r.goTo(1) }
                s.idle()
                val before = cell()
                s.ui { r.zoomBy(3f) }
                s.idle()
                val z = cell()
                check("$who $mode: o zoom fica no ponto", abs(z.first - before.first) <= 1 && abs(z.second - before.second) <= 1, "$before -> $z")
                for ((name, dx, dy) in listOf(Triple("diagonal", -0.4f, -0.4f), Triple("volta", 0.4f, 0.4f), Triple("lado", -0.5f, 0f), Triple("vertical", 0f, 0.3f))) {
                    val (a, b) = move(dx, dy)
                    val okX = if (dx == 0f) abs(b.first - a.first) <= 1 else (b.first - a.first) * dx < 0
                    val okY = if (dy == 0f) abs(b.second - a.second) <= 1 else (b.second - a.second) * dy < 0
                    check("$who $mode: arrastar $name", okX && okY, "$a -> $b")
                }
                s.shot(File(out, "$who-$mode.png"))
                // Até as quinas da página.
                repeat(6) { s.drag(mid - Offset(s.w * .3f, 0f), mid + Offset(s.w * .3f, 0f), mobile) }
                s.idle()
                val left = s.shotEdge(true)
                repeat(10) { s.drag(mid + Offset(s.w * .3f, 0f), mid - Offset(s.w * .3f, 0f), mobile) }
                s.idle()
                val right = s.shotEdge(false)
                check("$who $mode: alcança as duas bordas", left == 0 && right == COLS - 1, "colunas $left e $right")

                s.ui { r.toggleEditing() }
                s.idle()
                s.ui { r.choose(EditTool.TEXT) }
                val (a, b) = move(0.4f, 0.2f)
                check("$who $mode: arrastar com a caixa de texto", b.first < a.first && b.second < a.second && r.ask == null, "$a -> $b")
                s.ui { r.choose(EditTool.MOVE) }
                val (a1, b1) = move(-0.3f, -0.2f)
                check("$who $mode: arrastar no vazio com Mover", b1.first > a1.first && b1.second > a1.second, "$a1 -> $b1")
                val bar = r.topBar
                s.ui { r.choose(EditTool.PEN) }
                // A barra da caneta tem uma linha a mais (cores): espera a página assentar embaixo dela.
                s.idle()
                val bar1 = r.topBar
                val pan0 = r.pan to r.scrollX
                val a2 = sight()
                move(0.3f, 0.1f)
                val b2 = sight()
                check("$who $mode: caneta desenha e não move", same(a2, b2) >= 95 && r.modified, "${same(a2, b2)}% igual, alterado ${r.modified}, barra $bar -> $bar1 -> ${r.topBar}, posição $pan0 -> ${r.pan to r.scrollX}")
                s.shot(File(out, "$who-$mode-caneta.png"))
                s.ui { r.undo(false) }
                s.idle()
                s.ui { r.choose(EditTool.READ); r.toggleEditing() }
                s.idle()
                if (mobile) {
                    val (z0, c0) = r.zoom to cell()
                    s.pinch(mid, 300f, 450f, Offset.Zero)
                    s.idle()
                    val c1 = cell()
                    check("$who $mode: pinça amplia no ponto", abs(r.zoom / z0 - 1.5f) < 0.1f && abs(c1.first - c0.first) <= 1 && abs(c1.second - c0.second) <= 1, "zoom $z0 -> ${r.zoom}, $c0 -> $c1")
                    s.pinch(mid, 400f, 400f, Offset(s.w * 0.3f, s.h * 0.2f))
                    s.idle()
                    val c2 = cell()
                    check("$who $mode: dois dedos movem", c2.first < c1.first && c2.second < c1.second, "$c1 -> $c2")
                }
                val a3 = sight()
                val from = mid - Offset(s.w * 0.15f, s.h * 0.1f)
                s.drag(from, mid + Offset(s.w * 0.15f, s.h * 0.1f), mobile, hold = true)
                s.idle()
                val text = r.selection?.second?.text.orEmpty()
                s.ui { r.selection = null }
                s.idle()
                val b3 = sight()
                check("$who $mode: segurar e arrastar seleciona texto", text.isNotBlank() && same(a3, b3) >= 95, "${text.length} letras, ${same(a3, b3)}% igual")
                s.ui { r.zoomBy(1f / r.zoom) }
                s.idle()
                check("$who $mode: volta ao tamanho normal", abs(r.zoom - 1f) < 0.01f, "zoom ${r.zoom}")
            }
            if (args[2] == "SCROLL") s.ui { r.changeMode(ViewMode.SCROLL); r.goTo(0) }
            s.idle()
            val a = cell()
            if (mobile && args[2] == "SCROLL") { move(0f, -0.3f); check("$who sem zoom: rolar continua funcionando", cell().second > a.second, "$a -> ${cell()}") }
            s.ui { s.app.closeReader() }
        }
    } catch (e: Throwable) {
        e.printStackTrace()
        code = 1
    }
    println(if (failures == 0 && code == 0) "GESTOS: tudo certo" else "GESTOS: $failures falha(s)")
    exitProcess(if (failures > 0) 1 else code)
}

/** Coluna que aparece junto à borda esquerda ou direita da página, no meio da altura. */
private fun Stage.shotEdge(left: Boolean): Int = look { img ->
    val xs = if (left) 0 until w else (0 until w).reversed()
    // O fundo da mesa é claro (azul alto); os quadrados das páginas 1 a 4 têm azul até 180.
    val x = xs.first { (img.getColor(it, h / 2) and 0xFF) < 195 } + if (left) 6 else -6
    Math.round((img.getColor(x, h / 2) shr 8 and 0xFF) / 12f)
}
