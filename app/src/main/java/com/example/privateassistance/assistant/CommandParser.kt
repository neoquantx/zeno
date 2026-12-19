package com.example.privateassistance.assistant

/**
 * Deterministic, rule-based intent parser. It never guesses: anything it cannot map with confidence
 * becomes [Command.Unknown] so Zeno can say so instead of doing the wrong thing.
 */
object CommandParser {

    private val pAM = Regex("\\b(a ?m|morning)\\b")
    private val pPM = Regex("\\b(p ?m|afternoon|evening|night|tonight)\\b")
    private val pNonAlpha = Regex("[^a-z0-9:%'+ ]")
    private val pSpaces = Regex("\\s+")
    private val pNoon = Regex("\\bnoon\\b")
    private val pMidnight = Regex("\\bmidnight\\b")
    private val pHalfHour = Regex("\\ban? (hour|minute|second)")

    /** Question cues that justify looking at the phone screen ("how much", "balance", "left", ...). */
    private val SEEK_CUE = Regex("\\b(how much|how many|how long|when|where|balance|left|validity|valid|due|bill|data|number|price|status|recharge|plan)\\b")

    private val LEADING_FILLER = listOf(
        "hey zeno", "ok zeno", "okay zeno", "zeno", "please", "can you", "could you", "would you",
        "will you", "i want to", "i want you to", "i would like to", "i'd like to", "i need to",
        "i need you to", "go ahead and", "just",
    )
    private val TRAILING_FILLER = listOf("please", "for me", "right now", "now", "thanks", "thank you")

    fun parse(raw: String): Command {
        val text = normalize(raw)
        if (text.isBlank()) return Command.Unknown(raw)

        if (text in SLEEP_PHRASES || text == "put zeno to sleep" || text == "go to sleep mode") return Command.Sleep
        parseScreen(text, raw)?.let { return it }
        parseInfo(text)?.let { return it }
        // Chat/message first: "open chat of X" must be a chat, never an app search.
        // Compound ("open chat in reddit") still works because chat returns null for in-app navigation.
        parseReadMessages(text)?.let { return it }
        parseChatMessage(text)?.let { return it }
        parseMessage(text)?.let { return it }
        parseWhatsAppCall(text)?.let { return it }
        parseSeek(text)?.let { return it }
        parseCompoundOpenApp(text)?.let { return it }
        if (text.contains("timer") || text.contains("countdown")) return Command.SetTimer(parseDurationSeconds(text))
        if (text.contains("alarm") || text.startsWith("wake me")) return parseAlarm(text)
        parseFlashlight(text)?.let { return it }
        parseVolume(text)?.let { return it }
        parseCamera(text)?.let { return it }
        parseCall(text)?.let { return it }
        parseNavigate(text)?.let { return it }
        parseSearch(text)?.let { return it }
        parsePlay(text)?.let { return it }
        parseSettings(text)?.let { return it }
        parseOpenApp(text)?.let { return it }
        return Command.Unknown(raw)
    }

    fun parseAnswer(raw: String): Answer {
        val text = normalize(raw)
        val words = text.split(' ').toSet()
        ORDINALS.forEachIndexed { index, forms -> if (forms.any { it in words }) return Answer.Pick(index) }
        val bare = text.removePrefix("number ").removePrefix("option ").removeSuffix(" one").trim()
        CARDINALS.forEachIndexed { index, forms -> if (bare in forms) return Answer.Pick(index) }
        if (words.any { it in NO_WORDS } || text.startsWith("don't") || text.startsWith("do not")) return Answer.No
        if (words.any { it in YES_WORDS } || text == "do it" || text == "go ahead") return Answer.Yes
        return Answer.Other(text)
    }

    /** True when the user wants Zeno to stop and close. "Cancel" is excluded: it only cancels a pending question. */
    fun isStop(raw: String): Boolean {
        val text = normalize(raw)
        return text != "cancel" && text in STOP_PHRASES
    }

    /** "AM", "in the morning", "p.m.", "tonight" -> meridiem; null if the answer doesn't say. */
    fun parseMeridiem(raw: String): Meridiem? {
        val text = normalize(raw)
        return when {
            pAM.containsMatchIn(text) -> Meridiem.AM
            pPM.containsMatchIn(text) -> Meridiem.PM
            else -> null
        }
    }

