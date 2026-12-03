package com.sohu.cache.cloud.operation;

import com.sohu.cache.cloud.common.ApiResponse;
import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.operation.dto.OperationVO;
import org.junit.Test;
import org.springframework.web.context.request.async.DeferredResult;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * OperationWaitRegistry 单元测试：覆盖单操作唤醒、先注册后复查竞态保护、waitFor=any 与 waitFor=all
 */
public class OperationWaitRegistryTest {

    @Test
    public void wakesSingleWaiterImmediatelyOnTerminalAndRechecksRace() {
        OperationWaitRegistry registry = new OperationWaitRegistry();
        AtomicReference<OperationVO> state = new AtomicReference<OperationVO>(op(42L, "RUNNING"));

        DeferredResult<ApiResponse<OperationVO>> dr = registry.registerSingle(42L, 30, state::get);
        assertThat(dr.hasResult()).isFalse();
        assertThat(registry.activeWaiterCount(42L)).isEqualTo(1);

        state.set(op(42L, "SUCCESS"));
        registry.notifyTerminal(42L);

        assertThat(dr.hasResult()).isTrue();
        @SuppressWarnings("unchecked")
        ApiResponse<OperationVO> resp = (ApiResponse<OperationVO>) dr.getResult();
        assertThat(resp.getData().getStatus()).isEqualTo("SUCCESS");
        assertThat(registry.activeWaiterCount(42L)).isEqualTo(0);

        // 先注册后复查：若注册瞬间已是终态，立即完成且不残留等待者
        DeferredResult<ApiResponse<OperationVO>> immediate = registry.registerSingle(42L, 30, state::get);
        assertThat(immediate.hasResult()).isTrue();
        assertThat(registry.activeWaiterCount(42L)).isEqualTo(0);
    }

    @Test
    public void supportsBatchWaitForAllAndWaitForAny() {
        OperationWaitRegistry registry = new OperationWaitRegistry();
        AtomicReference<OperationVO> op1 = new AtomicReference<OperationVO>(op(1L, "RUNNING"));
        AtomicReference<OperationVO> op2 = new AtomicReference<OperationVO>(op(2L, "RUNNING"));

        DeferredResult<ApiResponse<Object>> waitAll = registry.registerBatch(
                Arrays.asList(1L, 2L), 30, "all", () -> Arrays.asList(op1.get(), op2.get()));
        DeferredResult<ApiResponse<Object>> waitAny = registry.registerBatch(
                Arrays.asList(1L, 2L), 30, "any", () -> Arrays.asList(op1.get(), op2.get()));

        // op1 完成 -> waitAny 立刻唤醒，waitAll 继续等待 op2
        op1.set(op(1L, "SUCCESS"));
        registry.notifyTerminal(1L);
        assertThat(waitAny.hasResult()).isTrue();
        assertThat(waitAll.hasResult()).isFalse();

        // op2 失败（终态）-> waitAll 唤醒并清理所有注册槽位
        op2.set(op(2L, "FAILED"));
        registry.notifyTerminal(2L);
        assertThat(waitAll.hasResult()).isTrue();
        @SuppressWarnings("unchecked")
        ApiResponse<List<OperationVO>> body = (ApiResponse<List<OperationVO>>) waitAll.getResult();
        assertThat(body.getData()).hasSize(2);
        assertThat(registry.activeWaiterCount(1L)).isEqualTo(0);
        assertThat(registry.activeWaiterCount(2L)).isEqualTo(0);
    }

    @Test
    public void concurrentAddAndRemoveNeverDropsSurvivingWaiter() throws Exception {
        OperationWaitRegistry registry = new OperationWaitRegistry();
        AtomicReference<OperationVO> running = new AtomicReference<OperationVO>(op(99L, "RUNNING"));
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<DeferredResult<ApiResponse<OperationVO>>> surviving = new ArrayList<DeferredResult<ApiResponse<OperationVO>>>();
            CountDownLatch start = new CountDownLatch(1);
            CountDownLatch done = new CountDownLatch(4);

            // 2 个线程反复注册并立即完成（触发 removeEntry），2 个线程注册持久等待者
            for (int t = 0; t < 2; t++) {
                pool.submit(() -> {
                    try {
                        start.await();
                        for (int i = 0; i < 200; i++) {
                            registry.registerSingle(99L, 30, () -> op(99L, "SUCCESS"));
                        }
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }
            for (int t = 0; t < 2; t++) {
                pool.submit(() -> {
                    try {
                        start.await();
                        for (int i = 0; i < 50; i++) {
                            DeferredResult<ApiResponse<OperationVO>> dr = registry.registerSingle(99L, 30, running::get);
                            synchronized (surviving) {
                                surviving.add(dr);
                            }
                        }
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }

            start.countDown();
            assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(registry.activeWaiterCount(99L)).isEqualTo(100);

            running.set(op(99L, "SUCCESS"));
            registry.notifyTerminal(99L);

            for (DeferredResult<ApiResponse<OperationVO>> dr : surviving) {
                assertThat(dr.hasResult()).isTrue();
            }
            assertThat(registry.activeWaiterCount(99L)).isEqualTo(0);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void removesWaiterWhenRecheckThrows() {
        OperationWaitRegistry registry = new OperationWaitRegistry();

        DeferredResult<ApiResponse<OperationVO>> dr = registry.registerSingle(42L, 30, () -> {
            throw new CpaException(ErrorCode.NOT_FOUND, "操作记录不存在: 42");
        });

        // 复查异常不得逃出注册流程，等待者必须被清理，避免注册表无界增长
        assertThat(registry.activeWaiterCount(42L)).isEqualTo(0);
        assertThat(dr.hasResult()).isTrue();
    }

    @Test
    public void removesBatchWaiterWhenRecheckThrows() {
        OperationWaitRegistry registry = new OperationWaitRegistry();

        DeferredResult<ApiResponse<Object>> dr = registry.registerBatch(Arrays.asList(1L, 2L), 30, "all", () -> {
            throw new CpaException(ErrorCode.NOT_FOUND, "操作记录不存在");
        });

        assertThat(registry.activeWaiterCount(1L)).isEqualTo(0);
        assertThat(registry.activeWaiterCount(2L)).isEqualTo(0);
        assertThat(dr.hasResult()).isTrue();
    }

    private static OperationVO op(Long id, String status) {
        OperationVO vo = new OperationVO();
        vo.setId(id);
        vo.setStatus(status);
        return vo;
    }
}
