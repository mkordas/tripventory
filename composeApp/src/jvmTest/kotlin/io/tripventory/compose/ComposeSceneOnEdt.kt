package io.tripventory.compose

import java.awt.EventQueue
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import org.junit.jupiter.api.extension.ExtensionContext
import org.junit.jupiter.api.extension.InvocationInterceptor
import org.junit.jupiter.api.extension.InvocationInterceptor.Invocation
import org.junit.jupiter.api.extension.ReflectiveInvocationContext

/**
 * Skiko posts delayed RectManager callbacks to Swing, independently of the scene's
 * coroutine dispatcher. Keep each synchronous render/click/close sequence on that
 * same thread so callbacks cannot compact the layout index during node removal.
 */
internal class ComposeSceneOnEdt : InvocationInterceptor {
    override fun interceptBeforeEachMethod(
        invocation: Invocation<Void?>,
        invocationContext: ReflectiveInvocationContext<Method>,
        extensionContext: ExtensionContext,
    ) = onEdt(invocation)

    override fun interceptTestMethod(
        invocation: Invocation<Void?>,
        invocationContext: ReflectiveInvocationContext<Method>,
        extensionContext: ExtensionContext,
    ) = onEdt(invocation)

    override fun interceptAfterEachMethod(
        invocation: Invocation<Void?>,
        invocationContext: ReflectiveInvocationContext<Method>,
        extensionContext: ExtensionContext,
    ) = onEdt(invocation)

    private fun onEdt(invocation: Invocation<Void?>) {
        if (EventQueue.isDispatchThread()) {
            invocation.proceed()
            return
        }
        try {
            EventQueue.invokeAndWait { invocation.proceed() }
        } catch (failure: InvocationTargetException) {
            throw failure.targetException
        }
    }
}
