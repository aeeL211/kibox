package aeeL.mods.util

/**
 * Collapses consecutive identical entries: the first is written, the rest only
 * count, and one "last message repeated xN" line replaces the run.
 */
internal class LogDedup {

    private var key: String? = null
    private var level = ' '
    private var tag: String? = null
    private var repeats = 0

    /**
     * Tells the caller whether the current entry is a duplicate and, when the
     * previous run ends, the repeat line that has to be written first.
     */
    fun before(nextKey: String, nextLevel: Char, nextTag: String?): Result {
        if (nextKey == key) {
            repeats++
            return Result.duplicate
        }
        val repeat = flush()
        key = nextKey
        level = nextLevel
        tag = nextTag
        repeats = 0
        return Result(false, repeat)
    }

    fun flush(): Repeat? {
        if (key == null || repeats == 0) {
            return null
        }
        val out = Repeat(level, tag, repeats)
        repeats = 0
        return out
    }

    fun reset() {
        key = null
        repeats = 0
    }

    class Result(val duplicate: Boolean, val repeat: Repeat?) {
        companion object {
            val duplicate = Result(true, null)
        }
    }

    class Repeat(val level: Char, val tag: String?, val count: Int)
}
