package cn.nukkit;

import org.mockito.Mockito;
import org.mockito.listeners.MockCreationListener;
import org.mockito.mock.MockCreationSettings;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 跟踪测试线程创建的 mock，以便在测试类边界统一 {@code reset}。
 * <p>
 * Mockito 的 inline mock maker 用弱键登记每个 mock，但 handler 经调用实参和 stubbing 强引用其它 mock，
 * 键因此永不被回收；整套测试跑在同一个 JVM 里时存活堆会线性涨到 1 GB 以上。
 * <p>
 * Tracks mocks created on the test thread so they can be reset at test-class boundaries.
 * <p>
 * Mockito's inline mock maker registers every mock under a weak key, yet each handler strongly references
 * other mocks through invocation arguments and stubbings, so keys are never collected; with the whole suite
 * in one JVM the live heap grows linearly past 1 GB.
 */
public final class MockInvocationSweeper implements MockCreationListener {

    private static final List<WeakReference<Object>> created = Collections.synchronizedList(new ArrayList<>());

    static {
        Mockito.framework().addListener(new MockInvocationSweeper());
    }

    private MockInvocationSweeper() {}

    @Override
    public void onMockCreated(Object mock, MockCreationSettings settings) {
        created.add(new WeakReference<>(mock));
    }

    /**
     * reset 仍被引用的 mock，并丢弃已被回收的跟踪项。
     * <p>
     * Resets every tracked mock that is still referenced and forgets the collected ones.
     */
    public static void resetAll() {
        List<Object> live = new ArrayList<>();
        synchronized (created) {
            created.removeIf(ref -> {
                Object mock = ref.get();
                if (mock == null) {
                    return true;
                }
                live.add(mock);
                return false;
            });
        }
        if (!live.isEmpty()) {
            Mockito.reset(live.toArray());
        }
    }
}
