package com.sohu.cache.cloud.operation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.util.concurrent.Striped;
import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.common.PageResult;
import com.sohu.cache.cloud.operation.dao.CloudOperationDao;
import com.sohu.cache.cloud.operation.dto.OperationVO;
import com.sohu.cache.cloud.operation.entity.CloudOperation;
import com.sohu.cache.cloud.provider.ProviderException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.concurrent.locks.Lock;
import java.util.function.Function;

/**
 * 异步操作引擎：负责并发互斥检查、PENDING->RUNNING/SUCCESS/FAILED 状态流转与查询
 */
@Service
public class OperationService {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_RUNNING = "RUNNING";
    public static final String STATUS_SUCCESS = "SUCCESS";
    public static final String STATUS_FAILED = "FAILED";

    /**
     * 幂等查找的时间窗口：覆盖进行中操作的最长存活时间（默认操作超时 30 分钟）并留出余量
     */
    private static final Duration IDEMPOTENCY_LOOKBACK = Duration.ofMinutes(60);
    /**
     * 幂等查找的候选操作条数上限
     */
    private static final int IDEMPOTENCY_CANDIDATE_LIMIT = 50;
    /**
     * 解析操作结果 JSON 用的解析器（静态共享，线程安全）
     */
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final CloudOperationDao operationDao;
    private final OperationWaitRegistry waitRegistry;
    private final Clock clock;
    private final Striped<Lock> submitLocks = Striped.lock(64);

    @Autowired
    public OperationService(CloudOperationDao operationDao, OperationWaitRegistry waitRegistry) {
        this(operationDao, waitRegistry, Clock.systemUTC());
    }

    public OperationService(CloudOperationDao operationDao) {
        this(operationDao, null, Clock.systemUTC());
    }

    public OperationService(CloudOperationDao operationDao, Clock clock) {
        this(operationDao, null, clock);
    }

    public OperationService(CloudOperationDao operationDao, OperationWaitRegistry waitRegistry, Clock clock) {
        this.operationDao = operationDao;
        this.waitRegistry = waitRegistry;
        this.clock = clock;
    }

    public static boolean isTerminal(String status) {
        return STATUS_SUCCESS.equals(status) || STATUS_FAILED.equals(status);
    }

    /**
     * 查找可以复用的创建类操作（创建接口的幂等去重）：
     * <ul>
     *   <li>候选：同一 (凭证, 区域, 动作) 且 {@code request_json} 中的请求指纹相同；</li>
     *   <li>仍在进行中（{@code PENDING}/{@code RUNNING}）⇒ 直接复用，调用方拿到同一个操作 id；</li>
     *   <li>已成功（{@code SUCCESS}）⇒ 仅在新鲜窗口（{@code successWindow}）内复用，
     *       窗口之外视为「这是一次新的创建意图」，会真正再建一个云资源。</li>
     * </ul>
     *
     * @return 可复用的操作视图；没有可复用的操作时返回 null
     */
    public OperationVO findReusableCreate(Long credentialId,
                                          String regionId,
                                          OperationAction action,
                                          String requestFingerprint,
                                          Duration successWindow) {
        if (credentialId == null || action == null || requestFingerprint == null || requestFingerprint.isEmpty()) {
            return null;
        }
        Instant now = clock.instant();
        List<CloudOperation> candidates = operationDao.selectRecentByAction(
                credentialId, regionId, action.name(), IDEMPOTENCY_LOOKBACK.toMinutes(), IDEMPOTENCY_CANDIDATE_LIMIT);
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        for (CloudOperation op : candidates) {
            if (op == null || op.getId() == null) {
                continue;
            }
            if (!requestFingerprint.equals(RequestFingerprint.extract(op.getRequestJson()))) {
                continue;
            }
            String status = op.getStatus();
            if (STATUS_PENDING.equalsIgnoreCase(status) || STATUS_RUNNING.equalsIgnoreCase(status)) {
                return toVo(op);
            }
            if (STATUS_SUCCESS.equalsIgnoreCase(status) && isWithinWindow(op, now, successWindow)) {
                return toVo(op);
            }
        }
        return null;
    }

