package dev.gyro.core.a2ui

import androidx.a2ui.compose.ui.A2uiCatalog
import androidx.a2ui.engine.platform.A2uiCoreComponentRegistry
import androidx.a2ui.engine.platform.A2uiCoreDataModel
import androidx.a2ui.engine.processor.A2uiCoreMessageProcessor
import androidx.a2ui.model.protocol.A2uiComponentPayload
import androidx.a2ui.model.protocol.A2uiCreateSurfaceMessage
import androidx.a2ui.model.protocol.A2uiDataPath
import androidx.a2ui.model.protocol.A2uiException
import androidx.a2ui.model.protocol.A2uiUpdateComponentsMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 最小可行性验证：证明 androidx.a2ui 1.0.0-alpha03 在当前 AGP 9.3.2 / compileSdk 37.2 下
 * 可解析、可编译，且 createSurface + updateComponents 能被核心处理器接受并产生 surface。
 *
 * 用真实调度器而不是 runTest：surface 的 actor 循环跑在自己的协程作用域里，
 * 虚拟时间调度器无法推进它。
 *
 * 刻意不涉及 JSON 解析与自定义组件：a2ui-model 只提供
 * [androidx.a2ui.model.processor.A2uiJsonReader] 接口（实现需宿主提供），而自定义组件
 * 需要实现 @Composable 的 [androidx.a2ui.compose.ui.A2uiComponent]，属于后续切片的工作。
 */
class A2uiProtocolSmokeTest {

    @Test
    fun createSurfaceAndUpdateComponentsReachTheProcessor() = runBlocking {
        val catalogId = "https://gyro.dev/catalogs/media/v1/catalog.json"
        val registry = FakeComponentRegistry()
        val processor = A2uiCoreMessageProcessor(
            /* catalogs = */ listOf(A2uiCatalog(catalogId, emptyList(), emptyList())),
            /* createDataModel = */ { FakeDataModel() },
            /* createComponentRegistry = */ { registry },
            /* actionInterceptors = */ emptyList(),
        )
        val pump = launch(Dispatchers.Default) { processor.collectMessages() }
        delay(200)

        processor.processMessage(
            A2uiCreateSurfaceMessage("home:test", catalogId, emptyMap(), false)
        )
        processor.processMessage(
            A2uiUpdateComponentsMessage(
                "home:test",
                listOf(A2uiComponentPayload("root", "Column", emptyMap())),
            )
        )

        val surfaces = withTimeout(5_000) {
            processor.activeSurfaces.first { it.isNotEmpty() }
        }
        assertEquals(listOf("home:test"), surfaces.map { it.id })
        // The surface actor consumes updateComponents on its own loop; give it a turn before
        // checking how the payload was routed.
        delay(1_000)
        assertTrue(
            "updateComponents was routed to neither the registry nor the error channel",
            registry.received.isNotEmpty() || registry.errors.isNotEmpty(),
        )
        pump.cancel()
    }

    private class FakeDataModel : A2uiCoreDataModel {
        private val values = mutableMapOf<A2uiDataPath, Any?>()

        override fun update(path: A2uiDataPath, value: Any?) {
            values[path] = value
        }

        override fun get(path: A2uiDataPath): Any? = values[path]

        override fun close() = Unit
    }

    private class FakeComponentRegistry : A2uiCoreComponentRegistry {
        var received: List<A2uiComponentPayload> = emptyList()
        val errors = mutableListOf<String>()

        override fun update(components: List<A2uiComponentPayload>) {
            received = components
        }

        override fun reportError(id: String, exception: A2uiException) {
            errors += "$id: ${exception.message}"
        }

        override fun close() = Unit
    }
}
