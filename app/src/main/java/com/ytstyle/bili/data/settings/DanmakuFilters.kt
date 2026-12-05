package com.ytstyle.bili.data.settings

/**
 * One 屏蔽词 as Bilibili stores it on the account.
 *
 * `x/dm/filter/user` answers `data.rule[]` where `type` is 0 关键词, 1 正则 and
 * 2 用户 UID. The id is what `x/dm/filter/user/del` needs, which is why the
 * account's list is persisted with its ids instead of as bare text: without them
 * a word deleted here could only be removed locally, and the next sync would
 * bring it straight back.
 */
data class CloudFilterWord(
    val id: Long,
    /** 0 = 关键词, 1 = 正则. UID rules are dropped before they get this far. */
    val type: Int,
    val text: String,
) {
    /** How the word is shown and matched: a regex is wrapped in slashes. */
    val display: String
        get() = if (type == 1) "/${text.trim('/')}/" else text
}

/** What goes to `x/dm/filter/user/add` for a word typed in this app. */
fun filterPayloadFor(word: String): Pair<Int, String> {
    val trimmed = word.trim()
    return if (trimmed.length > 2 && trimmed.startsWith("/") && trimmed.endsWith("/")) {
        1 to trimmed.substring(1, trimmed.length - 1)
    } else {
        0 to trimmed
    }
}

/**
 * The account's list, persisted as one `id:type:text` line each.
 *
 * A plain newline-separated list was the previous format; lines without the
 * numeric prefix are still accepted so an upgrade does not throw away words that
 * were synced before ids were kept (those simply cannot be deleted remotely
 * until the next sync gives them an id).
 */
fun encodeCloudWords(words: List<CloudFilterWord>): String =
    words.joinToString("\n") { "${it.id}:${it.type}:${it.text}" }

fun parseCloudWords(raw: String): List<CloudFilterWord> {
    if (raw.isBlank()) return emptyList()
    return raw.lines().mapNotNull { line ->
        val first = line.indexOf(':')
        val second = if (first >= 0) line.indexOf(':', first + 1) else -1
        if (first > 0 && second > first) {
            val id = line.substring(0, first).toLongOrNull()
            val type = line.substring(first + 1, second).toIntOrNull()
            val text = line.substring(second + 1).trim()
            if (id != null && type != null && text.isNotEmpty()) {
                return@mapNotNull CloudFilterWord(id = id, type = type, text = text)
            }
        }
        val text = line.trim()
        if (text.isEmpty()) null else CloudFilterWord(id = 0, type = 0, text = text)
    }.distinctBy { it.display }
}

/** Just the words, for the filter itself. */
fun cloudWordTexts(raw: String): List<String> = parseCloudWords(raw).map { it.display }
