package com.sohu.cache.cloud.operation;

import com.sohu.cache.cloud.common.ApiResponse;
import com.sohu.cache.cloud.operation.dto.OperationVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.async.DeferredResult;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 异步操作长轮询等待注册表（§3.18）：
 * 基于 Servlet Async DeferredResult 实现无阻塞等待，采用“先注册后复查”避免唤醒丢失竞争。
 */
@Component
public class OperationWaitRegistry {

    private static final Logger log = LoggerFactory.getLogger(OperationWaitRegistry.class);

    private final ConcurrentHashMap<Long, Set<WaitEntry>> waitersByOpId =
            new ConcurrentHashMap<Long, Set<WaitEntry>>();

    public DeferredResult<ApiResponse<OperationVO>> registerSingle(Long operationId,
                                                                   int waitSeconds,
                                                                   Supplier<OperationVO> recheckSupplier) {
        DeferredResult<ApiResponse<OperationVO>> deferred =
                new DeferredResult<ApiResponse<OperationVO>>(waitSeconds * 1000L);
        Set<Long> watched = Collections.singleton(operationId);
        WaitEntry entry = new WaitEntry(watched, () -> {
            if (deferred.isSetOrExpired()) {
                return true;
            }
            OperationVO latest = recheckSupplier.get();
            if (latest != null && OperationService.isTerminal(latest.getStatus())) {
                deferred.setResult(ApiResponse.ok(latest));
                return true;
            }
            return false;
        });

        deferred.onTimeout(() -> {
            removeEntry(entry);
            try {
                deferred.setResult(ApiResponse.ok(recheckSupplier.get()));
            } catch (Exception ex) {
                log.warn("长轮询超时回读操作失败: opId={}, reason={}", operationId, ex.getMessage());
            }
        });
        deferred.onError(ex -> removeEntry(entry));
        deferred.onCompletion(() -> removeEntry(entry));

        // 1. 先注册等待者
        addEntry(entry);

        // 2. 立即复查（消除注册前操作已终态的竞态窗口）
        try {
            if (entry.tryComplete()) {
                removeEntry(entry);
            }
        } catch (Exception ex) {
            // 复查失败（如操作行已被清理）必须清理等待者并把异常交回容器，
            // 否则 DeferredResult 永远不会完成，等待者会永久留在注册表里
            removeEntry(entry);
            log.warn("长轮询注册后复查失败: opId={}, reason={}", operationId, ex.getMessage());
            deferred.setErrorResult(ex);
        }
        return deferred;
    }

    public DeferredResult<ApiResponse<Object>> registerBatch(List<Long> operationIds,
                                                             int waitSeconds,
                                                             String waitFor,
                                                             Supplier<List<OperationVO>> recheckSupplier) {
        DeferredResult<ApiResponse<Object>> deferred =
                new DeferredResult<ApiResponse<Object>>(waitSeconds * 1000L);
        boolean waitAll = !"any".equalsIgnoreCase(waitFor);
        Set<Long> watched = new LinkedHashSet<Long>(operationIds);
        WaitEntry entry = new WaitEntry(watched, () -> {
            if (deferred.isSetOrExpired()) {
                return true;
            }
            List<OperationVO> latest = recheckSupplier.get();
            if (isBatchSatisfied(latest, watched.size(), waitAll)) {
                deferred.setResult(ApiResponse.<Object>ok(latest));
                return true;
            }
            return false;
        });

        deferred.onTimeout(() -> {
            removeEntry(entry);
            try {
                deferred.setResult(ApiResponse.<Object>ok(recheckSupplier.get()));
            } catch (Exception ex) {
                log.warn("批量长轮询超时回读操作失败: opIds={}, reason={}", operationIds, ex.getMessage());
            }
        });
        deferred.onError(ex -> removeEntry(entry));
        deferred.onCompletion(() -> removeEntry(entry));

        addEntry(entry);
        try {
            if (entry.tryComplete()) {
                removeEntry(entry);
            }
        } catch (Exception ex) {
            // 同单条路径：复查异常必须清理等待者，避免注册表无界增长
            removeEntry(entry);
            log.warn("批量长轮询注册后复查失败: opIds={}, reason={}", operationIds, ex.getMessage());
            deferred.setErrorResult(ex);
        }
        return deferred;
    }

    /**
     * 操作到达终态（SUCCESS/FAILED）时唤醒所有关注该 operationId 的长轮询请求
     */
    public void notifyTerminal(Long operationId) {
        if (operationId == null) {
            return;
        }
        Set<WaitEntry> set = waitersByOpId.get(operationId);
        if (set == null || set.isEmpty()) {
            return;
        }
        List<WaitEntry> snapshot = new ArrayList<WaitEntry>(set);
        for (WaitEntry entry : snapshot) {
            try {
                if (entry.tryComplete()) {
                    removeEntry(entry);
                }
            } catch (Exception ex) {
                log.warn("唤醒长轮询等待者失败: opId={}, reason={}", operationId, ex.getMessage());
            }
        }
    }

    public int activeWaiterCount(Long operationId) {
        Set<WaitEntry> set = waitersByOpId.get(operationId);
        return set == null ? 0 : set.size();
    }

    public static boolean isBatchSatisfied(List<OperationVO> ops, int expectedCount, boolean waitAll) {
        if (ops == null || ops.isEmpty()) {
            return false;
        }
        if (waitAll) {
            if (ops.size() < expectedCount) {
                return false;
            }
            for (OperationVO op : ops) {
                if (op == null || !OperationService.isTerminal(op.getStatus())) {
                    return false;
                }
            }
            return true;
        }
        for (OperationVO op : ops) {
            if (op != null && OperationService.isTerminal(op.getStatus())) {
                return true;
            }
        }
        return false;
    }

    private void addEntry(WaitEntry entry) {
        for (Long opId : entry.watchedOpIds) {
            waitersByOpId.compute(opId, (k, existing) -> {
                Set<WaitEntry> set = existing == null ? ConcurrentHashMap.<WaitEntry>newKeySet() : existing;
                set.add(entry);
                return set;
            });
        }
    }

    private void removeEntry(WaitEntry entry) {
        for (Long opId : entry.watchedOpIds) {
            waitersByOpId.computeIfPresent(opId, (k, existing) -> {
                existing.remove(entry);
                return existing.isEmpty() ? null : existing;
            });
        }
    }

    private static final class WaitEntry {
        final Set<Long> watchedOpIds;
        final Supplier<Boolean> evaluator;

        WaitEntry(Set<Long> watchedOpIds, Supplier<Boolean> evaluator) {
            this.watchedOpIds = watchedOpIds;
            this.evaluator = evaluator;
        }

        boolean tryComplete() {
            return Boolean.TRUE.equals(evaluator.get());
        }
    }
}
