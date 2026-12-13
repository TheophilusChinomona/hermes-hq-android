package net.sitekings.hermeshq.chat.render

import java.text.Normalizer

/**
 * A table from a reply as the Table page reads it (upstream `TableSheetController`'s state): its words, the column a
 * header tap sorts by (ascending, then descending, then the reply's order), the search, the marked row, and the
 * title and subtitle the page shows. Pure: the page draws it.
 */
class TablePage(
    /** Every row's cells as plain words, header first. */
    val rows: List<List<String>>,
    val caption: String? = null,
    val alignments: List<TableData.Alignment> = emptyList(),
) {
    val columns: Int = rows.maxOfOrNull { it.size } ?: 0
    private val body: List<List<String>> = rows.drop(1)

    data class Sort(val column: Int, val ascending: Boolean)

    /** The column the rows are sorted by, null = the reply's order. */
    var sort: Sort? = null
        private set
    var query: String = ""
        private set

    /** The body rows shown, in the order shown (indices in the reply's order). */
    var order: List<Int> = body.indices.toList()
        private set

    /** A header tap: ascending, then descending, then the reply's order. */
    fun cycleSort(column: Int) {
        val now = sort
        sort = if (now != null && now.column == column) (if (now.ascending) Sort(column, false) else null) else Sort(column, true)
        apply()
    }

    fun setSort(next: Sort?) { sort = next; apply() }

    fun search(text: String) {
        if (text == query) return
        query = text
        apply()
    }

    private fun fold(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()

    private fun apply() {
        var next = sort?.let { TableData.order(body, it.column, it.ascending) } ?: body.indices.toList()
        val needle = query.trim()
        if (needle.isNotEmpty()) {
            val n = fold(needle)
            next = next.filter { r -> body[r].any { fold(it).contains(n) } }
        }
        order = next
    }

    /** The rows as shown (sorted and searched), header first: what Copy and Share copy. */
    val shownRows: List<List<String>> get() = listOfNotNull(rows.firstOrNull()) + order.map { body[it] }

    /** A long table can be searched. */
    val searchable: Boolean get() = body.size >= SEARCH_FROM

    /**
     * The page's title and subtitle: the caption (a bracketed end moving to the subtitle: "Rep by rep" over
     * "minimum 40 orders · 7 rows · 4 columns"), else "Table"; the subtitle counts the rows (those shown while
     * searching) and columns.
     */
    val titles: Pair<String, String>
        get() {
            var title = caption ?: "Table"
            var aside: String? = null
            val open = title.lastIndexOf(" (")
            if (title.endsWith(")") && open >= 0) {
                val inner = title.substring(open + 2, title.length - 1)
                val head = title.substring(0, open)
                if (head.length >= 2 && inner.isNotEmpty()) { aside = inner; title = head }
            }
            val total = body.size
            val rowsWord = if (query.isEmpty()) "$total ${if (total == 1) "row" else "rows"}" else "${order.size} of $total rows"
            val counts = "$rowsWord · $columns ${if (columns == 1) "column" else "columns"}"
            return title to listOfNotNull(aside, counts).joinToString(" · ")
        }

    fun numeric(): List<Boolean> = TableData.numericColumns(body, columns)

    /** Each column's side: its own alignment, else right for a column of numbers. */
    fun alignment(column: Int): TableData.Alignment {
        val own = alignments.getOrElse(column) { TableData.Alignment.NATURAL }
        if (own != TableData.Alignment.NATURAL) return own
        return if (numeric().getOrElse(column) { false }) TableData.Alignment.RIGHT else TableData.Alignment.NATURAL
    }

    fun markdown(): String = TableData.markdown(shownRows, (0 until columns).map { alignments.getOrElse(it) { TableData.Alignment.NATURAL } })
    fun csv(): String = TableData.csv(shownRows)
    fun text(): String? = TableText.copyable(shownRows)
    fun rowText(bodyRow: Int): String = TableText.text(listOf(body[bodyRow]))
    fun columnText(column: Int): String = shownRows.joinToString("\n") { TableText.cell(it.getOrElse(column) { "" }) }

    companion object {
        const val COPY_TITLE = "Copy as Text"
        const val COPIED_TITLE = "Copied"
        /** Search shows from this many body rows. */
        const val SEARCH_FROM = 8
    }
}