    internal fun normalize(raw: String): String {
        var text = raw.lowercase()
            .replace('’', '\'')
            .replace(Regex("[^a-z0-9:%'+ ]"), " ")
            .replace(pSpaces, " ")
            .trim()
        // Speech recognizers often split the app name ("what's app", "wats app").
        text = text
            .replace("what's app business", "whatsapp")
            .replace("whats app business", "whatsapp")
            .replace("what's app", "whatsapp")
            .replace("whats app", "whatsapp")
            .replace("wats app", "whatsapp")
            .replace("watsapp", "whatsapp")
            .replace("whatsapp business", "whatsapp")
            .replace(pSpaces, " ")
            .trim()
        var changed = true
        while (changed) {
            changed = false
            for (filler in LEADING_FILLER) {
                if (text == filler) return ""
                if (text.startsWith("$filler ")) {
                    text = text.removePrefix("$filler ").trim()
                    changed = true
                }
            }
            for (filler in TRAILING_FILLER) {
                if (text.endsWith(" $filler")) {
                    text = text.removeSuffix(" $filler").trim()
                    changed = true
                }
            }
        }
        return text
    }

    // ---- Screen control ----

    private fun parseScreen(text: String, raw: String): Command? {
        if (text in STOP_PHRASES) return Command.Stop
        parseGlobal(text)?.let { return it }
        if (READ_SCREEN.containsMatchIn(text)) return Command.ReadScreen
        parseScroll(text)?.let { return it }
        parseKey(text)?.let { return it }
        if (CLEAR_TEXT.matches(text)) return Command.ClearText
        parseType(text, raw)?.let { return it }
        return parseTap(text)
    }

    private fun parseGlobal(text: String): Command? {
        val nav = when {
            Regex("^(go )?back( home)?$").matches(text) && text.endsWith("home") -> GlobalNav.Home
            Regex("^(go |navigate |move )?back$|^go to the previous (screen|page)$|^previous (screen|page)$").matches(text) -> GlobalNav.Back
            Regex("^(go |go to |show |open |back to )?(the )?(home|home screen|homescreen|launcher)( screen)?$").matches(text) -> GlobalNav.Home
            Regex("^(show |open |go to |see )?(the |my )?(recent apps|recents|recent|app switcher|open apps|multitasking|recent tasks)$").matches(text) -> GlobalNav.Recents
            Regex("^(show |open |pull down |check |see |expand )?(the |my )?(notifications|notification panel|notification shade|notification bar|notification center)$").matches(text) -> GlobalNav.Notifications
            Regex("^(show |open |pull down |expand )?(the )?(quick settings|quick settings panel|control center|control centre|quick toggles)$").matches(text) -> GlobalNav.QuickSettings
            Regex("^lock( the| my)? (screen|phone|device)$|^lock$").matches(text) -> GlobalNav.LockScreen
            else -> null
        } ?: return null
        return Command.Global(nav)
    }

    private fun parseScroll(text: String): Command? {
        if (Regex("^(scroll|scroll more|scroll again|keep scrolling|next page|page down)$").matches(text)) {
            return Command.Scroll(ScrollDirection.Down)
        }
        if (text == "page up" || text == "previous page") return Command.Scroll(ScrollDirection.Up)
        val m = Regex("^(scroll|swipe|go|page)( the (page|screen|list))? (up|down|left|right)( a bit| more| again| a little)?$").find(text)
            ?: return null
        val way = m.groupValues[4]
        val direction = if (m.groupValues[1] == "swipe") {
            // A swipe moves the finger, so the content travels the opposite way.
            when (way) {
                "up" -> ScrollDirection.Down
                "down" -> ScrollDirection.Up
                "left" -> ScrollDirection.Right
                else -> ScrollDirection.Left
            }
        } else {
            ScrollDirection.valueOf(way.replaceFirstChar { it.uppercase() })
        }
        return Command.Scroll(direction)
    }

    private fun parseKey(text: String): Command? {
        if (Regex("^((press|hit|tap|push)( the)? )?(enter|return)( key| button)?$").matches(text)) return Command.PressKey(EditorKey.Enter)
        val m = Regex("^(press|hit|tap|push)( the)? (search|send|go|done|next)( key| button)?( on( the)? keyboard)?$").find(text) ?: return null
        val onKeyboard = m.groupValues[4] == " key" || m.groupValues[5].isNotEmpty()
        if (!onKeyboard) return null
        return Command.PressKey(EditorKey.valueOf(m.groupValues[3].replaceFirstChar { it.uppercase() }))
    }

