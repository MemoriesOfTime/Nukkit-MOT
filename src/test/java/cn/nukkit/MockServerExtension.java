package cn.nukkit;

import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Auto-detected JUnit extension that boots {@link MockServer} before any test runs.
 * <p>
 * Classes such as {@code cn.nukkit.entity.data.Skin} read {@code Server.getInstance()}
 * from static initializers and setters, so the first test class to load them crashes
 * with {@code ExceptionInInitializerError} unless a server instance already exists.
 * Which test class runs first depends on surefire's filesystem ordering (differs
 * between macOS and Linux CI runners), so relying on some test calling
 * {@link MockServer#init()} first is fragile. Registering this extension globally
 * via {@code META-INF/services} plus {@code junit.jupiter.extensions.autodetection.enabled}
 * guarantees the mock server is installed before the first test of every class.
 * <p>
 * Calls {@link MockServer#init()} (idempotent, also restores a cleared
 * {@code Server.instance}).
 * <p>
 * 每个外层测试类开始前重置此前创建的全部 mock 并恢复 {@link MockServer} 的默认 stubbing，
 * 所以测试类之间不得依赖彼此留下的 stubbing 或调用记录。
 * <p>
 * Before each outermost test class every earlier mock is reset and the {@link MockServer}
 * defaults are restored, so test classes must not depend on stubbings or recordings left by
 * other classes.
 */
public class MockServerExtension implements BeforeAllCallback, BeforeEachCallback {

    @Override
    public void beforeAll(ExtensionContext context) {
        // 嵌套类共用外层类 @BeforeAll 建立的状态，只在外层类的边界上清理
        // Nested classes share the state their outer class set up in @BeforeAll, so only sweep at outer boundaries
        if (isOutermostClass(context)) {
            MockInvocationSweeper.resetAll();
            MockServer.reset();
        }
        MockServer.init();
    }

    @Override
    public void beforeEach(ExtensionContext context) {
        MockServer.init();
    }

    private static boolean isOutermostClass(ExtensionContext context) {
        return context.getParent().map(parent -> parent.getTestClass().isEmpty()).orElse(true);
    }
}
