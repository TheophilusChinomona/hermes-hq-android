package net.sitekings.hermeshq.chat.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Upstream `Tests/Chat/Transcript/TableDataTests`. */
class TableDataTest {
    @Test fun numbersAtTheStartOfACell() {
        assertEquals(20.7, TableData.number("20.7%"))
        assertEquals(1234.0, TableData.number("$1,234"))
        assertEquals(-3.0, TableData.number("−3"))
        assertEquals(-5.0, TableData.number("-$5"))
        assertEquals(1_200_000.0, TableData.number("1.2M"))
        assertEquals(900_000.0, TableData.number("900k"))
        assertEquals(14.3, TableData.number("14.3% (9 booked)"))
        assertEquals(3.0, TableData.number("3 Bedrooms"))
        assertNull(TableData.number("Robin Vega"))
        assertNull(TableData.number("Q3"))
        assertNull(TableData.number(""))
    }

    @Test fun aCellThatIsOnlyANumber() {
        for (yes in listOf("20.7%", "$5", "1,234", "3x", "10 GB", "-2", ".5", "€12.50", "14.3% (9 booked)")) assertTrue(yes, TableData.isNumber(yes))
        for (no in listOf("14.3% (9 booked) or so", "2026-10-28", "5 seats", "v2", "Team", "")) assertFalse(no, TableData.isNumber(no))
    }

    @Test fun columnsOfNumbersReadRightAligned() {
        val rows = listOf(listOf("Starter", "$5", "1", "—"), listOf("Team", "$20", "", "n/a"), listOf("Studio", "$60", "40", "-"))
        assertEquals(listOf(false, true, true, false), TableData.numericColumns(rows, 4))
        assertEquals(listOf(true), TableData.numericColumns(listOf(listOf("14.3% (9 booked)"), listOf("12%")), 1))
        assertEquals(listOf(false), TableData.numericColumns(listOf(listOf("14% of them"), listOf("12%")), 1))
    }

    @Test fun sortingByNumbersAndWords() {
        val rows = listOf(listOf("Adele", "17.4%"), listOf("Jules", "20.7%"), listOf("Dorian", ""), listOf("Abel", "9.2%"),
            listOf("Item 10", "—"), listOf("Item 2", "3%"))
        assertEquals(listOf(5, 3, 0, 1, 2, 4), TableData.order(rows, 1, true))
        assertEquals(listOf(1, 0, 3, 5, 2, 4), TableData.order(rows, 1, false))
        assertEquals(listOf(3, 0, 2, 5, 4, 1), TableData.order(rows, 0, true))
        val same = listOf(listOf("b", "1"), listOf("a", "1"), listOf("c", "1"))
        assertEquals(listOf(0, 1, 2), TableData.order(same, 1, true))
        assertEquals(listOf(0, 1, 2), TableData.order(same, 1, false))
    }

    @Test fun csvQuotesWhatNeedsIt() {
        assertEquals("Name,Note\n\"Tea, green\",\"said \"\"hi\"\"\"\nMilk fresh,a b",
            TableData.csv(listOf(listOf("Name", "Note"), listOf("Tea, green", "said \"hi\""), listOf("Milk\tfresh", "a\nb"))))
    }

    @Test fun markdownBackWithItsAlignment() {
        assertEquals("| Plan | Price |\n| --- | ---: |\n| Starter | $5 |\n| a\\|b |  |",
            TableData.markdown(listOf(listOf("Plan", "Price"), listOf("Starter", "$5"), listOf("a|b")),
                listOf(TableData.Alignment.NATURAL, TableData.Alignment.RIGHT)))
    }

    @Test fun theCaptionAboveATable() {
        assertEquals("Rep by rep (minimum 40 orders)", TableData.caption("Some words.\n\nRep by rep (minimum 40 orders):"))
        assertNull(TableData.caption("Here are the plans."))
        assertEquals("Results", TableData.caption("Results", lastLineIsHeading = true))
        assertEquals("Weak at follow-up", TableData.caption("• Weak at follow-up:"))
        assertNull(TableData.caption("word ".repeat(30) + ":"))
    }

    @Test fun columnsFitTheScreen() {
        assertEquals(listOf(100f, 300f), TableData.fit(listOf(50f, 150f), listOf(20f, 20f), 400f))
        val shrunk = TableData.fit(listOf(200f, 100f, 300f), listOf(50f, 100f, 100f), 400f)
        assertEquals(400f, shrunk.sum(), 0.01f)
        assertEquals(100f, shrunk[1], 0.01f)
        assertTrue(shrunk[0] >= 50 && shrunk[2] >= 100)
        assertEquals(listOf(150f, 200f), TableData.fit(listOf(200f, 300f), listOf(150f, 200f), 300f))
    }

    @Test fun squeezingShortCellsIsWorseThanScrolling() {
        val names = listOf(listOf(120f, 50f), listOf(110f, 48f), listOf(130f, 52f), listOf(100f, 50f))
        assertTrue(TableData.squeezeBreaksShortCells(names, listOf(130f, 52f), listOf(90f, 52f)))
        assertFalse(TableData.squeezeBreaksShortCells(names, listOf(130f, 52f), listOf(125f, 52f)))
        assertFalse(TableData.squeezeBreaksShortCells(listOf(listOf(600f, 0f), listOf(500f, 0f)), listOf(280f, 40f), listOf(200f, 40f)))
    }

    @Test fun thePageTitlesSortsSearchesAndCopies() {
        val page = TablePage(listOf(listOf("Rep", "Rate"), listOf("Jules", "20.7%"), listOf("Abel", "9.2%")), "Rep by rep (minimum 40 orders)")
        assertEquals("Rep by rep" to "minimum 40 orders · 2 rows · 2 columns", page.titles)
        assertEquals("Table" to "1 row · 1 column", TablePage(listOf(listOf("a"), listOf("1"))).titles)
        assertEquals(TableData.Alignment.RIGHT, page.alignment(1))
        page.cycleSort(1)
        assertEquals(listOf("Abel", "Jules"), page.shownRows.drop(1).map { it[0] })
        page.cycleSort(1)
        assertEquals(listOf("Jules", "Abel"), page.shownRows.drop(1).map { it[0] })
        page.cycleSort(1)
        assertNull(page.sort)
        assertEquals("Rep\tRate\nJules\t20.7%\nAbel\t9.2%", page.text())
        assertFalse(page.searchable)
        val long = TablePage(listOf(listOf("Name", "N")) + (1..12).map { listOf(if (it % 3 == 0) "Café $it" else "Row $it", "$it") })
        assertTrue(long.searchable)
        long.search("cafe")
        assertEquals("4 of 12 rows · 2 columns", long.titles.second)
    }
}
