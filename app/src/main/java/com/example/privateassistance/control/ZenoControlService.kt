package com.example.privateassistance.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import com.example.privateassistance.R
import com.example.privateassistance.assistant.GlobalNav
import com.example.privateassistance.assistant.ScrollDirection
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

private const val TAG = "ZenoControl"
private const val MAX_ELEMENTS = 800
private const val MAX_DEPTH = 45
private const val MAX_TEXT = 300
private const val QUIET_MS = 200L
private const val QUIET_TIMEOUT_MS = 800L
private const val SETTLE_MS = 350L

/**
 * Zeno's hands on the phone. It ignores the screen until the user gives a command; then it reads
 * the app in front (never Zeno's own overlay) into a [ScreenSnapshot] and performs one action.
 * Nothing it reads is stored or leaves the phone. Password fields are never read.
 */
class ZenoControlService : AccessibilityService(), PhoneControl {

    private data class Frame(val node: AccessibilityNodeInfo, val depth: Int, val parent: Int)

    @Volatile private var lastEventAt = 0L
    private val lock = Any()
    private val ids = AtomicLong()
    private var nodesFor = -1L
    private var nodes: List<AccessibilityNodeInfo> = emptyList()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "Phone control connected")
    }

    // Only the timing is used, to know when the screen has settled after an action.
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.packageName?.toString() == packageName) return
        lastEventAt = SystemClock.uptimeMillis()
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        release()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    private fun release() {
        if (instance === this) instance = null
        synchronized(lock) {
            nodes = emptyList()
            nodesFor = -1
        }
    }

    // ---- Reading ----

    override fun snapshot(): ScreenSnapshot? {
        awaitQuiet()
        return synchronized(lock) {
        val (root, window) = targetRoot() ?: return@synchronized null
        val metrics = resources.displayMetrics
        val elements = ArrayList<ScreenElement>()
        val live = ArrayList<AccessibilityNodeInfo>()
        collect(root, elements, live)
        val pkg = root.packageName?.toString().orEmpty()
        val snapshot = ScreenSnapshot(
            id = ids.incrementAndGet(),
            packageName = pkg,
            appLabel = appLabel(pkg, window),
            windowTitle = window?.title?.toString(),
            screenWidth = metrics.widthPixels,
            screenHeight = metrics.heightPixels,
            elements = elements,
        )
        nodes = live
        nodesFor = snapshot.id
        Log.i(TAG, "Snapshot #${snapshot.id} of $pkg: ${elements.size} elements")
        snapshot
        }
    }

    /** Topmost app window, or a full-screen system window above it (notification shade, power menu). */
    private fun targetRoot(): Pair<AccessibilityNodeInfo, AccessibilityWindowInfo?>? {
        val metrics = resources.displayMetrics
        val screenArea = metrics.widthPixels.toLong() * metrics.heightPixels
        val all = try {
            windows.orEmpty()
        } catch (e: RuntimeException) {
            Log.w(TAG, "Couldn't list windows", e)
            emptyList()
        }
        val bounds = Rect()
        for (window in all.sortedByDescending { it.layer }) {
            val type = window.type
            if (type != AccessibilityWindowInfo.TYPE_APPLICATION && type != AccessibilityWindowInfo.TYPE_SYSTEM) continue
            val root = window.root ?: continue
            if (isZenoOverlay(root, type)) continue
            if (type == AccessibilityWindowInfo.TYPE_SYSTEM) {
                window.getBoundsInScreen(bounds)
                val isThinEdgeBar = bounds.height() < metrics.heightPixels / 10 || bounds.width() < metrics.widthPixels / 4
                val isEmptySystemUi = root.packageName?.toString() == "com.android.systemui" &&
                    bounds.width().toLong() * bounds.height() < screenArea / 2 &&
                    root.childCount == 0 && !isMeaningful(root)
                if (isThinEdgeBar || isEmptySystemUi) continue
            }
            return root to window
        }
        val active = rootInActiveWindow ?: return null
        return if (isZenoOverlay(active, AccessibilityWindowInfo.TYPE_APPLICATION)) null else active to null
    }

    /** Zeno's voice overlay. Zeno's own app screens stay controllable like any other app. */
    private fun isZenoOverlay(root: AccessibilityNodeInfo, type: Int): Boolean {
        if (root.packageName?.toString() != packageName) return false
        if (type != AccessibilityWindowInfo.TYPE_APPLICATION) return true
        return root.findAccessibilityNodeInfosByViewId(resources.getResourceName(R.id.zeno_overlay)).isNotEmpty()
    }

    private fun collect(root: AccessibilityNodeInfo, out: MutableList<ScreenElement>, live: MutableList<AccessibilityNodeInfo>) {
        val stack = ArrayDeque<Frame>()
        stack.addLast(Frame(root, 0, -1))
        val rect = Rect()
        while (stack.isNotEmpty() && out.size < MAX_ELEMENTS) {
            val (node, depth, parent) = stack.removeLast()
            if (!node.isVisibleToUser) continue
            node.getBoundsInScreen(rect)
            if (rect.width() <= 0 || rect.height() <= 0) continue
            var self = parent
            if (isMeaningful(node)) {
                self = out.size
                out += element(node, self, parent, depth, rect)
                live += node
            }
            if (depth >= MAX_DEPTH || node.isPassword) continue
            for (i in node.childCount - 1 downTo 0) {
                node.getChild(i)?.let { stack.addLast(Frame(it, depth + 1, self)) }
            }
        }
    }

    private fun isMeaningful(node: AccessibilityNodeInfo): Boolean =
        !node.text.isNullOrBlank() || !node.contentDescription.isNullOrBlank() ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !node.hintText.isNullOrBlank()) ||
            node.isClickable || node.isLongClickable || node.isEditable || node.isScrollable ||
            node.isCheckable || node.isPassword ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && node.isHeading)

    @Suppress("DEPRECATION")
    private fun element(node: AccessibilityNodeInfo, index: Int, parent: Int, depth: Int, rect: Rect): ScreenElement {
        val password = node.isPassword
        val o = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
        return ScreenElement(
            index = index,
            parent = parent,
            depth = depth,
            className = node.className?.toString()?.substringAfterLast('.') ?: "View",
            bounds = Box(rect.left, rect.top, rect.right, rect.bottom),
            text = if (password) null else node.text?.toString()?.trim()?.take(MAX_TEXT)?.ifEmpty { null },
            description = node.contentDescription?.toString()?.trim()?.take(MAX_TEXT)?.ifEmpty { null },
            hint = if (o) node.hintText?.toString()?.trim()?.ifEmpty { null } else null,
            viewId = node.viewIdResourceName?.substringAfter(":id/"),
            clickable = node.isClickable || node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK },
            longClickable = node.isLongClickable,
            editable = node.isEditable,
            scrollable = node.isScrollable,
            checkable = node.isCheckable,
            checked = node.isChecked,
            selected = node.isSelected,
            focused = node.isFocused,
            enabled = node.isEnabled,
            password = password,
            heading = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && node.isHeading,
            showingHint = o && node.isShowingHintText,
        )
    }

    private fun appLabel(pkg: String, window: AccessibilityWindowInfo?): String = when (pkg) {
        packageName -> "Zeno"
        "com.android.systemui" -> "System"
        else -> try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            window?.title?.toString()?.takeIf { it.isNotBlank() }
                ?: pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }

    private fun node(snapshot: ScreenSnapshot, e: ScreenElement): AccessibilityNodeInfo? = synchronized(lock) {
        if (snapshot.id != nodesFor) null else nodes.getOrNull(e.index)
    }

    // ---- Acting ----

    override fun click(snapshot: ScreenSnapshot, element: ScreenElement): Boolean {
        val target = snapshot.clickTarget(element) ?: element
        val node = node(snapshot, target)
        if (node != null && (target.clickable || target.editable) && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            Log.i(TAG, "Clicked #${target.index} ${target.className}")
            return true
        }
        Log.i(TAG, "No click action on #${target.index}; tapping its centre")
        return tapAt(element.bounds.centerX.toFloat(), element.bounds.centerY.toFloat())
    }

    override fun setText(snapshot: ScreenSnapshot, field: ScreenElement, text: String): Boolean {
        val node = node(snapshot, field) ?: return false
        if (!field.focused) node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false
        val cursor = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, text.length)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, text.length)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, cursor)
        return true
    }

    override fun pressEnter(snapshot: ScreenSnapshot, field: ScreenElement): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val node = node(snapshot, field) ?: return false
        return node.performAction(AccessibilityAction.ACTION_IME_ENTER.id)
    }

    override fun scroll(snapshot: ScreenSnapshot, direction: ScrollDirection): Boolean {
        val horizontal = direction == ScrollDirection.Left || direction == ScrollDirection.Right
        val specific = when (direction) {
            ScrollDirection.Up -> AccessibilityAction.ACTION_SCROLL_UP
            ScrollDirection.Down -> AccessibilityAction.ACTION_SCROLL_DOWN
            ScrollDirection.Left -> AccessibilityAction.ACTION_SCROLL_LEFT
            ScrollDirection.Right -> AccessibilityAction.ACTION_SCROLL_RIGHT
        }.id
        val generic = if (direction == ScrollDirection.Down || direction == ScrollDirection.Right) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        for (e in snapshot.elements.filter { it.scrollable }.sortedByDescending { it.bounds.area }) {
            val node = node(snapshot, e) ?: continue
            val actions = node.actionList.map { it.id }
            val action = when {
                specific in actions -> specific
                isHorizontal(e, node) == horizontal && generic in actions -> generic
                else -> continue
            }
            if (node.performAction(action)) {
                Log.i(TAG, "Scrolled #${e.index} ${e.className} $direction")
                return true
            }
        }
        Log.i(TAG, "No scrollable node for $direction; swiping")
        return swipe(snapshot, direction)
    }

    private fun isHorizontal(e: ScreenElement, node: AccessibilityNodeInfo): Boolean {
        if (Regex("Horizontal|Pager|Carousel").containsMatchIn(e.className)) return true
        val info = node.collectionInfo ?: return false
        return info.rowCount == 1 && info.columnCount != 1
    }

    override fun global(nav: GlobalNav): Boolean {
        val action = when (nav) {
            GlobalNav.Back -> GLOBAL_ACTION_BACK
            GlobalNav.Home -> GLOBAL_ACTION_HOME
            GlobalNav.Recents -> GLOBAL_ACTION_RECENTS
            GlobalNav.Notifications -> GLOBAL_ACTION_NOTIFICATIONS
            GlobalNav.QuickSettings -> GLOBAL_ACTION_QUICK_SETTINGS
            GlobalNav.LockScreen -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) GLOBAL_ACTION_LOCK_SCREEN else return false
        }
        return performGlobalAction(action).also { Log.i(TAG, "Global $nav -> $it") }
    }

    override fun settle() {
        SystemClock.sleep(SETTLE_MS)
        awaitQuiet()
    }

    private fun awaitQuiet() {
        val deadline = SystemClock.uptimeMillis() + QUIET_TIMEOUT_MS
        while (SystemClock.uptimeMillis() - lastEventAt < QUIET_MS && SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(50)
        }
    }

    // ---- Gestures ----

    private fun tapAt(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        return gesture(path, 60)
    }

    private fun swipe(snapshot: ScreenSnapshot, direction: ScrollDirection): Boolean {
        val area = snapshot.elements.filter { it.scrollable }.maxByOrNull { it.bounds.area }?.bounds
            ?: Box(0, 0, snapshot.screenWidth, snapshot.screenHeight)
        val cx = area.centerX.toFloat()
        val cy = area.centerY.toFloat()
        val dx = area.width * 0.3f
        val dy = area.height * 0.3f
        // Finger moves opposite to the content we want to reveal.
        val (from, to) = when (direction) {
            ScrollDirection.Down -> (cx to cy + dy) to (cx to cy - dy)
            ScrollDirection.Up -> (cx to cy - dy) to (cx to cy + dy)
            ScrollDirection.Right -> (cx + dx to cy) to (cx - dx to cy)
            ScrollDirection.Left -> (cx - dx to cy) to (cx + dx to cy)
        }
        val path = Path().apply {
            moveTo(from.first, from.second)
            lineTo(to.first, to.second)
        }
        return gesture(path, 320)
    }

    private fun gesture(path: Path, durationMs: Long): Boolean {
        val done = CountDownLatch(1)
        val completed = AtomicBoolean(false)
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
            .build()
        val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                completed.set(true)
                done.countDown()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                done.countDown()
            }
        }, null)
        if (!dispatched) return false
        // Results arrive on the main thread, so only wait when called from elsewhere.
        if (Looper.myLooper() == Looper.getMainLooper()) return true
        done.await(durationMs + 1500, TimeUnit.MILLISECONDS)
        return completed.get()
    }

    companion object {
        /** The connected service, or null while the user hasn't enabled it in Accessibility settings. */
        @Volatile
        var instance: ZenoControlService? = null
            private set

        fun isEnabled(context: Context): Boolean {
            val manager = context.getSystemService(AccessibilityManager::class.java) ?: return false
            return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any {
                val info = it.resolveInfo?.serviceInfo
                info?.packageName == context.packageName && info.name == ZenoControlService::class.java.name
            }
        }
    }
}
