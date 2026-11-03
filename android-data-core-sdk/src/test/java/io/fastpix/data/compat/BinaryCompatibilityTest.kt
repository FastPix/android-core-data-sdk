package io.fastpix.data.compat

import io.fastpix.data.domain.listeners.PlayerListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.InvocationTargetException
import java.net.URLClassLoader

/**
 * Integrations compiled against SDK 1.3.1 keep working with this version without recompiling.
 * The consumer classes come prebuilt from compat/legacy-consumer-1.3.1.jar (see
 * compat/legacy-consumer/README.md); a removed or changed public signature fails here with
 * NoSuchMethodError, and a new abstract listener method with AbstractMethodError.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BinaryCompatibilityTest {

    private val loader by lazy {
        val jar = requireNotNull(javaClass.classLoader!!.getResource("compat/legacy-consumer-1.3.1.jar"))
        URLClassLoader(arrayOf(jar), javaClass.classLoader)
    }

    /** Runs the consumer's static run(), unwrapping the linkage error it hits, if any */
    private fun run(className: String): String = try {
        loader.loadClass(className).getMethod("run").invoke(null) as String
    } catch (e: InvocationTargetException) {
        throw e.targetException
    }

    private fun legacyListener(className: String): PlayerListener =
        loader.loadClass(className).getDeclaredConstructor().newInstance() as PlayerListener

    @Test
    fun `a Kotlin integration compiled against 1_3_1 runs unchanged`() {
        assertEquals(
            "ws,true,ws-2,false,true,series,cdn,1,message,https://x,false",
            run("io.fastpix.compat.legacy.LegacyKotlinConsumer"),
        )
    }

    @Test
    fun `a Java integration compiled against 1_3_1 runs unchanged`() {
        assertEquals("ws,true,series,changed,r1,true", run("io.fastpix.compat.legacy.LegacyJavaConsumer"))
    }

    @Test
    fun `listeners compiled against 1_3_1 answer every new method with its default`() {
        listOf(
            "io.fastpix.compat.legacy.LegacyKotlinListener",
            "io.fastpix.compat.legacy.LegacyJavaConsumer\$LegacyJavaListener",
        ).forEach { className ->
            val listener = legacyListener(className)
            val newMethods = PlayerListener::class.java.methods.filter { it.isDefault }
            newMethods.forEach { method ->
                // Throws AbstractMethodError if the method has no default body
                assertNull("$className.${method.name}", method.invoke(listener))
            }
            assertEquals(720, listener.playerHeight())
        }
    }
}