    private fun parseType(text: String, raw: String): Command? {
        Regex("^(replace|change|set) (the |this |that |my )?(text|it|that|message|search|field|box|words)( with| to) .+$").find(text)?.let {
            val payload = Regex("(?i)\\b(?:replace|change|set)\\s+(?:(?:the|this|that|my)\\s+)?(?:text|it|that|message|search|field|box|words)\\s+(?:with|to)\\s+(.+)$")
                .find(raw)?.groupValues?.get(1)?.let(::cleanPayload)
            return payload?.takeIf { p -> p.isNotBlank() }?.let { p -> Command.TypeText(p, replace = true) }
        }
        val m = Regex("^(type|write|enter|input)( in| out| down)? (.+)$").find(text) ?: return null
        val rest = m.groupValues[3]
        if (Regex("^(a |an )?(message|text|sms|msg) to ").containsMatchIn(rest)) return parseMessage(rest)
        var payload = Regex("(?i)\\b(?:type|write|enter|input)(?:\\s+(?:in|out|down)\\b)?[\\s,:]+(.+)$")
            .find(raw)?.groupValues?.get(1)?.let(::cleanPayload) ?: return null
        var field: String? = null
        Regex("(?i)^(.*)\\s+(?:in|into|on)\\s+(?:the\\s+)?([\\p{L}\\p{N}]+(?: [\\p{L}\\p{N}]+){0,2})\\s+(?:box|field|bar)\\s*[.!?]?$").find(payload)?.let { f ->
            field = f.groupValues[2].lowercase()
            payload = f.groupValues[1].trim()
        }
        if (payload.isBlank()) return null
        return Command.TypeText(payload, replace = false, field = field)
    }

    private fun cleanPayload(text: String): String =
        text.replace(Regex("(?i)[\\s,]+(please|for me|thanks|thank you)[.!?]*$"), "").trim()

    private fun parseTap(text: String): Command? {
        // "tab" is how speech recognizers most often hear "tap".
        val m = Regex("^(tap|tab|click|press|select|hit|touch|choose)( on)? (.+)$").find(text) ?: return null
        if (m.groupValues[1] == "click" && parseCamera(text) != null) return null
        var target = m.groupValues[3].removePrefix("the ").trim()
        if (target.startsWith("volume")) return null
        var ordinal: Int? = null
        Regex("^(first|second|third|fourth|fifth|1st|2nd|3rd|4th|5th|last) (.+)$").find(target)?.let {
            ordinal = TAP_ORDINALS.getValue(it.groupValues[1])
            target = it.groupValues[2]
        }
        Regex("^(.+?) number (\\d|one|two|three|four|five)$").find(target)?.let {
            ordinal = (it.groupValues[2].toIntOrNull() ?: NUMBER_WORDS.getValue(it.groupValues[2])) - 1
            target = it.groupValues[1]
        }
        target = target.removePrefix("the ").removeSuffix(" button").removeSuffix(" icon").trim()
        if (target.isBlank()) return null
        return Command.Tap(target, ordinal)
    }

    private fun parseInfo(text: String): Command? = when {
        Regex("\\bwhat('s| is)? (the )?time\\b|\\bwhat time is it\\b|^time$|\\btell me the time\\b|\\bcurrent time\\b").containsMatchIn(text) -> Command.TellTime
        Regex("\\bwhat('s| is)? (the |today's )?date\\b|\\bwhat day is (it|today)\\b|\\btoday's date\\b|^date$").containsMatchIn(text) -> Command.TellDate
        (text.contains("battery") && !Regex("\\b(saver|saving)\\b").containsMatchIn(text)) ||
            text.contains("how much charge") -> Command.TellBattery
        text == "help" || text.contains("what can you do") || text.contains("what do you do") -> Command.Help
        else -> null
    }

    private fun parseAlarm(text: String): Command {
        val time = parseClockTime(text)
        return Command.SetAlarm(hour = time?.first, minute = time?.second ?: 0, meridiem = time?.third ?: dayPartMeridiem(text))
    }

    /** Returns (hour, minute, meridiem) from phrases like "7", "7:30", "6 30 pm", "seven thirty am", "noon". */
    internal fun parseClockTime(text: String): Triple<Int, Int, Meridiem?>? {
        if (pNoon.containsMatchIn(text)) return Triple(12, 0, Meridiem.PM)
        if (pMidnight.containsMatchIn(text)) return Triple(0, 0, null)
        val words = wordsToDigits(text)
            .replace(Regex("\\b(\\d{1,2})\\s+oh\\s+(\\d)\\b"), "$1:0$2")
        val match = Regex("\\b(\\d{1,2})(?::(\\d{2})|\\s(\\d{2})(?=\\s|$))?\\s?(a\\s?m|p\\s?m|o'clock)?\\b").findAll(words)
            .firstOrNull { m ->
                // Skip numbers that are durations ("in 5 minutes") rather than clock times.
                val after = words.substring(m.range.last + 1).trimStart()
                !after.startsWith("minute") && !after.startsWith("hour") && !after.startsWith("second")
            } ?: return null
        val hour = match.groupValues[1].toInt()
        val minute = (match.groupValues[2].ifEmpty { match.groupValues[3] }).ifEmpty { "0" }.toInt()
        if (hour > 23 || minute > 59) return null
        val meridiem = when (match.groupValues[4].replace(" ", "")) {
            "am" -> Meridiem.AM
            "pm" -> Meridiem.PM
            else -> null
        }
        if (meridiem != null && hour !in 1..12) return null
        return Triple(hour, minute, meridiem)
    }

