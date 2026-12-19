package com.example.privateassistance.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.privateassistance.control.AnswerSeeker
import com.example.privateassistance.control.ChatReader
import com.example.privateassistance.control.ElementRef
import com.example.privateassistance.control.PhoneControl
import com.example.privateassistance.control.RiskyActions
import com.example.privateassistance.control.ScreenElement
import com.example.privateassistance.control.ScreenMatch
import com.example.privateassistance.control.ScreenMatcher
import com.example.privateassistance.control.ScreenReader
import com.example.privateassistance.control.ScreenSnapshot
import com.example.privateassistance.control.StepPlanner
import com.example.privateassistance.control.ZenoControlService
import com.example.privateassistance.data.LearnedActionsRepository
import com.example.privateassistance.data.LearnedContactsRepository
import com.example.privateassistance.system.SystemScreens
import com.example.privateassistance.wakeword.WakeWord
import java.util.Calendar
import java.util.Locale

/** Something Zeno does after replying. */
sealed interface Effect {
    /** Opens another app/screen. The overlay closes afterwards, unless [keepListening] keeps a compact bar for follow-ups. */
    data class Launch(val intent: Intent, val keepListening: Boolean = false) : Effect

    /** Acts on the app under Zeno. The overlay first shrinks out of the way, then [ZenoBrain.act] runs it. */
    data class Control(val action: Action, val memo: String) : Effect

    /** The user is finished: close Zeno after the reply. */
    data object Dismiss : Effect
}

data class Choice(val title: String, val detail: String?)

/** A contact Zeno is about to act on, shown on screen so the user can see exactly who. */
data class ContactCard(val name: String, val number: String, val detail: String)

sealed interface ContactAction {
    data object Call : ContactAction
    data class Message(val body: String?, val via: MessageVia = MessageVia.Sms) : ContactAction
    /** Open the chat and read what's on screen. */
    data class ReadChat(val via: MessageVia = MessageVia.WhatsApp) : ContactAction
}

enum class NamePurpose { OpenChat, ReadChat }

/** What Zeno is waiting for after asking a question. [teach] is the unknown phrase being taught, if any. */
sealed interface Pending {
    val teach: String?

    data class ConfirmAction(val action: Action, val appNickname: String?, override val teach: String? = null) : Pending
    data class ChooseMeridiem(val hour: Int, val minute: Int, override val teach: String?) : Pending
    data class ConfirmContact(val spoken: String, val contact: ContactNumber, val action: ContactAction, override val teach: String?) : Pending
    data class ChooseContact(val spoken: String, val options: List<ContactNumber>, val action: ContactAction, override val teach: String?) : Pending
    data class ChooseApp(val spoken: String, val options: List<AppEntry>, override val teach: String?, val inner: String? = null, val seekQuestion: String? = null) : Pending
    /** Zeno asked "whose chat/messages?" and waits for a name. */
    data class AskName(val purpose: NamePurpose, val via: MessageVia, val unreadOnly: Boolean = false, override val teach: String? = null) : Pending
    data class AskAlarmTime(override val teach: String?) : Pending
    data class AskTimerDuration(override val teach: String?) : Pending
    data class AskSeekQuestion(val app: String?, override val teach: String?) : Pending
    /** Several things on screen match; [options] are the resolved actions, [details] say where each one is. */
    data class ChooseTarget(val spoken: String, val options: List<Action>, val details: List<String?>, override val teach: String?) : Pending
    data class Teach(val phrase: String) : Pending { override val teach get() = phrase }
    data class TeachApp(val phrase: String) : Pending { override val teach get() = phrase }
    data class TeachContact(val phrase: String) : Pending { override val teach get() = phrase }

    /** Something was just learned; offers Undo. Only what this turn newly learned is listed. */
    data class JustLearned(
        val phrase: String?,
        val trustKey: String?,
        val appNickname: String?,
        val contactAlias: String?,
    ) : Pending {
        override val teach: String? get() = null
    }
}

data class Turn(
    val reply: String,
    val speech: String = reply,
    val effect: Effect? = null,
    val pending: Pending? = null,
    val choices: List<Choice> = emptyList(),
    val card: ContactCard? = null,
    val permissions: List<String> = emptyList(),
    /** The reply quotes another app's screen, so it must not be written to history. */
    val showsScreen: Boolean = false,
    /** Optional privacy-safe replacement stored in history instead of [reply] (e.g. caught messages). */
    val historySummary: String? = null,
    /** After the launched chat opens, automatically read the chat screen for this contact. */
    val autoReadChatFor: String? = null,
    /** After the launched app opens, tap these labels in order (fresh snapshot before each step). */
    val chainSteps: List<String> = emptyList(),
    val chainGoal: String? = null,
    /** After the launched app opens, quote the on-screen answer to this question. */
    val chainSeek: String? = null,
)

/**
 * Turns what the user said into a reply plus an optional action.
 *
 * Every action is confirmed the first time; once confirmed, its meaning (see [Action.trustKey]) is
 * remembered and later requests that resolve to it run directly. Alarms without AM/PM always ask.
 * Unknown sentences can be taught. Zeno never invents contacts, apps or facts.
 * Call from a background thread: contact and app lookups hit content providers.
 */
