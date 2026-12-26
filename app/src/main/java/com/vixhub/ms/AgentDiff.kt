package com.vixhub.ms

/**
 * A contiguous group of line edits. [originalStart] is inclusive and
 * [originalEnd] is exclusive in the original file.
 */
data class AgentDiffHunk(
    val id: Int,
    val originalStart: Int,
    val originalEnd: Int,
    val originalLines: List<String>,
    val proposedLines: List<String>
)

object AgentDiffEngine {
    fun diff(original: String, proposed: String, maxLines: Int = 1200): List<AgentDiffHunk> {
        val oldLines = original.split("\n")
        val newLines = proposed.split("\n")
        require(oldLines.size <= maxLines && newLines.size <= maxLines) {
            "Файл слишком большой для построчного сравнения (лимит $maxLines строк)"
        }
        val rows = oldLines.size + 1
        val cols = newLines.size + 1
        val lcs = Array(rows) { IntArray(cols) }
        for (i in oldLines.lastIndex downTo 0) {
            for (j in newLines.lastIndex downTo 0) {
                lcs[i][j] = if (oldLines[i] == newLines[j]) 1 + lcs[i + 1][j + 1]
                else maxOf(lcs[i + 1][j], lcs[i][j + 1])
            }
        }

        data class Op(val equal: Boolean, val oldLine: String?, val newLine: String?)
        val ops = mutableListOf<Op>()
        var i = 0
        var j = 0
        while (i < oldLines.size || j < newLines.size) {
            when {
                i < oldLines.size && j < newLines.size && oldLines[i] == newLines[j] -> {
                    ops += Op(true, oldLines[i], newLines[j]); i++; j++
                }
                j < newLines.size && (i == oldLines.size || lcs[i][j + 1] >= lcs[i + 1][j]) -> {
                    ops += Op(false, null, newLines[j]); j++
                }
                else -> { ops += Op(false, oldLines[i], null); i++ }
            }
        }

        val result = mutableListOf<AgentDiffHunk>()
        var oldIndex = 0
        var hunkStart = -1
        var removed = mutableListOf<String>()
        var added = mutableListOf<String>()
        fun flush() {
            if (hunkStart >= 0) {
                result += AgentDiffHunk(result.size, hunkStart, hunkStart + removed.size,
                    removed.toList(), added.toList())
                hunkStart = -1
                removed = mutableListOf()
                added = mutableListOf()
            }
        }
        ops.forEach { op ->
            if (op.equal) {
                flush()
                oldIndex++
            } else {
                if (hunkStart < 0) hunkStart = oldIndex
                if (op.oldLine != null) { removed += op.oldLine; oldIndex++ }
                if (op.newLine != null) added += op.newLine
            }
        }
        flush()
        return result
    }

    fun merge(original: String, hunks: List<AgentDiffHunk>, acceptedIds: Set<Int>): String {
        if (acceptedIds.isEmpty()) return original
        val lines = original.split("\n").toMutableList()
        val selected = hunks.filter { it.id in acceptedIds }.sortedByDescending { it.originalStart }
        var previousStart = Int.MAX_VALUE
        selected.forEach { hunk ->
            require(hunk.originalStart >= 0 && hunk.originalEnd >= hunk.originalStart &&
                hunk.originalEnd <= lines.size && hunk.originalEnd <= previousStart) {
                "Некорректные или пересекающиеся участки diff"
            }
            val current = lines.subList(hunk.originalStart, hunk.originalEnd)
            require(current == hunk.originalLines) { "Исходный участок изменился. Построй diff заново." }
            repeat(hunk.originalEnd - hunk.originalStart) { lines.removeAt(hunk.originalStart) }
            lines.addAll(hunk.originalStart, hunk.proposedLines)
            previousStart = hunk.originalStart
        }
        return lines.joinToString("\n")
    }
}