    private fun dayPartMeridiem(text: String): Meridiem? = when {
        Regex("\\b(morning|a\\.?m)\\b").containsMatchIn(text) -> Meridiem.AM
        Regex("\\b(afternoon|evening|night|tonight)\\b").containsMatchIn(text) -> Meridiem.PM
        else -> null
    }

    internal fun parseDurationSeconds(text: String): Int? {
        var words = wordsToDigits(text)
            .replace("half an hour", "30 minutes")
            .replace("half a minute", "30 seconds")
            .replace(Regex("\\ban? (hour|minute|second)"), "1 $1")
        words = Regex("(\\d+)\\s+and a half\\s+(hours?|hrs?|minutes?|mins?|seconds?|secs?)\\b")
            .replace(words) { m -> "${m.groupValues[1]}.5 ${m.groupValues[2]}" }
        var total = 0
        var found = false
        Regex("(\\d+(?:\\.\\d+)?)\\s*(hours?|hrs?|minutes?|mins?|seconds?|secs?)\\b").findAll(words).forEach { m ->
            val value = m.groupValues[1].toDouble()
            val unit = m.groupValues[2]
            total += when {
                unit.startsWith("h") -> (value * 3600).toInt()
                unit.startsWith("m") -> (value * 60).toInt()
                else -> value.toInt()
            }
            found = true
        }
        if (Regex("\\band a half\\b").containsMatchIn(words) && found) {
            val lastUnit = Regex("(hours?|hrs?|minutes?|mins?)\\s+and a half").find(words)?.groupValues?.get(1)
            total += when {
                lastUnit == null -> 0
                lastUnit.startsWith("h") -> 1800
                else -> 30
            }
        }
        return if (found && total > 0) total else null
    }

    private fun parseFlashlight(text: String): Command? {
        if (!Regex("\\b(flash ?light|torch|flash)\\b").containsMatchIn(text)) return null
        if (Regex("\\b(camera|photo|picture)\\b").containsMatchIn(text)) return null
        return Command.Flashlight(onOff(text) ?: Toggle.Flip)
    }

    private fun onOff(text: String): Toggle? = when {
        Regex("\\b(off|disable|deactivate|stop|kill)\\b").containsMatchIn(text) -> Toggle.Off
        Regex("\\b(on|enable|activate|start)\\b").containsMatchIn(text) -> Toggle.On
        else -> null
    }

    private fun parseVolume(text: String): Command? {
        val aboutVolume = Regex("\\b(volume|sound|louder|quieter|softer|mute|unmute|silence)\\b").containsMatchIn(text)
        if (!aboutVolume) return null
        Regex("(\\d{1,3})\\s?(%|percent)").find(text)?.let { m ->
            return Command.Volume(VolumeAction.Set, m.groupValues[1].toInt().coerceIn(0, 100))
        }
        return when {
            Regex("\\bunmute\\b").containsMatchIn(text) -> Command.Volume(VolumeAction.Unmute)
            Regex("\\b(mute|silence)\\b").containsMatchIn(text) -> Command.Volume(VolumeAction.Mute)
            Regex("\\b(max|maximum|full|highest)\\b").containsMatchIn(text) -> Command.Volume(VolumeAction.Max)
            Regex("\\b(up|increase|raise|louder|higher|turn up)\\b").containsMatchIn(text) -> Command.Volume(VolumeAction.Up)
            Regex("\\b(down|decrease|lower|reduce|quieter|softer)\\b").containsMatchIn(text) -> Command.Volume(VolumeAction.Down)
            else -> null
        }
    }

    private fun parseCamera(text: String): Command? = when {
        Regex("\\b(take|click|capture|snap)\\b.*\\b(photo|picture|pic|selfie|snap)\\b").containsMatchIn(text) -> Command.TakePhoto
        Regex("\\b(record|take|shoot|capture)\\b.*\\bvideo\\b").containsMatchIn(text) -> Command.RecordVideo
        else -> null
    }

    private fun parseCall(text: String): Command? {
        val m = Regex("^(call|phone|ring|dial)( up)? (.+)$").find(text) ?: return null
        var target = m.groupValues[3]
            .replace(Regex("\\b(on (her|his|their|the) )?(mobile|phone|cell)$"), "")
            .trim()
        if (target.isBlank() || target.contains("whatsapp")) return null
        if (Regex("[0-9]").containsMatchIn(target)) target = target.replace(Regex("[^0-9+]"), "")
        return Command.Call(target)
    }

    private fun whatsappMentioned(text: String): Boolean =
        Regex("\\bwhatsapp\\b").containsMatchIn(text)