class ZenoBrain(
    private val context: Context,
    private val learnedContacts: LearnedContactsRepository,
    private val learned: LearnedActionsRepository,
) {
    private val contacts = ContactResolver(context)
    private val apps = AppCatalog(context)
    private val device = DeviceActions(context)

    /** Set once the user declines the call permission: calls then open the dialer instead. */
    @Volatile var dialFallback = false

    fun prepare() = device.watchTorch()

    fun handle(text: String): Turn {
        learned.phraseFor(text)?.let { return perform(it) }
        return resolve(CommandParser.parse(text), teach = null, raw = text)
    }

    /** Handles a spoken reply while [pending] is outstanding. */
    fun answer(pending: Pending, text: String): Turn {
        if (CommandParser.isStop(text)) return dismiss()
        when (pending) {
            is Pending.JustLearned -> {
                val answer = CommandParser.parseAnswer(text)
                val wantsUndo = answer == Answer.No ||
                    Regex("\\b(undo|wrong|forget that|not that|mistake)\\b").containsMatchIn(CommandParser.normalize(text))
                return if (wantsUndo) undo(pending) else handle(text)
            }
            is Pending.Teach -> {
                // Teaching answers are examples ("call mom"), so don't read words like "call" as yes.
                return when (val answer = CommandParser.parseAnswer(text)) {
                    Answer.No -> cancelled(pending)
                    is Answer.Pick -> teachOption(pending.phrase, answer.index)
                    else -> resolve(CommandParser.parse(text), teach = pending.phrase, raw = text)
                }
            }
            is Pending.TeachApp -> return if (CommandParser.parseAnswer(text) == Answer.No) cancelled(pending) else openApp(text, pending.phrase)
            is Pending.TeachContact -> return if (CommandParser.parseAnswer(text) == Answer.No) cancelled(pending) else contactAction(text, ContactAction.Call, pending.phrase)
            is Pending.AskName -> return nameAnswer(pending, text)
            is Pending.AskAlarmTime -> return alarmTimeAnswer(pending, text)
            is Pending.AskTimerDuration -> return timerDurationAnswer(pending, text)
            is Pending.AskSeekQuestion -> return seekQuestionAnswer(pending, text)
            is Pending.ChooseMeridiem -> CommandParser.parseMeridiem(text)?.let { return alarmWithMeridiem(pending, it) }
            else -> Unit
        }
        val answer = CommandParser.parseAnswer(text)
        if (answer != Answer.No && pending is Pending.ConfirmContact && pending.action is ContactAction.Call &&
            CommandParser.normalize(text) in setOf("call", "call her", "call him", "call them")
        ) {
            return choose(pending, 0)
        }
        return when (answer) {
            Answer.No -> cancelled(pending)
            Answer.Yes -> when {
                // "Scroll right" contains "right"; treat any runnable command as a fresh command instead of confirming.
                (pending is Pending.ConfirmAction || pending is Pending.ConfirmContact) &&
                    CommandParser.parse(text) !is Command.Unknown -> handle(text)
                pending is Pending.ConfirmAction || pending is Pending.ConfirmContact -> choose(pending, 0)
                else -> repeatQuestion(pending)
            }
            is Answer.Pick -> choose(pending, answer.index)
            is Answer.Other -> otherAnswer(pending, answer.text, text)
        }
    }

    /** Handles a tapped choice (or a spoken "first/second"). */
    fun choose(pending: Pending, index: Int): Turn = when (pending) {
        is Pending.ConfirmAction -> if (index == 0) confirmed(pending.action, pending.appNickname, pending.teach) else cancelled(pending)
        is Pending.ChooseMeridiem -> when (index) {
            0 -> alarmWithMeridiem(pending, Meridiem.AM)
            1 -> alarmWithMeridiem(pending, Meridiem.PM)
            else -> cancelled(pending)
        }
        is Pending.ConfirmContact -> if (index == 0) {
            confirmedContact(pending.spoken, pending.contact.name, pending.contact.number, pending.action, pending.teach)
        } else {
            cancelled(pending)
        }
        is Pending.ChooseContact -> pending.options.getOrNull(index)?.let {
            confirmedContact(pending.spoken, it.name, it.number, pending.action, pending.teach)
        } ?: repeatQuestion(pending)
        is Pending.ChooseApp -> pending.options.getOrNull(index)?.let {
            val inner = pending.inner
            val seekQuestion = pending.seekQuestion
            when {
                seekQuestion != null -> confirmed(Action.SeekInApp(it, seekQuestion), pending.spoken, pending.teach)
                inner != null -> confirmed(Action.OpenInAppSteps(it, AppRoutes.stepsFor(it.label, inner), AppRoutes.goalFor(inner)), pending.spoken, pending.teach)
                else -> confirmed(Action.LaunchApp(it), pending.spoken, pending.teach)
            }
        } ?: repeatQuestion(pending)
        // Picking one counts as confirming it, except for irreversible taps.
        is Pending.ChooseTarget -> pending.options.getOrNull(index)?.let {
            if (it.alwaysConfirm) askRisky(it) else confirmed(it, null, pending.teach)
        } ?: repeatQuestion(pending)
        is Pending.Teach -> teachOption(pending.phrase, index)
        is Pending.TeachApp, is Pending.TeachContact, is Pending.AskName,
        is Pending.AskAlarmTime, is Pending.AskTimerDuration, is Pending.AskSeekQuestion -> repeatQuestion(pending)
        is Pending.JustLearned -> if (index == 0) undo(pending) else Turn("")
    }

    private fun undo(pending: Pending.JustLearned): Turn {
        pending.phrase?.let(learned::forgetPhrase)
        pending.trustKey?.let(learned::forgetTrusted)
        pending.appNickname?.let(learned::forgetApp)
        pending.contactAlias?.let(learnedContacts::remove)
        val what = pending.phrase?.let { "\"$it\"" } ?: "that"
        return Turn("Undone. I've forgotten $what, so I'll ask again next time.", speech = "Undone.")
    }

    fun choicesFor(pending: Pending): List<Choice> = when (pending) {
        is Pending.ConfirmAction -> listOf(Choice("Yes", null), Choice("Cancel", null))
        is Pending.ChooseMeridiem -> listOf(
            Choice(formatClock(if (pending.hour == 12) 0 else pending.hour, pending.minute), null),
            Choice(formatClock(if (pending.hour == 12) 12 else pending.hour + 12, pending.minute), null),
            Choice("Cancel", null),
        )
        is Pending.ConfirmContact -> listOf(Choice(verb(pending.action), null), Choice("Cancel", null))
        is Pending.ChooseContact -> pending.options.map { Choice(it.name, "${it.typeLabel} · ${formatNumber(it.number)}") }
        is Pending.ChooseApp -> pending.options.map { Choice(it.label, it.packageName) }
        is Pending.ChooseTarget -> pending.options.mapIndexed { i, a -> Choice(targetName(a), pending.details.getOrNull(i)) }
        is Pending.Teach -> TEACH_OPTIONS.map { Choice(it.title, it.detail) }
        is Pending.TeachApp, is Pending.TeachContact, is Pending.AskName,
        is Pending.AskAlarmTime, is Pending.AskTimerDuration, is Pending.AskSeekQuestion -> emptyList()
        is Pending.JustLearned -> listOf(Choice("Undo", null))
    }

    // ---- Resolution ----

    private fun resolve(command: Command, teach: String?, raw: String): Turn = when (command) {
        is Command.TellTime -> offer(Action.Info(InfoKind.Time), teach)
        is Command.TellDate -> offer(Action.Info(InfoKind.Date), teach)
        is Command.TellBattery -> offer(Action.Info(InfoKind.Battery), teach)
        is Command.Help -> offer(Action.Info(InfoKind.Help), teach)
        is Command.SetAlarm -> alarm(command, teach)
        is Command.SetTimer -> command.seconds?.let { offer(Action.Timer(it), teach) }
            ?: Turn("How long should the timer be?", pending = Pending.AskTimerDuration(teach))
        is Command.Flashlight -> if (device.hasFlashlight()) {
            offer(Action.Flash(command.state), teach)
        } else {
            Turn("This phone doesn't have a flashlight I can control.")
        }
        is Command.Volume -> offer(Action.Volume(command.action, command.percent), teach)
        is Command.OpenSettings -> offer(Action.Panel(command.panel), teach)
        is Command.TakePhoto -> offer(Action.Camera(video = false), teach)
        is Command.RecordVideo -> offer(Action.Camera(video = true), teach)
        is Command.OpenApp -> openApp(command.name, teach)
        is Command.OpenInApp -> openInApp(command.appName, command.innerLabel, teach)
        is Command.Sleep -> sleep()
        is Command.Call -> contactAction(command.target, ContactAction.Call, teach)
        is Command.Message -> contactAction(command.target, ContactAction.Message(command.body, command.via), teach)
        is Command.ReadMessages -> readMessages(command, teach)
        is Command.Seek -> seek(command, teach)
        is Command.Navigate -> offer(Action.Navigate(command.destination), teach)
        is Command.WebSearch -> offer(Action.Search(command.query), teach)
        is Command.PlayMedia -> offer(Action.Play(command.query), teach)
        is Command.Scroll -> withPhone { offer(Action.Scroll(command.direction), teach) }
        is Command.Global -> withPhone { offer(Action.Nav(command.nav), teach) }
        is Command.ReadScreen -> withPhone { offer(Action.ReadScreen, teach) }
        is Command.Tap -> onScreen { tapCommand(it, command, teach) }
        is Command.TypeText -> onScreen { typeCommand(it, command, teach) }
        is Command.ClearText -> onScreen { snapshot ->
            onField(snapshot, null, teach) { field ->
                if (field.typedText == null) null else Action.ClearText(ElementRef.of(snapshot, field), fieldName(snapshot, field))
            }
        }
        is Command.PressKey -> onScreen { snapshot ->
            onField(snapshot, null, teach) { field ->
                val search = command.key == EditorKey.Search || command.key == EditorKey.Go || ScreenMatcher.isSearchField(snapshot, field)
                Action.PressEnter(
                    key = command.key,
                    field = ElementRef.of(snapshot, field),
                    fieldLabel = fieldName(snapshot, field),
                    risky = command.key == EditorKey.Send || !search,
                    readBack = field.typedText,
                )
            }
        }
        is Command.Stop -> dismiss()
        is Command.Unknown -> if (teach == null) startTeaching(raw) else Turn(
            "I still didn't understand that. Tap one of the options, or say something like \"turn on the flashlight\".",
            speech = "I still didn't get that. Tap an option.",
            pending = Pending.Teach(teach),
            choices = TEACH_OPTIONS.map { Choice(it.title, it.detail) },
        )
    }

    /** Runs [action] directly if trusted (or being taught), otherwise asks once. */
    private fun offer(action: Action, teach: String?, appNickname: String? = null): Turn {
        if (action.alwaysConfirm) return askRisky(action)
        if (teach != null) return confirmed(action, appNickname, teach)
        if (learned.isTrusted(action)) {
            if (appNickname != null && action is Action.LaunchApp) learned.rememberApp(appNickname, action.app)
            return perform(action)
        }
        val pending = Pending.ConfirmAction(action, appNickname)
        return Turn(
            reply = "${action.describe()}?",
            speech = "${action.describe()}? Say yes to confirm.",
            pending = pending,
            choices = choicesFor(pending),
            card = cardFor(action),
        )
    }

    private fun cardFor(action: Action): ContactCard? = when (action) {
        is Action.CallNumber -> ContactCard(action.name, formatNumber(action.number), if (!hasCallPermission() && dialFallback) "Dialer" else "Call")
        is Action.MessageNumber -> ContactCard(action.name, formatNumber(action.number), "Message")
        is Action.WhatsAppChat -> ContactCard(action.name, formatNumber(action.number), "WhatsApp")
        else -> null
    }

    private fun confirmed(action: Action, appNickname: String?, teach: String?): Turn {
        // Irreversible actions are confirmed every time, so a yes never turns into trust.
        if (action.alwaysConfirm) return perform(action)
        val newTrust = !learned.isTrusted(action)
        val newNickname = appNickname != null && action is Action.LaunchApp && learned.appFor(appNickname) == null
        learned.trust(action)
        if (appNickname != null && action is Action.LaunchApp) learned.rememberApp(appNickname, action.app)
        val learnPhrase = teach != null && action.learnable
        val memo = when {
            learnPhrase -> {
                learned.teach(teach!!, action)
                " Learned: \"$teach\" now means ${action.describe().replaceFirstChar { it.lowercase() }}."
            }
            teach != null -> ""
            action is Action.Tap -> " From now on I'll tap without asking, except for anything that sends, pays, installs or deletes."
            else -> " I won't ask again for this."
        }
        return withUndo(
            perform(action, memo),
            Pending.JustLearned(
                phrase = teach?.takeIf { learnPhrase }?.let { NameMatcher.normalize(it) },
                trustKey = action.trustKey.takeIf { newTrust },
                appNickname = appNickname?.let { NameMatcher.normalize(it) }.takeIf { newNickname },
                contactAlias = null,
            ),
        )
    }

    /** Offers Undo on a turn that just learned something, unless the turn already needs something else. */
    private fun withUndo(turn: Turn, learnedNow: Pending.JustLearned): Turn {
        val nothingNew = learnedNow.phrase == null && learnedNow.trustKey == null &&
            learnedNow.appNickname == null && learnedNow.contactAlias == null
        if (nothingNew || turn.pending != null || turn.permissions.isNotEmpty()) return turn
        return turn.copy(pending = learnedNow, choices = choicesFor(learnedNow))
    }

    private fun cancelled(pending: Pending) =
        Turn(if (pending.teach != null) "Okay, I won't learn that." else "Okay, cancelled.")

    private fun repeatQuestion(pending: Pending): Turn {
        val question = when (pending) {
            is Pending.ConfirmAction, is Pending.ConfirmContact -> "Please say yes or no, or tap a button."
            is Pending.ChooseMeridiem -> "Morning or evening? Say AM or PM."
            is Pending.TeachApp -> "Which app? Say its name."
            is Pending.TeachContact -> "Who should I call? Say their name."
            is Pending.AskName -> when (pending.purpose) {
                NamePurpose.OpenChat -> "Whose chat should I open? Say their name."
                NamePurpose.ReadChat -> "Whose messages should I read? Say their name."
            }
            is Pending.AskAlarmTime -> "What time should I set the alarm for?"
            is Pending.AskTimerDuration -> "How long should the timer be? Say something like 5 minutes."
            is Pending.AskSeekQuestion -> "What should I look for?"
            else -> "Please say first, second, or tap one."
        }
        return Turn(question, pending = pending, choices = choicesFor(pending), card = (pending as? Pending.ConfirmContact)?.let {
            ContactCard(it.contact.name, formatNumber(it.contact.number), it.contact.typeLabel)
        })
    }

    private fun otherAnswer(pending: Pending, normalized: String, raw: String): Turn {
        when (pending) {
            is Pending.ChooseContact -> {
                val idx = pending.options.indexOfFirst { NameMatcher.score(normalized, it.name) >= 85 }
                if (idx >= 0) return choose(pending, idx)
            }
            is Pending.ChooseApp -> {
                val idx = pending.options.indexOfFirst { NameMatcher.normalize(it.label) == normalized }
                if (idx >= 0) return choose(pending, idx)
            }
            is Pending.ChooseTarget -> {
                val idx = pending.options.indexOfFirst { ScreenMatcher.score(normalized, targetName(it)) >= 85 }
                if (idx >= 0) return choose(pending, idx)
            }
            else -> Unit
        }
        val fresh = CommandParser.parse(raw)
        if (fresh !is Command.Unknown) return handle(raw)
        return repeatQuestion(pending)
    }

    // ---- Teaching ----

    private fun startTeaching(phrase: String): Turn {
        val pending = Pending.Teach(CommandParser.normalize(phrase).ifBlank { phrase })
        return Turn(
            reply = "I don't know what \"${pending.phrase}\" means yet. Tap what it should do, or say it another way, and I'll remember.",
            speech = "I don't know that one yet. Tap what it should do, and I'll remember it.",
            pending = pending,
            choices = choicesFor(pending),
        )
    }

    private fun teachOption(phrase: String, index: Int): Turn {
        val option = TEACH_OPTIONS.getOrNull(index) ?: return repeatQuestion(Pending.Teach(phrase))
        return when (option.kind) {
            TeachKind.Action -> confirmed(option.action!!, null, phrase)
            TeachKind.App -> Turn("Which app should \"$phrase\" open? Say its name.", pending = Pending.TeachApp(phrase))
            TeachKind.Contact -> Turn("Who should \"$phrase\" call? Say their name.", pending = Pending.TeachContact(phrase))
        }
    }

    // ---- Apps ----

    private fun openApp(name: String, teach: String?): Turn {
        val n = NameMatcher.normalize(name)
        when (n) {
            "camera" -> return offer(Action.Camera(video = false), teach)
            "settings", "phone settings" -> return offer(Action.Panel(SettingsPanel.Settings), teach)
        }
        learned.appFor(n)?.let { return offer(Action.LaunchApp(it), teach) }
        var matches = apps.find(n)
        var embeddedInner: String? = null
        if (matches.isEmpty()) {
            val emb = apps.findEmbedded(name)
            if (emb != null) {
                matches = listOf(emb)
                var inner = n.replace(NameMatcher.normalize(emb.label), "").trim()
                inner = inner.replace(Regex("\\b(in|inside|on|of|which|is|the|app|application)\\b"), " ").replace(Regex("\\s+"), " ").trim()
                if (inner.isBlank()) inner = "chat"
                embeddedInner = inner
            }
        }
        if (matches.isEmpty()) {
            return if (teach != null) {
                Turn("I couldn't find an app called $name. Say the app's name again.", pending = Pending.TeachApp(teach))
            } else {
                Turn("I couldn't find an app called $name on this phone.")
            }
        }
        return when {
            matches.size == 1 -> {
                val matched = matches.single()
                if (embeddedInner != null) {
                    val goal = AppRoutes.goalFor(embeddedInner)
                    offer(Action.OpenInAppSteps(matched, AppRoutes.stepsFor(matched.label, embeddedInner), goal), teach)
                } else {
                    offer(Action.LaunchApp(matched), teach, appNickname = n)
                }
            }
            else -> {
                val pending = Pending.ChooseApp(n, matches.take(4), teach)
                Turn("I found ${pending.options.size} apps matching $name. Which one?", pending = pending, choices = choicesFor(pending))
            }
        }
    }

    private fun openInApp(appName: String, innerLabel: String, teach: String?): Turn {
        val n = NameMatcher.normalize(appName)
        val remembered = learned.appFor(n)
        val emb = if (remembered == null) apps.findEmbedded(appName) else null
        val direct = when {
            remembered != null -> listOf(remembered)
            emb != null -> listOf(emb)
            else -> apps.find(appName)
        }
        if (direct.isEmpty()) {
            return if (teach != null) {
                Turn("I couldn't find an app called $appName. Say the app's name again.", pending = Pending.TeachApp(teach))
            } else {
                Turn("I couldn't find an app called $appName on this phone.")
            }
        }
        if (direct.size == 1) {
            val app = direct.single()
            val goal = AppRoutes.goalFor(innerLabel)
            // Screen-aware plan (e.g. Reddit chat = inbox, then chat), run after the app opens.
            return offer(Action.OpenInAppSteps(app, AppRoutes.stepsFor(app.label, innerLabel), goal), teach)
        }
        val pending = Pending.ChooseApp(appName, direct.take(4), teach, inner = innerLabel)
        return Turn("I found ${pending.options.size} apps matching $appName. Which one?", pending = pending, choices = choicesFor(pending))
    }

    /** "Go to the Airtel app and tell me data left": finds the app, then quotes the answer on screen. */
    private fun seek(command: Command.Seek, teach: String?): Turn {
        val question = command.question.trim()
        if (question.isEmpty()) return Turn("What should I look for?", pending = Pending.AskSeekQuestion(command.app, teach))
        val wanted = command.app?.trim().orEmpty()
        if (wanted.isEmpty()) return offer(Action.SeekInApp(null, question), teach)
        learned.appFor(NameMatcher.normalize(wanted))?.let { return offer(Action.SeekInApp(it, question), teach) }
        val matches = apps.find(wanted).ifEmpty { listOfNotNull(apps.findEmbedded(wanted)) }
        if (matches.isEmpty()) {
            return if (teach != null) {
                Turn("I couldn't find an app called $wanted. Say the app's name again.", pending = Pending.TeachApp(teach))
            } else {
                Turn("I couldn't find an app called $wanted on this phone.")
            }
        }
        if (matches.size == 1) return offer(Action.SeekInApp(matches.single(), question), teach)
        val pending = Pending.ChooseApp(wanted, matches.take(4), teach, seekQuestion = question)
        return Turn("I found ${pending.options.size} apps matching $wanted. Which one?", pending = pending, choices = choicesFor(pending))
    }

    private fun sleep(): Turn {
        val reply = if (WakeWord.wanted(context)) {
            "Sleeping. Zeno is closed — say Hey Zeno when you need me."
        } else {
            "Sleeping. Zeno is closed."
        }
        return Turn(reply, speech = "Sleeping.", effect = Effect.Dismiss)
    }

    // ---- Contacts ----

    private fun contactAction(target: String, action: ContactAction, teach: String?): Turn {
        // "open chat" with no name: ask who instead of searching apps. A chat is never an app.
        if (target.isBlank()) {
            return when (action) {
                is ContactAction.ReadChat -> Turn(
                    "Whose messages should I read? Say their name.",
                    pending = Pending.AskName(NamePurpose.ReadChat, action.via, teach = teach),
                )
                is ContactAction.Message -> Turn(
                    "Whose chat should I open? Say their name.",
                    pending = Pending.AskName(NamePurpose.OpenChat, action.via, teach = teach),
                )
                else -> Turn("Who should I call? Say their name.", pending = Pending.TeachContact(teach ?: target))
            }
        }
        if (action is ContactAction.ReadChat) return readChatFor(target, action.via, teach)
        val digits = target.filter { it.isDigit() }
        if (digits.length >= 3 && target.all { it.isDigit() || it == '+' || it == ' ' }) {
            val number = target.filter { it.isDigit() || it == '+' }
            val resolved = when (action) {
                ContactAction.Call -> Action.CallNumber(formatNumber(number), number)
                is ContactAction.Message -> if (action.via == MessageVia.WhatsApp) {
                    Action.WhatsAppChat(formatNumber(number), number, action.body)
                } else {
                    Action.MessageNumber(formatNumber(number), number, action.body)
                }
                is ContactAction.ReadChat -> return readChatFor(target, action.via, teach)
            }
            return offer(resolved, teach)
        }

        learnedContacts.find(target)?.let { known ->
            return if (teach != null) {
                confirmedContact(target, known.name, known.number, action, teach)
            } else {
                offer(contactActionFor(known.name, known.number, action), teach = null)
            }
        }

        if (!contacts.hasPermission()) {
            return Turn(
                reply = "I need access to your contacts to find ${displayName(target)}.",
                permissions = listOf(Manifest.permission.READ_CONTACTS),
            )
        }

        val matches = contacts.find(target)
        return when {
            matches.isEmpty() -> Turn(
                "I couldn't find ${displayName(target)} in your contacts. Add them as a nickname in Contacts, then try again.",
                speech = "I couldn't find ${displayName(target)} in your contacts.",
                pending = teach?.let { Pending.TeachContact(it) },
            )
            matches.size == 1 -> {
                val c = matches.single()
                val pending = Pending.ConfirmContact(target, c, action, teach)
                Turn(
                    reply = "Is ${displayName(target)} ${c.name}, ${c.typeLabel.lowercase(Locale.getDefault())} ${formatNumber(c.number)}?",
                    speech = "Is ${displayName(target)} ${c.name}, ${c.typeLabel.lowercase(Locale.getDefault())}? Say yes to ${verb(action).lowercase()}.",
                    pending = pending,
                    card = ContactCard(c.name, formatNumber(c.number), c.typeLabel),
                    choices = choicesFor(pending),
                )
            }
            else -> {
                val pending = Pending.ChooseContact(target, matches.take(4), action, teach)
                Turn(
                    reply = "I found ${pending.options.size} matches for ${displayName(target)}. Which one?",
                    speech = "I found ${pending.options.size} matches. Which one? Say first, second, or tap it.",
                    pending = pending,
                    choices = choicesFor(pending),
                )
            }
        }
    }

    private fun confirmedContact(spoken: String, name: String, number: String, action: ContactAction, teach: String?): Turn {
        val alias = LearnedContactsRepository.normalizeAlias(spoken)
        val newAlias = learnedContacts.find(spoken) == null
        learnedContacts.save(spoken, name, number)
        if (action is ContactAction.ReadChat) {
            val memo = if (newAlias) " I'll remember that ${displayName(spoken)} is $name." else ""
            return withUndo(
                openChatAndRead(name, number, action.via, memo),
                Pending.JustLearned(
                    phrase = null,
                    trustKey = null,
                    appNickname = null,
                    contactAlias = alias.takeIf { newAlias },
                ),
            )
        }
        val resolved = contactActionFor(name, number, action)
        val newTrust = !learned.isTrusted(resolved)
        learned.trust(resolved)
        val memo = if (teach != null) {
            learned.teach(teach, resolved)
            " Learned: \"$teach\" now means ${resolved.describe().replaceFirstChar { it.lowercase() }}."
        } else {
            " I'll remember that ${displayName(spoken)} is $name."
        }
        return withUndo(
            perform(resolved, memo),
            Pending.JustLearned(
                phrase = teach?.let { NameMatcher.normalize(it) },
                trustKey = resolved.trustKey.takeIf { newTrust },
                appNickname = null,
                contactAlias = alias.takeIf { newAlias },
            ),
        )
    }

    private fun contactActionFor(name: String, number: String, action: ContactAction): Action = when (action) {
        ContactAction.Call -> Action.CallNumber(name, number)
        is ContactAction.Message -> if (action.via == MessageVia.WhatsApp) {
            Action.WhatsAppChat(name, number, action.body)
        } else {
            Action.MessageNumber(name, number, action.body)
        }
        // Reads open the chat directly (openChatAndRead); never stored as a trusted action.
        is ContactAction.ReadChat -> throw IllegalStateException("ReadChat opens directly via openChatAndRead")
    }

    /** Answers "whose chat?" after Zeno asked for a name. A name is not a yes/no answer. */
    private fun nameAnswer(pending: Pending.AskName, text: String): Turn {
        val answer = CommandParser.parseAnswer(text)
        if (answer == Answer.No) return cancelled(pending)
        if (answer is Answer.Pick) return repeatQuestion(pending)
        // The user may have said a fresh command instead ("open whatsapp", "read my messages").
        val fresh = CommandParser.parse(text)
        if (fresh !is Command.Unknown) return handle(text)
        var name = CommandParser.normalize(text)
            .removePrefix("it's ").removePrefix("its ").removePrefix("it is ").trim()
        if (answer == Answer.Yes) {
            name = name.replace(Regex("^(yes|yeah|yep|yup|sure|ok|okay)[, ]+"), "").trim()
        }
        if (name.isEmpty()) return repeatQuestion(pending)
        return when (pending.purpose) {
            NamePurpose.OpenChat -> contactAction(name, ContactAction.Message(null, pending.via), pending.teach)
            NamePurpose.ReadChat -> readChatFor(name, pending.via, pending.teach)
        }
    }

    /** Opens a WhatsApp chat by number. WhatsApp never opens chats by name, so callers resolve first. */
    private fun openWhatsAppChat(action: Action.WhatsAppChat, memo: String = ""): Turn {
        val digits = device.whatsappDigits(action.number)
        val installed = device.installedWhatsAppPackages()
        val card = ContactCard(action.name, formatNumber(action.number), "WhatsApp")
        if (digits == null) return Turn("The number I have for ${action.name} doesn't work with WhatsApp.", card = card)
        if (installed.isEmpty()) {
            return Turn(
                reply = "WhatsApp isn't installed, so I can't open that chat. Say \"message ${action.name}\" and I'll open it by SMS instead.",
                speech = "WhatsApp isn't installed. I can open it by SMS instead.",
                card = card,
            )
        }
        val appLabel = if (installed.first() == DeviceActions.WHATSAPP_BUSINESS) "WhatsApp Business" else "WhatsApp"
        // Prefilled text still needs a tap on send: Zeno never sends silently.
        val ready = if (!action.body.isNullOrBlank()) " Your text is ready — tap send." else ""
        return launch(
            "Opening ${action.name} in $appLabel.$ready$memo",
            device.whatsappChatIntent(digits, action.body, installed.first()),
            keepListening = phone() != null,
        ).copy(card = card)
    }

    // ---- Reading messages aloud ----

    private fun readMessages(command: Command.ReadMessages, teach: String?): Turn {
        ZenoNotifications.restoreIfNeeded(context)
        if (command.target != null) {
            if (command.unreadOnly) {
                val cutoff = System.currentTimeMillis() - UNREAD_WINDOW_MS
                val cached = ZenoNotifications.forSender(command.target).filter { it.unread && it.at >= cutoff }.takeLast(5)
                if (cached.isNotEmpty()) {
                    val lines = cached.map { "${it.sender}: ${it.text}" }
                    val reply = "New messages from ${displayName(command.target)}: " + lines.joinToString(" · ")
                    val say = cached.takeLast(3).joinToString(", ") { "${it.sender} says ${it.text}" }
                    return Turn(
                        reply,
                        speech = com.example.privateassistance.control.ScreenReader.speakable(say),
                        showsScreen = false,
                        historySummary = "Read WhatsApp messages · message contents are never saved",
                    )
                }
            }
            return readChatFor(command.target, command.via ?: MessageVia.WhatsApp, teach)
        }
        val messages = if (command.unreadOnly) {
            ZenoNotifications.unreadSince(System.currentTimeMillis() - UNREAD_WINDOW_MS).takeLast(8)
        } else {
            ZenoNotifications.recent(5)
        }
        if (messages.isEmpty()) {
            if (!notificationAccessEnabled()) {
                return Turn(
                    reply = "To read new messages aloud, give Zeno notification access first: I'm opening the settings. Turn on \"Zeno\" there, then ask me again.",
                    speech = "Give Zeno notification access first, then ask me again.",
                    effect = Effect.Launch(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS.let {
                        android.content.Intent(it)
                    }),
                )
            }
            val empty = if (command.unreadOnly) {
                "No new WhatsApp messages since I started listening. I only catch messages that arrive after notification access is on."
            } else {
                "I haven't caught any WhatsApp messages yet. I only hear messages that arrive after notification access is on."
            }
            return Turn(
                reply = "$empty Whose chat should I open and read instead? Say a name, like \"Mom\".",
                speech = "No messages caught yet. Whose chat should I open and read?",
                pending = Pending.AskName(NamePurpose.ReadChat, command.via ?: MessageVia.WhatsApp),
            )
        }
        val lines = messages.map { "${it.sender}: ${it.text}" }
        val reply = (if (command.unreadOnly) "New messages: " else "Latest messages: ") + lines.joinToString(" · ")
        val say = messages.takeLast(3).joinToString(", ") { "${it.sender} says ${it.text}" }
        return Turn(
            reply,
            speech = com.example.privateassistance.control.ScreenReader.speakable(say),
            showsScreen = false,
            historySummary = "Read WhatsApp messages · message contents are never saved",
        )
    }

    /** Opens one person's chat and reads what's on screen: the only way to read older chats. */
    private fun readChatFor(target: String, via: MessageVia, teach: String?): Turn {
        if (target.isBlank()) {
            return Turn(
                "Whose messages should I read? Say their name.",
                pending = Pending.AskName(NamePurpose.ReadChat, via, teach = teach),
            )
        }
        val digits = target.filter { it.isDigit() }
        if (digits.length >= 3 && target.all { it.isDigit() || it == '+' || it == ' ' }) {
            return openChatAndRead(formatNumber(target), target.filter { it.isDigit() || it == '+' }, via, "")
        }
        learnedContacts.find(target)?.let { known ->
            return openChatAndRead(known.name, known.number, via, "")
        }
        if (!contacts.hasPermission()) {
            return Turn(
                reply = "I need access to your contacts to find ${displayName(target)}.",
                permissions = listOf(android.Manifest.permission.READ_CONTACTS),
            )
        }
        val matches = contacts.find(target)
        return when {
            matches.isEmpty() -> Turn(
                "I couldn't find ${displayName(target)} in your contacts. Add them to your contacts first, then say \"read messages from ${displayName(target)}\" again.",
                speech = "I couldn't find ${displayName(target)} in your contacts.",
            )
            matches.size == 1 -> {
                val c = matches.single()
                val pending = Pending.ConfirmContact(target, c, ContactAction.ReadChat(via), teach)
                Turn(
                    reply = "Open ${c.name}'s chat and read it?",
                    speech = "Open ${c.name}'s chat and read it? Say yes.",
                    pending = pending,
                    card = ContactCard(c.name, formatNumber(c.number), c.typeLabel),
                    choices = choicesFor(pending),
                )
            }
            else -> {
                val pending = Pending.ChooseContact(target, matches.take(4), ContactAction.ReadChat(via), teach)
                Turn(
                    reply = "I found ${pending.options.size} matches for ${displayName(target)}. Whose messages?",
                    speech = "I found ${pending.options.size} matches. Whose messages? Say first, second, or tap one.",
                    pending = pending,
                    choices = choicesFor(pending),
                )
            }
        }
    }

    /** Launches the chat, keeps listening, and reads the open chat screen once it appears. */
    private fun openChatAndRead(name: String, number: String, via: MessageVia, memo: String): Turn {
        val card = ContactCard(name, formatNumber(number), if (via == MessageVia.WhatsApp) "WhatsApp" else "Message")
        val intent = if (via == MessageVia.WhatsApp) {
            val digits = device.whatsappDigits(number)
            val installed = device.installedWhatsAppPackages()
            if (digits != null && installed.isNotEmpty()) {
                device.whatsappChatIntent(digits, null, installed.first())
            } else {
                device.messageIntent(number, null)
            }
        } else {
            device.messageIntent(number, null)
        }
        if (phone() == null) {
            return Turn(
                reply = "Opening $name's chat.$memo Switch on phone control in Accessibility if you want me to read it aloud.",
                speech = "Opening $name's chat.",
                effect = Effect.Launch(intent, keepListening = false),
                card = card,
            )
        }
        return Turn(
            reply = "Opening $name's chat. I'll read what's on screen.$memo",
            speech = "Opening $name's chat. I'll read it now.",
            effect = Effect.Launch(intent, keepListening = true),
            card = card,
            autoReadChatFor = name,
        )
    }

    /**
     * Read-only hunt for a quoted answer: snapshots, quotes the best on-screen hit, else
     * scrolls for more, else reports what is actually visible. Never invents numbers.
     */
    private fun seekNow(phone: PhoneControl, action: Action.SeekInApp, cancelled: () -> Boolean = { false }): Turn {
        val where = action.app?.label ?: "here"
        repeat(4) { round ->
            if (cancelled()) return Turn("")
            val snapshot = phone.snapshot() ?: return noScreen()
            AnswerSeeker.bestAnswer(snapshot, action.question)?.let { hit ->
                val say = ScreenReader.speakable(hit)
                return Turn("Found it: \u201c$hit\u201d.", speech = "Found it: $say.", showsScreen = true)
            }
            if (round == 3 || cancelled()) return@repeat
            val before = snapshot
            if (!phone.scroll(before, ScrollDirection.Down)) return@repeat
            phone.settle()
            if (cancelled()) return Turn("")
            val after = phone.snapshot() ?: return noScreen()
            if (after.signature() == before.signature()) return@repeat
        }
        if (cancelled()) return Turn("")
        val summary = phone.snapshot()?.let { ScreenReader.summarize(it) }
        return if (summary != null) {
            Turn(
                "I couldn't find that in $where. ${summary.reply}",
                speech = ScreenReader.speakable("I couldn't find that. ${summary.speech}"),
                showsScreen = true,
            )
        } else {
            noScreen()
        }
    }

    private fun notificationAccessEnabled(): Boolean = try {
        androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    } catch (_: Exception) {
        false
    }

    // ---- Alarms ----

    private fun alarm(command: Command.SetAlarm, teach: String?): Turn {
        val hour = command.hour ?: return Turn("What time should I set the alarm for?", pending = Pending.AskAlarmTime(teach))
        if (command.meridiem == null && hour in 1..12) {
            // AM/PM was not said: always ask, even when alarms are trusted.
            val pending = Pending.ChooseMeridiem(hour, command.minute, teach)
            return Turn(
                reply = "${formatClockRaw(hour, command.minute)} in the morning or the evening?",
                speech = "Morning or evening?",
                pending = pending,
                choices = choicesFor(pending),
            )
        }
        val hour24 = DeviceActions.resolveAlarmHour(hour, command.minute, command.meridiem, Calendar.getInstance())
        return offer(Action.Alarm(hour24, command.minute, formatClock(hour24, command.minute)), teach)
    }

    private fun alarmTimeAnswer(pending: Pending.AskAlarmTime, text: String): Turn {
        if (CommandParser.parseAnswer(text) == Answer.No) return cancelled(pending)
        val normalized = CommandParser.normalize(text)
        CommandParser.parseClockTime(normalized)?.let { (hour, minute, clockMeridiem) ->
            val meridiem = clockMeridiem ?: CommandParser.parseMeridiem(normalized)
            return alarm(Command.SetAlarm(hour, minute, meridiem), pending.teach)
        }
        val fresh = CommandParser.parse(text)
        if (fresh !is Command.Unknown) return handle(text)
        return repeatQuestion(pending)
    }

    private fun timerDurationAnswer(pending: Pending.AskTimerDuration, text: String): Turn {
        if (CommandParser.parseAnswer(text) == Answer.No) return cancelled(pending)
        val normalized = CommandParser.normalize(text)
        CommandParser.parseDurationSeconds(normalized)?.let { seconds ->
            return offer(Action.Timer(seconds), pending.teach)
        }
        val fresh = CommandParser.parse(text)
        if (fresh !is Command.Unknown) return handle(text)
        return repeatQuestion(pending)
    }

    private fun seekQuestionAnswer(pending: Pending.AskSeekQuestion, text: String): Turn {
        if (CommandParser.parseAnswer(text) == Answer.No) return cancelled(pending)
        val fresh = CommandParser.parse(text)
        if (fresh !is Command.Unknown) return handle(text)
        val q = CommandParser.normalize(text)
        if (q.isBlank()) return repeatQuestion(pending)
        return seek(Command.Seek(pending.app, q), pending.teach)
    }

    private fun alarmWithMeridiem(pending: Pending.ChooseMeridiem, meridiem: Meridiem): Turn {
        val hour24 = DeviceActions.resolveAlarmHour(pending.hour, pending.minute, meridiem, Calendar.getInstance())
        // Picking the exact time is itself the confirmation.
        return confirmed(Action.Alarm(hour24, pending.minute, formatClock(hour24, pending.minute)), null, pending.teach)
    }

    // ---- Execution ----

    private fun perform(action: Action, memo: String = ""): Turn = when (action) {
        is Action.Info -> when (action.kind) {
            InfoKind.Time -> Turn("It's ${device.timeText()}.$memo", speech = "It's ${device.timeText()}.")
            InfoKind.Date -> Turn("Today is ${device.dateText()}.$memo", speech = "Today is ${device.dateText()}.")
            InfoKind.Battery -> device.batteryPercent()?.let { pct ->
                val charging = if (device.isCharging()) " and charging" else ""
                Turn("Battery is at $pct percent$charging.$memo", speech = "Battery is at $pct percent$charging.")
            } ?: Turn("I couldn't read the battery level.")
            InfoKind.Help -> Turn(
                reply = "I can set alarms and timers, call or message your contacts, open apps including WhatsApp chats " +
                    "(\"open chat with Mom on WhatsApp\"), read new WhatsApp messages aloud (\"read my unread messages\") " +
                    "or open one chat and read it (\"read messages from Mom\"), open things inside apps " +
                    "(\"open chat in Reddit\" taps inbox, then chat), take photos, " +
                    "turn the flashlight on or off, change the volume, open Wi-Fi, Bluetooth and other settings, " +
                    "give directions, search the web, play music, and tell you the time, date and battery level. " +
                    "With phone control on, I can use any app for you: \"tap Wi-Fi\", \"tap the second result\", " +
                    "\"type hello\", \"press enter\", \"scroll down\", \"go back\", \"go home\", \"open notifications\" " +
                    "or \"read the screen\". Say \"stop\" when you're done. " +
                    "I always ask before anything that sends, posts, pays, installs or deletes. " +
                    "If I don't understand something, you can teach me.$memo",
                speech = "I can set alarms and timers, call or message contacts, open apps, and with phone control I can tap, type and scroll in any app. The full list is on screen.",
            )
        }
        is Action.Flash -> device.setFlashlight(action.state)?.let { on ->
            Turn("Flashlight ${if (on) "on" else "off"}.$memo", speech = "Flashlight ${if (on) "on" else "off"}.")
        } ?: Turn("I couldn't switch the flashlight. The camera might be in use.")
        is Action.Volume -> {
            val level = device.changeVolume(action.action, action.percent)
            val text = when (action.action) {
                VolumeAction.Mute -> "Media muted."
                VolumeAction.Unmute -> "Media unmuted. Volume is at $level percent."
                else -> "Volume is at $level percent."
            }
            Turn("$text$memo", speech = text)
        }
        is Action.Panel -> {
            val note = when (action.panel) {
                SettingsPanel.WiFi -> " Android doesn't let apps switch Wi-Fi directly, so tap the toggle."
                SettingsPanel.MobileData -> " Tap the toggle you need."
                else -> ""
            }
            launch("Opening ${Action.panelName(action.panel)}.$note$memo", device.settingsIntent(action.panel), keepListening = phone() != null)
        }
        is Action.Camera -> launch(
            "Opening the ${if (action.video) "video camera" else "camera"}.$memo",
            if (action.video) device.videoIntent() else device.photoIntent(),
        )
        is Action.LaunchApp -> launch("Opening ${action.app.label}.$memo", action.app.launchIntent(), keepListening = phone() != null)
        is Action.Alarm -> launch("Alarm set for ${action.label}.$memo", device.alarmIntent(action.hour24, action.minute))
        is Action.Timer -> launch("Timer started for ${formatDuration(action.seconds)}.$memo", device.timerIntent(action.seconds))
        is Action.Navigate -> launch("Starting directions to ${action.destination}.$memo", device.navigateIntent(action.destination))
        is Action.Search -> launch("Searching for ${action.query}.$memo", device.webSearchIntent(action.query))
        is Action.Play -> if (apps.isInstalled(DeviceActions.YOUTUBE)) {
            launch("Searching YouTube for ${action.query}.$memo", device.youtubeSearchIntent(action.query))
        } else {
            launch("Looking for ${action.query}.$memo", device.mediaSearchIntent(action.query))
        }
        is Action.CallNumber -> placeCall(action.name, action.number, memo)
        is Action.MessageNumber -> Turn(
            reply = "Opening a message to ${action.name}.$memo",
            speech = "Opening a message to ${action.name}.",
            effect = Effect.Launch(device.messageIntent(action.number, action.body)),
            card = ContactCard(action.name, formatNumber(action.number), "Message"),
        )
        is Action.WhatsAppChat -> openWhatsAppChat(action, memo)
        is Action.SeekInApp -> if (action.app == null) {
            Turn("", effect = Effect.Control(action, memo))
        } else {
            launch(
                "Opening ${action.app.label} to check \u201c${action.question}\u201d.$memo",
                action.app.launchIntent(),
                keepListening = true,
            ).copy(chainSeek = action.question)
        }
        is Action.TapSteps -> phone()?.let { stepsNow(it, action) } ?: phoneControlOff()
        is Action.OpenInAppSteps -> {
            if (action.steps.isEmpty()) {
                launch(
                    "Opening ${action.goal} in ${action.app.label}.$memo",
                    action.app.launchIntent(),
                    keepListening = phone() != null,
                )
            } else if (phone() == null) {
                val manual = action.steps.joinToString(", then tap ") { "“$it”" }
                launch(
                    "I opened ${action.app.label}. To reach ${action.goal}, tap $manual yourself — or switch on phone control and I'll do it next time.",
                    action.app.launchIntent(),
                )
            } else {
                launch(
                    "Opening ${action.goal} in ${action.app.label}.$memo",
                    action.app.launchIntent(),
                    keepListening = true,
                ).copy(chainSteps = action.steps, chainGoal = action.goal)
            }
        }
        is Action.Tap, is Action.TypeText, is Action.ClearText, is Action.PressEnter,
        is Action.Scroll, is Action.Nav, Action.ReadScreen, is Action.ReadChatScreen ->
            Turn("", effect = Effect.Control(action, memo))
    }

    private fun launch(reply: String, intent: Intent, keepListening: Boolean = false) =
        Turn(reply, speech = reply.substringBefore(" Learned:").substringBefore(" I won't ask"), effect = Effect.Launch(intent, keepListening))

    // ---- Phone control ----

    private fun phone(): PhoneControl? = ZenoControlService.instance

    private fun withPhone(block: () -> Turn): Turn = if (phone() == null) phoneControlOff() else block()

    private fun onScreen(block: (ScreenSnapshot) -> Turn): Turn {
        val phone = phone() ?: return phoneControlOff()
        return block(phone.snapshot() ?: return noScreen())
    }

    /** Runs a screen action once the overlay is out of the way. Call from a background thread. */
    fun act(effect: Effect.Control, cancelled: () -> Boolean = { false }): Turn {
        if (cancelled()) return Turn("")
        val phone = phone() ?: return phoneControlOff()
        val turn = when (val action = effect.action) {
            is Action.Tap -> tapNow(phone, action)
            is Action.TypeText -> typeNow(phone, action)
            is Action.ClearText -> clearNow(phone, action)
            is Action.PressEnter -> enterNow(phone, action)
            is Action.Scroll -> scrollNow(phone, action)
            is Action.Nav -> navNow(phone, action)
            is Action.ReadScreen -> phone.snapshot()?.let { ScreenReader.summarize(it) }
                ?.let { Turn(it.reply, speech = it.speech, showsScreen = true) } ?: noScreen()
            is Action.ReadChatScreen -> readChatScreenNow(phone, action.who)
            is Action.TapSteps -> stepsNow(phone, action, cancelled)
            is Action.SeekInApp -> seekNow(phone, action, cancelled)
            else -> perform(action)
        }
        if (cancelled()) return Turn("")
        return if (effect.memo.isEmpty() || turn.pending != null) turn else turn.copy(reply = turn.reply + effect.memo)
    }

    private fun readChatScreenNow(phone: PhoneControl, who: String): Turn {
        val snapshot = phone.snapshot() ?: return noScreen()
        val messages = ChatReader.extractMessages(snapshot)
        val summary = if (messages.isNotEmpty()) {
            ChatReader.summarize(who, messages)
        } else {
            ScreenReader.summarize(snapshot)
        }
        return Turn(summary.reply, speech = summary.speech, showsScreen = true)
    }

    private fun tapCommand(snapshot: ScreenSnapshot, command: Command.Tap, teach: String?): Turn =
        when (val match = ScreenMatcher.find(snapshot, command.label, command.ordinal)) {
            is ScreenMatch.Found -> {
                val target = snapshot.clickTarget(match.element) ?: match.element
                if (!target.enabled) {
                    Turn("“${snapshot.labelFor(target) ?: command.label}” is greyed out right now, so I can't tap it.")
                } else {
                    offer(tapAction(snapshot, match.element, command.label), teach)
                }
            }
            is ScreenMatch.Ambiguous -> {
                val pending = Pending.ChooseTarget(command.label, match.options.map { tapAction(snapshot, it, command.label) }, match.details, teach)
                Turn(
                    reply = "I see ${pending.options.size} matches for “${command.label}”. Which one?",
                    speech = "I see ${pending.options.size} of those. Which one? Say first, second, or tap it.",
                    pending = pending,
                    choices = choicesFor(pending),
                    showsScreen = true,
                )
            }
            is ScreenMatch.OutOfRange -> Turn(
                if (match.count == 0) "I don't see any “${command.label}” on screen." else "I only see ${match.count} “${command.label}” on screen.",
            )
            is ScreenMatch.NotFound -> {
                val visible = match.visible
                if (visible.isEmpty()) {
                    Turn("I don't see “${command.label}”, and nothing on this screen looks tappable.")
                } else {
                    Turn(
                        reply = "I don't see “${command.label}” here. On screen: ${visible.joinToString(" · ")}.",
                        speech = ScreenReader.speakable("I don't see that. I can see ${visible.take(4).joinToString(", ")}."),
                        showsScreen = true,
                    )
                }
            }
        }

    private fun tapAction(snapshot: ScreenSnapshot, element: ScreenElement, spoken: String): Action.Tap {
        val target = snapshot.clickTarget(element) ?: element
        val label = (snapshot.labelFor(target) ?: snapshot.labelFor(element) ?: spoken).trim().take(60)
        val risky = RiskyActions.isRisky(label, element.label, target.viewId, element.viewId, spoken)
        return Action.Tap(label, ElementRef.of(snapshot, target), risky, if (risky) ScreenReader.readBack(snapshot, target) else null)
    }

    private fun typeCommand(snapshot: ScreenSnapshot, command: Command.TypeText, teach: String?): Turn {
        if (Regex("^(my |the )?(password|passcode|pin|otp)$").matches(NameMatcher.normalize(command.text))) return passwordRefusal()
        return onField(snapshot, command.field, teach) { field ->
            Action.TypeText(command.text, command.replace, ElementRef.of(snapshot, field), fieldName(snapshot, field))
        }
    }

    /**
     * Resolves the text box a command means (the named one, the focused one, or the only one) and
     * offers [build]'s action for it; asks which when unclear. [build] returns null when there is nothing to do.
     */
    private fun onField(snapshot: ScreenSnapshot, named: String?, teach: String?, build: (ScreenElement) -> Action?): Turn {
        val fields = snapshot.elements.filter { it.editable }
        val usable = fields.filterNot { it.password }
        val field = if (named != null) {
            ScreenMatcher.findField(snapshot, named) ?: return Turn("I don't see a “$named” box here.")
        } else {
            fields.firstOrNull { it.focused } ?: usable.singleOrNull()
        }
        if (field == null) {
            if (usable.isEmpty()) return if (fields.isNotEmpty()) passwordRefusal() else noField()
            val options = usable.take(4).mapNotNull { f -> build(f)?.let { it to ScreenMatcher.context(snapshot, f) } }
            if (options.isEmpty()) return Turn("Those boxes are already empty.")
            val pending = Pending.ChooseTarget("text box", options.map { it.first }, options.map { it.second }, teach)
            return Turn(
                reply = "There are ${usable.size} text boxes here. Which one?",
                speech = "Which box? Say first, second, or tap it.",
                pending = pending,
                choices = choicesFor(pending),
                showsScreen = true,
            )
        }
        if (field.password) return passwordRefusal()
        val action = build(field) ?: return Turn("${fieldName(snapshot, field).replaceFirstChar { it.uppercase() }} is already empty.")
        return offer(action, teach)
    }

    private fun fieldName(snapshot: ScreenSnapshot, field: ScreenElement): String {
        val name = field.hint ?: field.description ?: snapshot.labelFor(field).takeIf { field.typedText == null } ?: field.idWords
        return name?.trim()?.takeIf { it.isNotEmpty() }?.let { "“${it.take(40)}”" } ?: "the text box"
    }

    private fun targetName(action: Action): String = when (action) {
        is Action.Tap -> action.label
        is Action.TypeText -> action.fieldLabel.trim('“', '”')
        is Action.ClearText -> action.fieldLabel.trim('“', '”')
        is Action.PressEnter -> action.fieldLabel.trim('“', '”')
        else -> action.describe()
    }

    /** Irreversible: say exactly what will happen and wait for a yes, every time. */
    private fun askRisky(action: Action, changed: Boolean = false): Turn {
        val pending = Pending.ConfirmAction(action, null)
        val lead = if (changed) "The screen changed. " else ""
        val (reply, speech) = when (action) {
            is Action.Tap -> {
                val verb = RiskyActions.sendingVerb(action.label)
                val text = action.readBack
                when {
                    text != null && verb != null ->
                        "This will $verb: “$text”. Tap “${action.label}”?" to "This will $verb: $text. Should I tap ${action.label}? Say yes to confirm."
                    text != null ->
                        "Tap “${action.label}”? The text box says: “$text”." to "Should I tap ${action.label}? The text box says: $text. Say yes to confirm."
                    else ->
                        "Tap “${action.label}”? This can't be undone." to "Should I tap ${action.label}? It can't be undone. Say yes to confirm."
                }
            }
            is Action.PressEnter -> {
                val key = action.key.name.lowercase()
                action.readBack?.let {
                    "Pressing $key may send: “$it”. Go ahead?" to "Pressing $key may send: $it. Say yes to confirm."
                } ?: ("Press $key in ${action.fieldLabel}? It may send or submit." to "Pressing $key may send or submit. Say yes to confirm.")
            }
            else -> "${action.describe()}?" to "${action.describe()}? Say yes to confirm."
        }
        return Turn(
            lead + reply,
            speech = ScreenReader.speakable(lead + speech),
            pending = pending,
            choices = choicesFor(pending),
            showsScreen = true,
        )
    }

    private fun tapNow(phone: PhoneControl, action: Action.Tap): Turn {
        val snapshot = phone.snapshot() ?: return noScreen()
        val element = ScreenMatcher.locate(snapshot, action.target) ?: return gone("“${action.label}”")
        if (action.risky) {
            val now = ScreenReader.readBack(snapshot, element)
            if (now != action.readBack) return askRisky(action.copy(target = ElementRef.of(snapshot, element), readBack = now), changed = true)
        }
        if (!phone.click(snapshot, element)) return Turn("I tried to tap “${action.label}”, but nothing responded.")
        phone.settle()
        return Turn("Tapped “${action.label}”.", speech = ScreenReader.speakable("Tapped ${action.label}."))
    }

    /**
     * Runs chained taps inside one app, re-reading the screen before every step. If a later
     * step is already visible (right page, chat tab already showing), earlier steps are skipped.
     * Stops honestly at the first step it cannot do: never taps a wrong row as a substitute.
     */
    private fun stepsNow(phone: PhoneControl, action: Action.TapSteps, cancelled: () -> Boolean = { false }): Turn {
        var i = 0
        while (i < action.labels.size) {
            if (cancelled()) return Turn("")
            val snapshot = phone.snapshot() ?: return noScreen()
            StepPlanner.startIndex(action.labels.map { StepPlanner.isOnScreen(snapshot, it) })?.let { jump ->
                if (jump > i) i = jump
            }
            val label = action.labels[i]
            when (val match = ScreenMatcher.find(snapshot, label, ordinal = null, allowGenericFallback = false)) {
                is ScreenMatch.Found -> {
                    val target = snapshot.clickTarget(match.element) ?: match.element
                    if (!target.enabled) {
                        return Turn("“${snapshot.labelFor(target) ?: label}” is greyed out right now, so I can't tap it.")
                    }
                    val tap = tapAction(snapshot, match.element, label)
                    if (tap.risky) return askRisky(tap)
                    if (!phone.click(snapshot, target)) return Turn("I tried to tap “${tap.label}”, but nothing responded.")
                    phone.settle()
                    i++
                }
                is ScreenMatch.Ambiguous -> {
                    val pending = Pending.ChooseTarget(label, match.options.map { tapAction(snapshot, it, label) }, match.details, null)
                    return Turn(
                        reply = "I see ${pending.options.size} matches for “$label”. Which one?",
                        speech = "I see ${pending.options.size} of those. Which one? Say first, second, or tap it.",
                        pending = pending,
                        choices = choicesFor(pending),
                        showsScreen = true,
                    )
                }
                is ScreenMatch.OutOfRange -> return Turn("I only see ${match.count} “$label” here.")
                is ScreenMatch.NotFound -> {
                    val visible = match.visible
                    return if (visible.isEmpty()) {
                        Turn("I don't see “$label”, and nothing on this screen looks tappable.")
                    } else {
                        Turn(
                            reply = "I don't see “$label” here. On screen: ${visible.joinToString(" · ")}.",
                            speech = ScreenReader.speakable("I don't see that. I can see ${visible.take(4).joinToString(", ")}."),
                            showsScreen = true,
                        )
                    }
                }
            }
        }
        return Turn(
            "Done — ${action.goal} is open.",
            speech = ScreenReader.speakable("Done. ${action.goal} is open."),
        )
    }

    private fun typeNow(phone: PhoneControl, action: Action.TypeText): Turn {
        val snapshot = phone.snapshot() ?: return noScreen()
        val field = ScreenMatcher.locate(snapshot, action.field)?.takeIf { it.editable } ?: return gone(action.fieldLabel)
        if (field.password) return passwordRefusal()
        val current = field.typedText.orEmpty()
        val text = when {
            action.replace || current.isEmpty() -> action.text
            current.endsWith(" ") -> current + action.text
            else -> "$current ${action.text}"
        }
        if (!phone.setText(snapshot, field, text)) {
            return Turn("${action.fieldLabel.replaceFirstChar { it.uppercase() }} didn't accept the text. Some apps block typing from assistants.")
        }
        return Turn("Typed “${action.text}”.", speech = "Typed ${action.text}.")
    }

    private fun clearNow(phone: PhoneControl, action: Action.ClearText): Turn {
        val snapshot = phone.snapshot() ?: return noScreen()
        val field = ScreenMatcher.locate(snapshot, action.field)?.takeIf { it.editable } ?: return gone(action.fieldLabel)
        if (!phone.setText(snapshot, field, "")) return Turn("${action.fieldLabel.replaceFirstChar { it.uppercase() }} didn't let me clear it.")
        return Turn("Cleared ${action.fieldLabel}.", speech = "Cleared.")
    }

    private fun enterNow(phone: PhoneControl, action: Action.PressEnter): Turn {
        val snapshot = phone.snapshot() ?: return noScreen()
        val field = ScreenMatcher.locate(snapshot, action.field)?.takeIf { it.editable } ?: return gone(action.fieldLabel)
        if (action.risky && field.typedText != action.readBack) {
            return askRisky(action.copy(field = ElementRef.of(snapshot, field), readBack = field.typedText), changed = true)
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return Turn("Pressing the keyboard key needs Android 11 or newer. Try \"tap search\" or \"tap send\" instead.")
        }
        if (!phone.pressEnter(snapshot, field)) return Turn("The keyboard key didn't work here. Try tapping the button instead, like \"tap search\".")
        phone.settle()
        return Turn("Pressed ${action.key.name.lowercase()}.")
    }

    private fun scrollNow(phone: PhoneControl, action: Action.Scroll): Turn {
        val before = phone.snapshot() ?: return noScreen()
        if (!phone.scroll(before, action.direction)) return Turn("I couldn't scroll this screen.")
        phone.settle()
        val after = phone.snapshot()
        if (after != null && after.signature() == before.signature()) return Turn("That's as far as it goes.")
        return Turn("Scrolled ${action.direction.name.lowercase()}.")
    }

    private fun navNow(phone: PhoneControl, action: Action.Nav): Turn {
        if (!phone.global(action.nav)) return Turn("Android didn't let me do that here.")
        return when (action.nav) {
            GlobalNav.Back -> Turn("Went back.")
            GlobalNav.Home -> Turn("Home screen.")
            GlobalNav.Recents -> Turn("Here are your recent apps.")
            GlobalNav.Notifications -> Turn("Here are your notifications.")
            GlobalNav.QuickSettings -> Turn("Quick settings are open.")
            GlobalNav.LockScreen -> Turn("Locked.", effect = Effect.Dismiss)
        }
    }

    private fun phoneControlOff() = Turn(
        reply = "Phone control is off. Turn on \"Zeno phone control\" in Accessibility settings so I can tap, type and scroll for you. " +
            "If it's greyed out, open Zeno's App info, tap ⋮, choose \"Allow restricted settings\", then turn it on.",
        speech = "Phone control is off. I'm opening Accessibility settings. Turn on Zeno phone control there.",
        effect = Effect.Launch(SystemScreens.accessibilitySettingsIntent(context)),
    )

    private fun noScreen() = Turn("I can't see another app on the screen right now.")

    private fun noField() = Turn("I don't see a text box on this screen. Try tapping a search icon first.", speech = "I don't see a text box here.")

    private fun gone(what: String) = Turn(
        "I can't find $what any more. The screen changed, so tell me again.",
        speech = "I can't find that any more. The screen changed.",
    )

    private fun passwordRefusal() = Turn(
        "I never read or type passwords. Pick a saved password from the suggestions (say \"tap\" and its name), or type it yourself.",
        speech = "I don't type passwords. Pick a saved one from the suggestions, or type it yourself.",
    )

    private fun dismiss() = Turn("Okay.", effect = Effect.Dismiss)

    private fun placeCall(name: String, number: String, memo: String): Turn {
        val card = ContactCard(name, formatNumber(number), "Calling")
        if (!hasCallPermission() && dialFallback) {
            return Turn(
                reply = "Opening the dialer for $name.$memo",
                speech = "Opening the dialer for $name.",
                effect = Effect.Launch(device.callIntent(number, direct = false)),
                card = card.copy(detail = "Dialer"),
            )
        }
        if (!hasCallPermission()) {
            return Turn(
                reply = "I need permission to place calls. Grant it, or I'll open the dialer instead.",
                permissions = listOf(Manifest.permission.CALL_PHONE),
                card = card.copy(detail = "Call"),
            )
        }
        return Turn(
            reply = "Calling $name.$memo",
            speech = "Calling $name.",
            effect = Effect.Launch(device.callIntent(number, direct = true)),
            card = card,
        )
    }

    // ---- Formatting ----

    private fun hasCallPermission() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED

    private fun verb(action: ContactAction) = when (action) {
        ContactAction.Call -> "Call"
        is ContactAction.Message -> if (action.via == MessageVia.WhatsApp) "WhatsApp" else "Message"
        is ContactAction.ReadChat -> "Read"
    }

    private fun displayName(spoken: String): String =
        LearnedContactsRepository.normalizeAlias(spoken).split(' ').joinToString(" ") { w ->
            w.replaceFirstChar { it.titlecase(Locale.getDefault()) }
        }

    private fun formatClock(hour24: Int, minute: Int): String {
        val is24 = android.text.format.DateFormat.is24HourFormat(context)
        return if (is24) {
            String.format(Locale.US, "%02d:%02d", hour24, minute)
        } else {
            val h = if (hour24 % 12 == 0) 12 else hour24 % 12
            String.format(Locale.US, "%d:%02d %s", h, minute, if (hour24 < 12) "AM" else "PM")
        }
    }

    private fun formatClockRaw(hour: Int, minute: Int) = String.format(Locale.US, "%d:%02d", hour, minute)

    private enum class TeachKind { Action, App, Contact }

    private data class TeachOption(val title: String, val detail: String?, val kind: TeachKind, val action: Action? = null)

    companion object {
        /** "Unread/new" means caught in the last day: notifications carry no read state. */
        const val UNREAD_WINDOW_MS = 24 * 60 * 60 * 1000L

        private val TEACH_OPTIONS = listOf(
            TeachOption("Tell the time", null, TeachKind.Action, Action.Info(InfoKind.Time)),
            TeachOption("Tell the date", null, TeachKind.Action, Action.Info(InfoKind.Date)),
            TeachOption("Battery level", null, TeachKind.Action, Action.Info(InfoKind.Battery)),
            TeachOption("Flashlight on", null, TeachKind.Action, Action.Flash(Toggle.On)),
            TeachOption("Flashlight off", null, TeachKind.Action, Action.Flash(Toggle.Off)),
            TeachOption("Volume up", null, TeachKind.Action, Action.Volume(VolumeAction.Up, null)),
            TeachOption("Volume down", null, TeachKind.Action, Action.Volume(VolumeAction.Down, null)),
            TeachOption("Mute media", null, TeachKind.Action, Action.Volume(VolumeAction.Mute, null)),
            TeachOption("Open the camera", null, TeachKind.Action, Action.Camera(video = false)),
            TeachOption("Open Wi-Fi", null, TeachKind.Action, Action.Panel(SettingsPanel.WiFi)),
            TeachOption("Open Bluetooth", null, TeachKind.Action, Action.Panel(SettingsPanel.Bluetooth)),
            TeachOption("Go back", null, TeachKind.Action, Action.Nav(GlobalNav.Back)),
            TeachOption("Read the screen", null, TeachKind.Action, Action.ReadScreen),
            TeachOption("Open an app…", "You'll say which app next", TeachKind.App),
            TeachOption("Call someone…", "You'll say who next", TeachKind.Contact),
        )

        fun formatDuration(seconds: Int): String {
            val h = seconds / 3600
            val m = (seconds % 3600) / 60
            val s = seconds % 60
            return listOfNotNull(
                h.takeIf { it > 0 }?.let { if (it == 1) "1 hour" else "$it hours" },
                m.takeIf { it > 0 }?.let { if (it == 1) "1 minute" else "$it minutes" },
                s.takeIf { it > 0 }?.let { if (it == 1) "1 second" else "$it seconds" },
            ).joinToString(" ")
        }

        fun formatNumber(number: String): String {
            val digits = number.filter { it.isDigit() || it == '+' }
            val last10 = digits.filter { it.isDigit() }.takeLast(10)
            if (last10.length != 10) return number
            val prefix = digits.removeSuffix(last10)
            return "${if (prefix.isNotEmpty()) "$prefix " else ""}${last10.substring(0, 5)} ${last10.substring(5)}"
        }
    }
}
