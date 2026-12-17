package app.ninive.core

import kotlin.test.Test
import kotlin.test.assertEquals

class NamesTest {
    private fun check(file: String, series: String, number: Double?, title: String? = null) {
        val p = Names.parse(file, comic = true)
        assertEquals(series, p.series, file)
        assertEquals(number, p.number, file)
        if (title != null) assertEquals(title, p.title, file)
    }

    @Test fun seriesAndNumbers() {
        check("Homem-Aranha #12 (2019).cbz", "Homem-Aranha", 12.0, "Homem-Aranha #12")
        check("O Espetacular Homem-Aranha 003 (2015) (Digital) (Tradutor).cbr", "O Espetacular Homem-Aranha", 3.0)
        check("Homem-Aranha - Edição 7 - A Última Caçada.cbz", "Homem-Aranha", 7.0, "A Última Caçada")
        check("Batman_v2_015.cbz", "Batman", 15.0)
        check("[MultiversoHQ.com]Guerras_Secretas_01[2015].cbz", "Guerras Secretas", 1.0)
        check("Turma da Mônica n° 45.cbr", "Turma da Mônica", 45.0)
        check("One.Piece.c1050.cbz", "One Piece", 1050.0)
        check("Naruto Vol. 03.cbz", "Naruto", 3.0)
        check("Sandman 04 - Estação das Brumas.cbz", "Sandman", 4.0, "Estação das Brumas")
        check("Watchmen 01 de 12.cbr", "Watchmen", 1.0)
        check("X-Men (1991) #1.5.cbz", "X-Men", 1.5, "X-Men #1,5")
        check("01 - Capitão Zênite.cbz", "Capitão Zênite", 1.0)
        check("kumo_v01.cbt", "kumo", 1.0)
        check("Asterix o Gaulês.cbz", "", null, "Asterix o Gaulês")
        check("Blade Runner 2049.cbz", "", null, "Blade Runner 2049")
    }

    @Test fun plainBooksKeepTheirNames() {
        val p = Names.parse("1984.epub", comic = false)
        assertEquals("1984", p.title)
        assertEquals("", p.series)
    }

    @Test fun naturalOrder() {
        assertEquals(listOf("p1", "p2", "p10", "p011"), listOf("p10", "p011", "p2", "p1").sortedWith(Names.natural))
    }

    @Test fun groupingIgnoresAccentsAndArticles() {
        assertEquals(Names.seriesKey("O Homem-Aranha"), Names.seriesKey("homem aranha"))
        assertEquals(Names.seriesKey("Capitão Zênite"), Names.seriesKey("Capitao Zenite"))
    }
}