    /**
     * 成功操作是否仍处于新鲜窗口内（以完成时间为准，缺失时退回数据库计算的存活秒数）
     *
     * <p>不用回读的 create_time 做窗口判定：服务器生成的 create_time 在 JDBC 时区与服务端时区
     * 不一致时会被整体平移，会把早已过期的操作误判成「仍在窗口内」。</p>
     */
    private static boolean isWithinWindow(CloudOperation op, Instant now, Duration window) {
        if (window == null || window.isNegative() || window.isZero()) {
            return false;
        }
        Date finishedAt = op.getFinishTime();
        if (finishedAt != null) {
            // 完成时间由适配器自己写入，回读是对称的
            return !finishedAt.toInstant().isBefore(now.minus(window));
        }
        Long elapsedSeconds = op.getElapsedSeconds();
        if (elapsedSeconds != null) {
            return elapsedSeconds <= window.getSeconds();
        }
        Date createdAt = op.getCreateTime();
        if (createdAt == null) {
            return false;
        }
        return !createdAt.toInstant().isBefore(now.minus(window));
    }

    public boolean hasRunning(String resourceType, String resourceId, Long createOperationId) {
        if (resourceId != null && !resourceId.isEmpty()
                && operationDao.countRunningByResource(resourceType, resourceId) > 0) {
            return true;
        }
        return createOperationId != null && operationDao.isRunning(createOperationId) > 0;
    }

    /**
     * 提交异步操作：检查同资源并发互斥 -> 插入 PENDING -> 执行同步调用 -> 回填结果并转 RUNNING（或直接 SUCCESS）
     */
    public OperationVO submit(OperationAction action,
                              Long credentialId,
                              String providerCode,
                              String regionId,
                              String resourceId,
                              Long createOperationId,
                              String safeRequestJson,
                              String createdBy,
                              Function<CloudOperation, SyncOutcome> syncPart) {
        CloudOperation op = new CloudOperation();
        Lock lock = resolveSubmitLock(action.getResourceType(), resourceId, createOperationId);
        lock.lock();
        try {
            if (hasRunning(action.getResourceType(), resourceId, createOperationId)) {
                throw new CpaException(ErrorCode.CONFLICT, "该资源存在进行中的操作，请等待完成后重试");
            }

            Date now = Date.from(clock.instant());
            op.setCredentialId(credentialId);
            op.setProviderCode(providerCode);
            op.setRegionId(regionId);
            op.setResourceType(action.getResourceType());
            op.setResourceId(resourceId);
            op.setAction(action.name());
            op.setStatus(STATUS_PENDING);
            op.setTargetStatus(action.getTargetStatus());
            op.setRequestJson(truncate(safeRequestJson, 4096));
            op.setCreatedBy(createdBy);
            op.setCreateTime(now);
            op.setUpdateTime(now);
            operationDao.insert(op);
        } finally {
            lock.unlock();
        }

        try {
            SyncOutcome outcome = syncPart.apply(op);
            String outcomeResourceId = outcome != null ? outcome.getResourceId() : null;
            // 结局未携带 resource_id 时必须保留提交时的值，否则会抹掉互斥键
            String finalResourceId = (outcomeResourceId == null || outcomeResourceId.isEmpty())
                    ? resourceId : outcomeResourceId;
            String providerReqId = outcome != null ? outcome.getProviderRequestId() : null;
            String providerTaskId = outcome != null ? outcome.getProviderTaskId() : null;
            String resultJson = outcome != null ? truncate(outcome.getResultJson(), 4096) : null;

            String nextStatus = action.isPolledOnCreate() ? STATUS_RUNNING : STATUS_SUCCESS;
            Date finishTime = action.isPolledOnCreate() ? null : Date.from(clock.instant());

            operationDao.updateAfterSubmit(op.getId(), nextStatus, finalResourceId,
                    providerReqId, providerTaskId, resultJson, finishTime);

            op.setStatus(nextStatus);
            op.setResourceId(finalResourceId);
            op.setProviderRequestId(providerReqId);
            op.setProviderTaskId(providerTaskId);
            op.setResultJson(resultJson);
            op.setFinishTime(finishTime);

            OperationVO vo = toVo(op);
            if (outcome != null && outcome.getVmIds() != null && !outcome.getVmIds().isEmpty()) {
                vo.setVmIds(outcome.getVmIds());
            }
            return vo;
        } catch (PartialFailureException ex) {
            ProviderException cause = ex.getProviderException();
            Date finishTime = Date.from(clock.instant());
            operationDao.updateStatus(op.getId(), STATUS_FAILED,
                    truncate(cause.getProviderErrorCode(), 64),
                    truncate(cause.getProviderMessage(), 1024),
                    truncate(ex.getPartialResultJson(), 4096), finishTime);
            throw cause;
        } catch (ProviderException ex) {
            Date finishTime = Date.from(clock.instant());
            operationDao.updateStatus(op.getId(), STATUS_FAILED,
                    truncate(ex.getProviderErrorCode(), 64),
                    truncate(ex.getProviderMessage(), 1024),
                    null, finishTime);
            throw ex;
        } catch (CpaException ex) {
            Date finishTime = Date.from(clock.instant());
            operationDao.updateStatus(op.getId(), STATUS_FAILED,
                    ex.getCode().name(),
                    truncate(ex.getMessage(), 1024),
                    null, finishTime);
            throw ex;
        } catch (RuntimeException ex) {
            Date finishTime = Date.from(clock.instant());
            operationDao.updateStatus(op.getId(), STATUS_FAILED,
                    ErrorCode.INTERNAL_ERROR.name(),
                    truncate(ex.getMessage(), 1024),
                    null, finishTime);
            throw ex;
        }
    }