    /** Removes "whatsapp" plus its preposition ("on whatsapp", "in whatsapp") and reports the channel. */
    private fun splitWhatsAppHint(text: String): Pair<String, MessageVia> {
        val via = if (whatsappMentioned(text)) MessageVia.WhatsApp else MessageVia.Sms
        val stripped = text
            .replace(Regex("\\b(in|on|via|through|using|with)\\s+whatsapp\\b"), " ")
            .replace(Regex("\\bwhatsapp\\s+(in|on|via|through|using|with)\\b"), " ")
            .replace(Regex("\\bwhatsapp\\b"), " ")
            .replace(pSpaces, " ")
            .trim()
        return stripped to via
    }

    private fun cleanChatTarget(raw: String): String {
        var target = raw.trim()
            .removePrefix("the ").removePrefix("a ").trim()
            .replace(Regex("\\s+(section|tab|page)$"), "")
            .trim()
        // Possessives: "mom's" -> "mom", "rahul's chat" handled by callers.
        target = target.replace(Regex("\\b([a-z]+)'s\\b"), "$1").replace(pSpaces, " ").trim()
        return target
    }

    private fun parseChatMessage(text: String): Command? {
        val (t, via) = splitWhatsAppHint(text)
        // Bare "open chat" / "chat": the user means a conversation but hasn't said who yet.
        if (t in setOf("chat", "chats", "conversation", "conversations", "convo", "open chat", "open chats", "open conversation", "open conversations", "open convo", "start chat", "launch chat")) {
            return Command.Message("", null, via)
        }
        // "open chat for/of/with/to/about/on/from/in X", "chat with X", "conversation with X".
        Regex("^(open|launch|start|show me|show)? ?(a |the )?(chat|chats|conversation|conversations|convo|conv)\\s*(for|with|to|of|about|on|from|in)?\\s+(.+)$")
            .find(t)?.let { m ->
                val prep = m.groupValues[4]
                val target = cleanChatTarget(m.groupValues[5])
                if (target.isBlank()) return null
                // In-app navigation belongs to compound ("open chat in reddit", "chat section ...").
                if (target.contains(" which ") || Regex("\\b(section|tab|page)\\b").containsMatchIn(target)) return null
                if (prep == "in" && via == MessageVia.Sms) return null
                if (target.contains("reddit") || target.contains("telegram")) return null
                if (target == "app" || target == "application") return null
                return Command.Message(target, null, via)
            }
        // "open X chat" / "open mom's conversation" (X must come with the word chat).
        Regex("^(open|launch|start|show me|show) (the |a )?(.+?)\\s+(chat|chats|conversation|conversations|convo)\\s*$")
            .find(t)?.let { m ->
                val target = cleanChatTarget(m.groupValues[3])
                if (target.isBlank()) return null
                if (target.contains("section") || target.contains(" which ") || target == "app" ||
                    target.contains("reddit") || target.contains("telegram")
                ) {
                    return null
                }
                return Command.Message(target, null, via)
            }
        // "X's chat" without a verb ("mom's chat", "mom's whatsapp chat").
        Regex("^(.+?)'s\\s+(chat|chats|conversation|conversations|convo)\\s*$").find(t)?.let { m ->
            val target = cleanChatTarget(m.groupValues[1])
            if (target.isBlank() || target.contains(" which ")) return null
            return Command.Message(target, null, via)
        }
        // Bare "chat with X" after whatsapp stripping ("chat rahul").
        Regex("^chats?\\s+(.+)$").find(t)?.let { m ->
            var target = cleanChatTarget(m.groupValues[1])
            if (target.isBlank()) return null
            target = target.replace(Regex("^(with|to|for|of|about|on|from)\\s+"), "").trim()
            if (target.isBlank()) return null
            if (target.contains("section") || target.contains(" which ") || target.contains("reddit")) return null
            return Command.Message(target, null, via)
        }
        // "whatsapp mom": a bare name carrying the WhatsApp hint means her WhatsApp chat.
        // Verbs stay with their own parsers ("call mom on whatsapp", "read mom's whatsapp messages").
        if (via == MessageVia.WhatsApp &&
            !Regex("^(call|phone|ring|dial|send|message|text|sms|msg|read|check|show|open|launch|start|search|play|type|tap)\\b").containsMatchIn(t)
        ) {
            val target = cleanChatTarget(t)
            if (target.isNotBlank() && target !in setOf("settings", "app", "application", "business") &&
                !target.contains(" which ") && !Regex("\\b(section|tab|page|settings)\\b").containsMatchIn(target) &&
                target.split(' ').size <= 4
            ) {
                return Command.Message(target, null, via)
            }
        }
        return null
    }

