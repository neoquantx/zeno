package com.example.privateassistance.ui.assistant

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.PausableMonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Hosts Compose inside a VoiceInteractionSession window, which (unlike an Activity) provides no
 * lifecycle, saved-state or recomposer of its own. Must be used from the main thread.
 */
class ComposeSessionHost : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()
    private var scope: CoroutineScope? = null
    private var recomposer: Recomposer? = null
    /** Stops animations (the core's frame loop) while the window is hidden, as activities do on stop. */
    private var frameClock: PausableMonotonicFrameClock? = null

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry
    override val viewModelStore: ViewModelStore get() = store

    fun createView(context: Context, content: @Composable () -> Unit): View {
        savedStateController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED

        val dispatcher = AndroidUiDispatcher.CurrentThread
        val clock = PausableMonotonicFrameClock(dispatcher[MonotonicFrameClock]!!)
        val coroutineContext = dispatcher + clock
        val newRecomposer = Recomposer(coroutineContext)
        val newScope = CoroutineScope(coroutineContext)
        newScope.launch { newRecomposer.runRecomposeAndApplyChanges() }
        recomposer = newRecomposer
        scope = newScope
        frameClock = clock

        return ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setViewTreeLifecycleOwner(this@ComposeSessionHost)
            setViewTreeSavedStateRegistryOwner(this@ComposeSessionHost)
            setViewTreeViewModelStoreOwner(this@ComposeSessionHost)
            setParentCompositionContext(newRecomposer)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnLifecycleDestroyed(this@ComposeSessionHost))
            setContent(content)
        }
    }

    fun onShow() {
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.CREATED)) {
            lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        }
        frameClock?.resume()
    }

    fun onHide() {
        frameClock?.pause()
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            lifecycleRegistry.currentState = Lifecycle.State.CREATED
        }
    }

    fun onDestroy() {
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.CREATED)) {
            lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        }
        recomposer?.cancel()
        scope?.cancel()
        recomposer = null
        scope = null
        frameClock = null
        store.clear()
    }
}