    public static PartialFailureException partialFailure(ProviderException cause, String partialResultJson) {
        return new PartialFailureException(cause, partialResultJson);
    }

    private Lock resolveSubmitLock(String resourceType, String resourceId, Long createOperationId) {
        String key;
        if (resourceId != null && !resourceId.isEmpty()) {
            key = resourceType + ":" + resourceId;
        } else if (createOperationId != null) {
            key = resourceType + ":op:" + createOperationId;
        } else {
            key = resourceType + ":new";
        }
        return submitLocks.get(key);
    }

    public OperationVO get(Long id) {
        CloudOperation op = operationDao.selectById(id);
        if (op == null) {
            throw new CpaException(ErrorCode.NOT_FOUND, "操作记录不存在: " + id);
        }
        return toVo(op);
    }

    public List<OperationVO> listByIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Collections.emptyList();
        }
        List<CloudOperation> rows = operationDao.selectByIds(ids);
        List<OperationVO> result = new ArrayList<OperationVO>(rows.size());
        for (CloudOperation row : rows) {
            result.add(toVo(row));
        }
        return result;
    }

    public PageResult<OperationVO> page(String status, String resourceType, String resourceId, int page, int size) {
        PageOffset pageOffset = PageOffset.of(page, size);

        long total = operationDao.countPage(status, resourceType, resourceId);
        List<CloudOperation> rows = total == 0
                ? Collections.<CloudOperation>emptyList()
                : operationDao.selectPage(status, resourceType, resourceId, pageOffset.getOffset(), pageOffset.getSize());
        List<OperationVO> items = new ArrayList<OperationVO>(rows.size());
        for (CloudOperation row : rows) {
            items.add(toVo(row));
        }
        return PageResult.of(total, pageOffset.getPage(), pageOffset.getSize(), items);
    }

    public void markSuccess(Long operationId, String resultJson) {
        operationDao.updateStatus(operationId, STATUS_SUCCESS, null, null,
                truncate(resultJson, 4096), Date.from(clock.instant()));
        notifyWaiters(operationId);
    }

    public void markFailed(Long operationId, String errorCode, String errorMessage, String resultJson) {
        operationDao.updateStatus(operationId, STATUS_FAILED,
                truncate(errorCode, 64), truncate(errorMessage, 1024),
                truncate(resultJson, 4096), Date.from(clock.instant()));
        notifyWaiters(operationId);
    }

    private void notifyWaiters(Long operationId) {
        if (waitRegistry != null && operationId != null) {
            waitRegistry.notifyTerminal(operationId);
        }
    }

    public void touch(Long operationId) {
        operationDao.touch(operationId);
    }

    public OperationVO toVo(CloudOperation op) {
        OperationVO vo = new OperationVO();
        vo.setId(op.getId());
        vo.setCredentialId(op.getCredentialId());
        vo.setProviderCode(op.getProviderCode());
        vo.setRegionId(op.getRegionId());
        vo.setResourceType(op.getResourceType());
        vo.setResourceId(op.getResourceId());
        vo.setAction(op.getAction());
        vo.setStatus(op.getStatus());
        vo.setTargetStatus(op.getTargetStatus());
        vo.setVmIds(extractVmIds(op.getResultJson()));
        vo.setProviderRequestId(op.getProviderRequestId());
        vo.setProviderTaskId(op.getProviderTaskId());
        vo.setErrorCode(op.getErrorCode());
        vo.setErrorMessage(op.getErrorMessage());
        vo.setCreatedBy(op.getCreatedBy());
        vo.setCreateTime(op.getCreateTime());
        vo.setUpdateTime(op.getUpdateTime());
        vo.setFinishTime(op.getFinishTime());
        return vo;
    }

    /**
     * 从操作结果 JSON 中取出批量创建涉及的虚机行 id（取不到返回 null）
     */
    public static List<Long> extractVmIds(String resultJson) {
        if (resultJson == null || resultJson.trim().isEmpty()) {
            return null;
        }
        try {
            JsonNode root = OBJECT_MAPPER.readTree(resultJson);
            JsonNode arr = root.path("vmIds");
            if (!arr.isArray()) {
                return null;
            }
            List<Long> ids = new ArrayList<Long>(arr.size());
            for (JsonNode n : arr) {
                if (n.canConvertToLong()) {
                    ids.add(n.asLong());
                }
            }
            return ids;
        } catch (IOException ignored) {
            return null;
        }
    }

    private static String truncate(String s, int maxLen) {
        if (s == null || s.length() <= maxLen) {
            return s;
        }
        return s.substring(0, maxLen);
    }

    /**
     * 同步阶段返回结果
     */
    public static final class SyncOutcome {
        private final String resourceId;
        private final List<Long> vmIds;
        private final String providerRequestId;
        private final String providerTaskId;
        private final String resultJson;

        public SyncOutcome(String resourceId,
                           List<Long> vmIds,
                           String providerRequestId,
                           String providerTaskId,
                           String resultJson) {
            this.resourceId = resourceId;
            this.vmIds = vmIds;
            this.providerRequestId = providerRequestId;
            this.providerTaskId = providerTaskId;
            this.resultJson = resultJson;
        }

        public static SyncOutcome single(String resourceId) {
            return new SyncOutcome(resourceId, null, null, null, null);
        }

        public static SyncOutcome batch(String resourceId, List<Long> vmIds, String resultJson) {
            return new SyncOutcome(resourceId, vmIds, null, null, resultJson);
        }

        public String getResourceId() {
            return resourceId;
        }

        public List<Long> getVmIds() {
            return vmIds;
        }

        public String getProviderRequestId() {
            return providerRequestId;
        }

        public String getProviderTaskId() {
            return providerTaskId;
        }

        public String getResultJson() {
            return resultJson;
        }
    }

    /**
     * 携带部分成功结果快照的厂商异常包装，用于在标记 FAILED 时保留已创建资源 ID
     */
    public static final class PartialFailureException extends RuntimeException {
        private final ProviderException providerException;
        private final String partialResultJson;

        public PartialFailureException(ProviderException providerException, String partialResultJson) {
            super(providerException.getMessage(), providerException);
            this.providerException = providerException;
            this.partialResultJson = partialResultJson;
        }

        public ProviderException getProviderException() {
            return providerException;
        }

        public String getPartialResultJson() {
            return partialResultJson;
        }
    }
}