    private fun parseCompoundOpenApp(text: String): Command? {
        // "open <inner> in/inside/of/which is in <app>"  e.g. "open chat section which is in reddit"
        val m = Regex("^(open|launch|start|run|go to|show me|show) (the )?(.+?) (in|inside|of|on) (.+)$").find(text) ?: return null
        val inner = m.groupValues[3].trim().removeSuffix(" app").trim()
        val app = m.groupValues[5].trim().removeSuffix(" app").trim()
        if (inner.isBlank() || app.isBlank()) return null
        // Clean filler: "which is in" already split, but inner may contain "which is"
        var cleanInner = inner.replace("which is", "").trim()
        cleanInner = cleanInner.removePrefix("the ").trim()
        if (cleanInner.isBlank()) return null
        // app may have trailing words? take last token as app if needed? keep full for catalog fuzzy
        return Command.OpenInApp(app, cleanInner)
    }

    private fun parseMessage(text: String): Command? {
        val (t, via) = splitWhatsAppHint(text)
        val m = Regex("^(send )?(a )?(message|text|sms|msg|chat)( to)? ([a-z0-9+' ]+?)(?: (?:saying|that says|that|says|with)\\s(.+))?$").find(t)
            ?: return null
        var target = cleanChatTarget(m.groupValues[5])
        if (target.isBlank()) return null
        if (target.contains("section") || target.contains(" which ")) return null
        // A trailing "unread/new" belongs to reading, not to the name.
        target = target.replace(Regex("\\s+(unread|new|latest|recent)$"), "").trim()
        if (target.isBlank()) return null
        return Command.Message(target, m.groupValues[6].trim().ifBlank { null }, via)
    }

    /**
     * "go to the airtel app and tell me how much data is left" or "how much data is left
     * in airtel". "of" is deliberately not a separator here so knowledge questions
     * ("what is the meaning of life") stay unknown instead of becoming app searches.
     */
    private fun parseSeek(text: String): Command? {
        Regex("^(go to|open|launch|start|show me|show) (.+?) and (tell me|show me|find|check|read|say|give me) (.+)$")
            .find(text)?.let { m ->
                val app = cleanChatTarget(m.groupValues[2].removeSuffix(" app").trim())
                val question = m.groupValues[4].trim()
                if (app.isBlank() || question.isBlank() || app.contains(" which ")) return null
                return Command.Seek(app, question)
            }
        Regex("^(tell me|show me|what is|what are|what's|how much|how many|how long|when is|check|find|read|give me) (.+?) (in|on|inside) (the )?(.+?)( app)?$")
            .find(text)?.let { m ->
                val question = (m.groupValues[1] + " " + m.groupValues[2]).trim()
                val app = cleanChatTarget(m.groupValues[5])
                if (question.isBlank() || app.isBlank()) return null
                if (app.contains(" which ") || Regex("\\b(section|tab|page)\\b").containsMatchIn(app)) return null
                if (m.groupValues[6].isBlank() && NON_APP_QUESTION.containsMatchIn(question)) return null
                return Command.Seek(app, question)
            }
        // No app named ("tell me how much data is left" while Airtel is open): seek here.
        // A cue word is required so knowledge questions ("what is the weather") stay unknown.
        Regex("^(tell me|show me|what is|what's|how much|how many|how long|when is|check|find) (.+)$")
            .find(text)?.let { m ->
                val question = (m.groupValues[1] + " " + m.groupValues[2]).trim()
                if (question.isBlank() || !SEEK_CUE.containsMatchIn(question)) return null
                return Command.Seek(null, question)
            }
        return null
    }

    /** "call mom on whatsapp" is not a phone call: it opens her WhatsApp chat instead. */
    private fun parseWhatsAppCall(text: String): Command? {
        if (!whatsappMentioned(text)) return null
        val m = Regex("^(call|phone|ring|dial)( up)? (.+)$").find(splitWhatsAppHint(text).first) ?: return null
        var target = cleanChatTarget(
            m.groupValues[3].replace(Regex("\\b(on (her|his|their|the) )?(mobile|phone|cell)$"), "").trim(),
        )
        if (target.isBlank()) return null
        return Command.Message(target, null, MessageVia.WhatsApp)
    }

