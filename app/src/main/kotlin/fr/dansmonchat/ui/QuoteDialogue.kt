package fr.dansmonchat.ui

import fr.dansmonchat.model.ContentBlock

internal sealed interface DialoguePart {
    data class Run(val speaker: String?, val turns: List<Turn>) : DialoguePart
    data class Image(val block: ContentBlock.Image, val blockIndex: Int) : DialoguePart
}

internal data class Turn(val text: String, val source: String)

internal data class DialogueVoice(val monogram: String, val index: Int)

internal fun dialogueParts(blocks: List<ContentBlock>): List<DialoguePart> = buildList {
    for ((index, block) in blocks.withIndex()) {
        when (block) {
            is ContentBlock.Text -> addRuns(block)
            is ContentBlock.Image -> add(DialoguePart.Image(block, index))
        }
    }
}

private fun MutableList<DialoguePart>.addRuns(block: ContentBlock.Text) {
    val spans = block.speakers.sortedBy { it.start }
    var spanIndex = 0
    var lineStart = 0
    var currentSpeaker: String? = null
    var turns = mutableListOf<Turn>()
    for (line in block.value.splitToSequence('\n')) {
        val lineEnd = lineStart + line.length
        while (spanIndex < spans.size && spans[spanIndex].end <= lineStart) spanIndex++
        // An inline decoration or a span that crosses a line is kept verbatim as prose.
        val label = spans.getOrNull(spanIndex)?.takeIf {
            it.start >= lineStart && it.start < it.end && it.end <= lineEnd &&
                line.take(it.start - lineStart).isBlank() &&
                (spans.getOrNull(spanIndex + 1)?.start ?: lineEnd) >= lineEnd
        }
        val speaker = label?.name?.trim()?.removeSuffix(":")?.removeSurrounding("<", ">")
            ?.trim()?.ifEmpty { null }
        if (turns.isNotEmpty() && speaker != currentSpeaker) {
            add(DialoguePart.Run(currentSpeaker, turns))
            turns = mutableListOf()
        }
        val text = if (speaker != null && label != null) {
            line.substring(label.end - lineStart).removePrefix(" ")
        } else {
            line
        }
        turns += Turn(text, line)
        currentSpeaker = speaker
        lineStart = lineEnd + 1
    }
    if (turns.isNotEmpty()) add(DialoguePart.Run(currentSpeaker, turns))
}

private val nameTokens = Regex("""\p{Lu}\p{Ll}+|\p{Lu}+(?!\p{Ll})|\p{Ll}+|\p{N}+""")

internal fun dialogueVoices(parts: List<DialoguePart>): Map<String, DialogueVoice> {
    val names = parts.filterIsInstance<DialoguePart.Run>().mapNotNull { it.speaker }.distinct()
    val letters = names.associateWith { name ->
        name.codePoints().filter { Character.isLetterOrDigit(it) }.toArray()
    }
    val initials = names.associateWith { name ->
        nameTokens.findAll(name).take(2).joinToString("") { initial(it.value) }.ifEmpty { initial(name) }
    }
    val groups = names.groupBy(initials::getValue)
    val used = groups.keys.toMutableSet()
    return names.mapIndexed { index, name ->
        val mark = initials.getValue(name)
        val group = groups.getValue(mark)
        val disambiguated = if (group.size == 1) {
            mark
        } else {
            distinguishingMonogram(name, group, letters, used) ?: "${initial(name)}·${index + 1}"
        }
        used += disambiguated.uppercase()
        name to DialogueVoice(disambiguated, index)
    }.toMap()
}

private fun distinguishingMonogram(
    name: String,
    group: List<String>,
    letters: Map<String, IntArray>,
    used: Set<String>,
): String? {
    val handle = letters.getValue(name)
    for (index in 1 until handle.size) {
        val letter = handle[index]
        val candidate = initial(name) + String(Character.toChars(letter)).lowercase()
        if (candidate.uppercase() !in used && group.none { other ->
                other != name && letters.getValue(other).getOrNull(index)?.let(Character::toLowerCase) ==
                    Character.toLowerCase(letter)
            }
        ) return candidate
    }
    return null
}

private fun initial(name: String): String = String(Character.toChars(name.codePointAt(0))).uppercase()
