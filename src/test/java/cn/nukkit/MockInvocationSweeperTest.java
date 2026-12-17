package cn.nukkit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 验证测试类边界的 mock 清理：外层类开始时重置此前创建的 mock 并恢复共享 Server 的默认值，
 * 嵌套类的边界不动外层类的状态。
 * <p>
 * Verifies the class-boundary mock sweep: an outer class start resets earlier mocks and restores the
 * shared server defaults, while a nested boundary leaves the outer class's state alone.
 */
class MockInvocationSweeperTest {

    @Test
    void resetAllDropsStubbingsOfEveryTrackedMock() {
        Server server = mock(Server.class);
        when(server.getTick()).thenReturn(7);

        MockInvocationSweeper.resetAll();

        assertEquals(0, server.getTick());
    }

    @Test
    void sweepsAtOutermostClassBoundaryAndRestoresSharedServerDefaults() {
        Server stubbed = mock(Server.class);
        when(stubbed.getTick()).thenReturn(7);
        ExtensionContext outer = classContext(null);

        new MockServerExtension().beforeAll(classContext(outer));
        assertEquals(7, stubbed.getTick());

        new MockServerExtension().beforeAll(outer);
        assertEquals(0, stubbed.getTick());
        assertNotNull(MockServer.get().getPluginManager());
    }

    private static ExtensionContext classContext(ExtensionContext parent) {
        ExtensionContext context = mock(ExtensionContext.class);
        when(context.getTestClass()).thenReturn(Optional.of(MockInvocationSweeperTest.class));
        when(context.getParent()).thenReturn(Optional.ofNullable(parent));
        return context;
    }
}