    private fun parseReadMessages(text: String): Command? {
        val (t, viaHint) = splitWhatsAppHint(text)
        val via = viaHint.takeIf { it == MessageVia.WhatsApp }
        val unreadWords = Regex("\\b(unread|new|latest|recent|missed)\\b")
        // "what did mom say?" / "what did mom say on whatsapp?"
        Regex("^what did (.+) say\\??$").find(t)?.let { m ->
            val target = cleanChatTarget(m.groupValues[1])
            if (target.isBlank()) return null
            return Command.ReadMessages(target, unreadOnly = false, via = via)
        }
        Regex("^(.+?)'s messages?\\s*$").find(t)?.let { m ->
            val head = m.groupValues[1].trim()
            // Only possessive message reads ("mom's messages", "read mom's messages").
            val target = cleanChatTarget(head.replace(Regex("^(read|check|show|see|hear|get) "), ""))
            if (target.isBlank() || target.contains(" which ")) return null
            if (target == "read" || target == "my") return null
            return Command.ReadMessages(target, unreadOnly = unreadWords.containsMatchIn(t), via = via)
        }
        // "read/check/show my (unread) messages (from X)?", "read messages from X".
        Regex("^(read|check|show|see|hear|listen to|get|tell me|give me)( me)?( my| the)?( unread| new| latest| recent| missed)? (messages?|texts?|sms|chats?|whatsapp)( (from|of|for) (.+))?$")
            .find(t)?.let { m ->
                val unread = m.groupValues[4].isNotBlank() || unreadWords.containsMatchIn(t)
                val target = cleanChatTarget(m.groupValues[8]).ifBlank { null }
                // "read the screen" and friends have no message word; they never reach here.
                return Command.ReadMessages(target, unreadOnly = unread, via = via)
            }
        // "any (new/unread) messages (from X)?", "do i have any messages?"
        Regex("^(do i have|have i got|are there|is there)? ?(any )?(unread|new|latest|recent|missed)? ?(messages?|texts?|sms)( (from|of|for) (.+))?\\??$")
            .find(t)?.let { m ->
                val unread = m.groupValues[3].isNotBlank()
                val target = cleanChatTarget(m.groupValues[7]).ifBlank { null }
                return Command.ReadMessages(target, unreadOnly = unread, via = via)
            }
        // "read my whatsapp", "read latest whatsapp", "read mom's whatsapp", "read whatsapp from mom".
        if (via == MessageVia.WhatsApp) {
            Regex("^(read|check|show|see|hear|listen to|get) (.+?)'s$").find(t)?.let { m ->
                val target = cleanChatTarget(m.groupValues[2])
                if (target.isNotBlank() && target != "my") {
                    return Command.ReadMessages(target, unreadOnly = unreadWords.containsMatchIn(t), via = via)
                }
            }
            Regex("^(read|check|show|see|hear|listen to|get)( me)?( my| the)?( unread| new| latest| recent| missed)? (from|of|for) (.+)$")
                .find(t)?.let { m ->
                    val unread = m.groupValues[4].isNotBlank() || unreadWords.containsMatchIn(t)
                    val target = cleanChatTarget(m.groupValues[6]).ifBlank { null }
                    return Command.ReadMessages(target, unreadOnly = unread, via = via)
                }
            Regex("^(read|check|show|see|hear|listen to|get|tell me|give me)( me)?( my| the)?( unread| new| latest| recent| missed)?$")
                .find(t)?.let { m ->
                    val explicitReadVerb = m.groupValues[1] in setOf("read", "check", "hear", "listen to")
                    val hasHint = m.groupValues[3].isNotBlank() || m.groupValues[4].isNotBlank()
                    if (explicitReadVerb || hasHint) {
                        val unread = m.groupValues[4].isNotBlank() || unreadWords.containsMatchIn(t)
                        return Command.ReadMessages(null, unreadOnly = unread, via = via)
                    }
                }
            Regex("^(do i have|have i got|are there|is there)? ?(any )?(unread|new|latest|recent|missed)$")
                .find(t)?.let {
                    return Command.ReadMessages(null, unreadOnly = true, via = via)
                }
        }
        return null
    }

    private fun parseNavigate(text: String): Command? {
        val m = Regex("^(navigate|directions|get directions|take me|drive|show me the way)( me)?( to)? (.+)$").find(text) ?: return null
        return Command.Navigate(m.groupValues[4].trim())
    }

    private fun parseSearch(text: String): Command? {
        val m = Regex("^(search( the web)?( for)?|google|look up) (.+)$").find(text) ?: return null
        return Command.WebSearch(m.groupValues[4].trim())
    }

    private fun parsePlay(text: String): Command? {
        val m = Regex("^play (.+)$").find(text) ?: return null
        return Command.PlayMedia(m.groupValues[1].trim())
    }

