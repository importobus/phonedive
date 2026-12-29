package com.jarvis.latency

/**
 * Local instant commands, ported from phonedive `QuickCommandMatcher`.
 *
 * If the whole utterance is exactly one of these phrases, the app handles it on-device with no model
 * call (stop speaking, pause, resume, mute, unmute). This is the lowest-latency path for the most common
 * steering commands.
 *
 * Ambiguous phrases from phonedive ("بس", "خلص", "خلاص", "ارجع") are intentionally left out.
 * They can appear in normal sentences and would trigger by accident.
 */
enum class InstantCommand { STOP, WAIT, RESUME, QUIET, TALK }

object InstantCommands {
    private const val MAX_LENGTH = 40
    private val politeWords = setOf("please", "pls", "plz", "من فضلك", "لو سمحت", "ممكن")

    private val phrases: Map<InstantCommand, List<String>> = mapOf(
        InstantCommand.STOP to listOf(
            "stop", "stop it", "cancel", "cancel it", "never mind", "nevermind", "forget it", "abort",
            "وقف", "وقف وقف", "اوقف", "اوقفها", "الغي", "الغيها", "الغاء", "كنسل", "ستوب"
        ),
        InstantCommand.WAIT to listOf(
            "wait", "wait a second", "wait a moment", "hold on", "hang on", "pause", "one second",
            "one sec", "just a second", "just a sec", "give me a second",
            "استنى", "استني", "انتظر", "لحظه", "لحظة", "ثانيه", "ثانية"
        ),
        InstantCommand.RESUME to listOf(
            "go on", "continue", "carry on", "resume", "keep going",
            "كمل", "كملي", "كمل كمل", "يلا كمل", "استمر", "استمري"
        ),
        InstantCommand.QUIET to listOf(
            "be quiet", "quiet", "stop talking", "mute", "silence", "be silent", "voice off",
            "اسكت", "اسكتي", "صامت", "بدون صوت", "بلا صوت", "اكتم الصوت"
        ),
        InstantCommand.TALK to listOf(
            "talk to me", "speak", "speak to me", "unmute", "voice on", "start talking",
            "احكي", "احكي معي", "احكي معاي", "تحدث", "تكلم", "تكلم معي"
        )
    )

    private val lookup: Map<String, InstantCommand> = buildMap {
        for ((command, list) in phrases) for (phrase in list) {
            val key = normalize(phrase)
            require(!containsKey(key) || this[key] == command) { "Phrase '$phrase' has two meanings" }
            put(key, command)
        }
    }

    /** Returns the command when the whole utterance is one command phrase (optionally polite), else null. */
    fun match(raw: String): InstantCommand? {
        val text = normalize(raw)
        if (text.isEmpty() || text.length > MAX_LENGTH) return null
        lookup[text]?.let { return it }
        for (word in politeWords) {
            val polite = normalize(word)
            val stripped = when {
                text.startsWith("$polite ") -> text.removePrefix("$polite ")
                text.endsWith(" $polite") -> text.removeSuffix(" $polite")
                else -> continue
            }
            lookup[stripped.trim()]?.let { return it }
        }
        return null
    }

    /**
     * Light Arabic and Latin normalization: lowercase, remove diacritics and tatweel, unify alef forms
     * and taa marbuta/alef maqsura, drop punctuation, and collapse spaces.
     */
    fun normalize(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input.lowercase()) {
            when (ch) {
                'أ', 'إ', 'آ', 'ٱ' -> sb.append('ا')
                'ى' -> sb.append('ي')
                'ة' -> sb.append('ه')
                'ـ' -> Unit                       // tatweel
                in '\u064B'..'\u065F' -> Unit      // Arabic diacritics (harakat)
                else -> if (ch.isLetterOrDigit() || ch == ' ') sb.append(ch) else sb.append(' ')
            }
        }
        return sb.toString().trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
    }
}
