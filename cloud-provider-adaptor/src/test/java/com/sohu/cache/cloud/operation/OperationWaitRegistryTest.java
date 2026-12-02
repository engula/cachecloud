package com.sohu.cache.cloud.operation;

import com.sohu.cache.cloud.common.ApiResponse;
import com.sohu.cache.cloud.operation.dto.OperationVO;
import org.junit.Test;
import org.springframework.web.context.request.async.DeferredResult;

import java.util.Arrays;
import java.util.List;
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

    private static OperationVO op(Long id, String status) {
        OperationVO vo = new OperationVO();
        vo.setId(id);
        vo.setStatus(status);
        return vo;
    }
}