    private fun parseSettings(text: String): Command? {
        val panel = when {
            Regex("\\bwi ?-?fi\\b|\\bwireless\\b").containsMatchIn(text) -> SettingsPanel.WiFi
            Regex("\\bbluetooth\\b").containsMatchIn(text) -> SettingsPanel.Bluetooth
            Regex("\\b(mobile data|cellular|internet|data)\\b").containsMatchIn(text) -> SettingsPanel.MobileData
            Regex("\\b(location|gps)\\b").containsMatchIn(text) -> SettingsPanel.Location
            Regex("\\b(brightness|display|screen settings)\\b").containsMatchIn(text) -> SettingsPanel.Display
            Regex("\\b(airplane|aeroplane|flight) mode\\b").containsMatchIn(text) -> SettingsPanel.Airplane
            Regex("\\bnfc\\b").containsMatchIn(text) -> SettingsPanel.Nfc
            Regex("\\b(battery saver|power saving)\\b").containsMatchIn(text) -> SettingsPanel.Battery
            Regex("^(open |show |go to )?(the )?(phone )?settings$").containsMatchIn(text) -> SettingsPanel.Settings
            else -> null
        } ?: return null
        val verbs = Regex("\\b(turn|switch|enable|disable|open|show|go|toggle|connect|disconnect|start|stop|on|off)\\b")
        return if (verbs.containsMatchIn(text) || text.split(' ').size <= 3) Command.OpenSettings(panel) else null
    }

    private fun parseOpenApp(text: String): Command? {
        val m = Regex("^(open|launch|start|run|go to|show me|show) (the )?(.+?)( app| application)?$").find(text) ?: return null
        val name = m.groupValues[3].trim()
        return if (name.isBlank()) null else Command.OpenApp(name)
    }

    private val SLEEP_PHRASES = setOf(
        "sleep", "sleep mode", "sleepmode", "go to sleep", "go sleep", "time to sleep", "good night", "goodnight", "sleep tight",
    )
    private val STOP_PHRASES = setOf(
        "stop", "stop listening", "stop zeno", "sleep", "sleep mode", "cancel", "never mind", "nevermind", "that's all", "that is all",
        "that's it", "that will be all", "i'm done", "im done", "i am done", "done", "exit", "quit", "close",
        "close zeno", "dismiss", "go away", "goodbye", "bye", "bye bye", "thanks", "thank you", "no thanks", "nothing",
    )
    private val READ_SCREEN = Regex(
        "^(read|describe|summarize|summarise)( out)?( me)?( the| this| my)? (screen|page)( to me| for me)?$" +
            "|^read (this|it|that)( out)?( to me)?$" +
            "|^what('s| is) on (the |my |this )?screen$" +
            "|^what('s| is) (on )?this (screen|page)$" +
            "|^what do you see$|^what am i looking at$",
    )
    private val CLEAR_TEXT = Regex(
        "^(clear|erase|delete|remove)( all)?( of)?( the| this| my)? (text|typing|field|text box|box|input|search box|search bar|search field)$" +
            "|^clear( it| that| everything)?$",
    )
    private val TAP_ORDINALS = mapOf(
        "first" to 0, "1st" to 0, "second" to 1, "2nd" to 1, "third" to 2, "3rd" to 2,
        "fourth" to 3, "4th" to 3, "fifth" to 4, "5th" to 4, "last" to -1,
    )

    private val NON_APP_QUESTION = Regex("\\b(weather|temperature|forecast|rain|capital|population|meaning|definition|news|score)\\b")

    private val YES_WORDS = setOf("yes", "yeah", "yep", "yup", "sure", "ok", "okay", "correct", "right", "confirm", "haan", "ha", "affirmative", "proceed")
    private val NO_WORDS = setOf("no", "nope", "nah", "cancel", "stop", "wrong", "nahi", "negative", "abort")
    private val ORDINALS = listOf(
        setOf("first", "1st"),
        setOf("second", "2nd"),
        setOf("third", "3rd"),
        setOf("fourth", "4th"),
    )

    /** Only accepted when they are the entire answer ("two", "number 2"), never inside a sentence. */
    private val CARDINALS = listOf(
        setOf("one", "1"),
        setOf("two", "2"),
        setOf("three", "3"),
        setOf("four", "4"),
    )

    private val NUMBER_WORDS = mapOf(
        "zero" to 0, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6,
        "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12,
        "thirteen" to 13, "fourteen" to 14, "fifteen" to 15, "sixteen" to 16, "seventeen" to 17,
        "eighteen" to 18, "nineteen" to 19, "twenty" to 20, "thirty" to 30, "forty" to 40,
        "fifty" to 50, "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90,
    )

    /** "seven thirty" -> "7 30", "twenty five minutes" -> "25 minutes". */
    internal fun wordsToDigits(text: String): String {
        val out = mutableListOf<String>()
        val tokens = text.split(' ')
        var i = 0
        while (i < tokens.size) {
            val value = NUMBER_WORDS[tokens[i]]
            if (value != null) {
                val next = tokens.getOrNull(i + 1)?.let { NUMBER_WORDS[it] }
                if (value >= 20 && value % 10 == 0 && next != null && next in 1..9) {
                    out += (value + next).toString()
                    i += 2
                    continue
                }
                out += value.toString()
            } else {
                out += tokens[i]
            }
            i++
        }
        return out.joinToString(" ")
    }
}
