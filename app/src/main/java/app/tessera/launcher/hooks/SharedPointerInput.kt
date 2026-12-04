package app.tessera.launcher.hooks

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputEventHandler
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.unit.IntSize

/**
 * Like `pointerInput`, but the layer shares events with the siblings below it (by default Compose
 * only dispatches to the top-most hit sibling). Needed for an overlay that watches gestures while
 * the drawer underneath keeps working.
 */
fun Modifier.sharedPointerInput(key: Any?, handler: PointerInputEventHandler): Modifier =
    this then SharedPointerInputElement(key, handler)

private data class SharedPointerInputElement(val key: Any?, val handler: PointerInputEventHandler) :
    ModifierNodeElement<SharedPointerInputNode>() {
    override fun create() = SharedPointerInputNode(handler)
    override fun update(node: SharedPointerInputNode) {
        node.update(handler)
    }
}

private class SharedPointerInputNode(handler: PointerInputEventHandler) : DelegatingNode(), PointerInputModifierNode {
    private val input = delegate(SuspendingPointerInputModifierNode(handler))

    fun update(handler: PointerInputEventHandler) {
        input.pointerInputEventHandler = handler
    }

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) =
        input.onPointerEvent(pointerEvent, pass, bounds)

    override fun onCancelPointerInput() = input.onCancelPointerInput()

    override fun sharePointerInputWithSiblings(): Boolean = true
}

/**
 * Marks a wrapper layout as sharing pointer input with its siblings. Compose only looks at the
 * direct sibling's own modifiers, so a wrapper around a [sharedPointerInput] overlay needs this too.
 */
fun Modifier.sharePointerInputWithSiblings(): Modifier = sharedPointerInput(Unit) { }
