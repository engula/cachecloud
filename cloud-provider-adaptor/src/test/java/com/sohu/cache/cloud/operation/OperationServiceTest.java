package com.sohu.cache.cloud.operation;

import com.sohu.cache.cloud.common.CpaException;
import com.sohu.cache.cloud.common.ErrorCode;
import com.sohu.cache.cloud.operation.dao.CloudOperationDao;
import com.sohu.cache.cloud.operation.dto.OperationVO;
import com.sohu.cache.cloud.operation.entity.CloudOperation;
import com.sohu.cache.cloud.provider.ProviderException;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * OperationService 单元测试
 */
@RunWith(MockitoJUnitRunner.class)
public class OperationServiceTest {

    @Mock
    private CloudOperationDao operationDao;

    private OperationService service;

    @Before
    public void setUp() {
        Clock fixedClock = Clock.fixed(Instant.ofEpochSecond(1730419200L), ZoneOffset.UTC);
        service = new OperationService(operationDao, fixedClock);
    }

    @Test
    public void rejectsSubmitWithConflictWhenResourceHasRunningOperation() {
        when(operationDao.countRunningByResource("VM", "i-1")).thenReturn(1L);

        assertThatThrownBy(() -> service.submit(
                OperationAction.STOP_VM, 1L, "docker", "local", "i-1", null, "{}", "cachecloud-web",
                op -> OperationService.SyncOutcome.single("i-1")))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.CONFLICT);

        verify(operationDao, never()).insert(any());
    }

    @Test
    public void rejectsSubmitWithConflictWhenCreateOperationIsStillRunning() {
        when(operationDao.countRunningByResource("VM", "i-1")).thenReturn(0L);
        when(operationDao.isRunning(99L)).thenReturn(1);

        assertThatThrownBy(() -> service.submit(
                OperationAction.STOP_VM, 1L, "docker", "local", "i-1", 99L, "{}", "cachecloud-web",
                op -> OperationService.SyncOutcome.single("i-1")))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.CONFLICT);
    }

    @Test
    public void transitionsPendingToRunningForPolledAction() {
        when(operationDao.insert(any(CloudOperation.class))).thenAnswer(inv -> {
            CloudOperation op = inv.getArgument(0);
            op.setId(42L);
            return 1;
        });

        OperationVO vo = service.submit(
                OperationAction.CREATE_VM, 1L, "docker", "local", null, null, "{\"count\":1}", "cachecloud-web",
                op -> OperationService.SyncOutcome.batch(null, Collections.singletonList(101L), "{\"vmIds\":[101]}"));

        assertThat(vo.getId()).isEqualTo(42L);
        assertThat(vo.getStatus()).isEqualTo("RUNNING");
        assertThat(vo.getTargetStatus()).isEqualTo("RUNNING");
        assertThat(vo.getVmIds()).containsExactly(101L);
        verify(operationDao).updateAfterSubmit(eq(42L), eq("RUNNING"), eq(null), any(), any(), eq("{\"vmIds\":[101]}"), eq(null));
    }

    @Test
    public void marksRebootVmSuccessImmediatelyWithoutPolling() {
        when(operationDao.countRunningByResource("VM", "i-1")).thenReturn(0L);
        when(operationDao.insert(any(CloudOperation.class))).thenAnswer(inv -> {
            CloudOperation op = inv.getArgument(0);
            op.setId(55L);
            return 1;
        });

        OperationVO vo = service.submit(
                OperationAction.REBOOT_VM, 1L, "docker", "local", "i-1", null, "{}", "cachecloud-web",
                op -> OperationService.SyncOutcome.single("i-1"));

        assertThat(vo.getStatus()).isEqualTo("SUCCESS");
        assertThat(vo.getFinishTime()).isNotNull();
        verify(operationDao).updateAfterSubmit(eq(55L), eq("SUCCESS"), eq("i-1"), any(), any(), any(), any(Date.class));
    }

    @Test
    public void marksOperationFailedAndRethrowsWhenSyncPartThrowsProviderException() {
        when(operationDao.countRunningByResource("VM", "i-1")).thenReturn(0L);
        when(operationDao.insert(any(CloudOperation.class))).thenAnswer(inv -> {
            CloudOperation op = inv.getArgument(0);
            op.setId(66L);
            return 1;
        });

        assertThatThrownBy(() -> service.submit(
                OperationAction.START_VM, 1L, "docker", "local", "i-1", null, "{}", "cachecloud-web",
                op -> {
                    throw new ProviderException("docker", "StartFailed", "启动失败");
                }))
                .isInstanceOf(ProviderException.class);

        // 厂商原始错误码保持厂商侧原始值（CPA 级错误码才使用 ErrorCode 枚举名）
        verify(operationDao).updateStatus(eq(66L), eq("FAILED"), eq("StartFailed"),
                eq("启动失败"), any(), any(Date.class));
    }

    @Test
    public void keepsSubmittedResourceIdWhenOutcomeCarriesNoResourceId() {
        when(operationDao.countRunningByResource("VM", "i-1")).thenReturn(0L);
        when(operationDao.insert(any(CloudOperation.class))).thenAnswer(inv -> {
            CloudOperation op = inv.getArgument(0);
            op.setId(67L);
            return 1;
        });

        OperationVO vo = service.submit(
                OperationAction.START_VM, 1L, "docker", "local", "i-1", null, "{}", "cachecloud-web",
                op -> OperationService.SyncOutcome.single(null));

        assertThat(vo.getResourceId()).isEqualTo("i-1");
        verify(operationDao).updateAfterSubmit(eq(67L), eq("RUNNING"), eq("i-1"), any(), any(), any(), eq(null));
    }

    @Test
    public void rejectsPageWhoseOffsetOverflowsInt() {
        assertThatThrownBy(() -> service.page(null, null, null, Integer.MAX_VALUE, 200))
                .isInstanceOf(CpaException.class)
                .matches(e -> ((CpaException) e).getCode() == ErrorCode.INVALID_PARAM);
        verify(operationDao, never()).selectPage(any(), any(), any(), anyInt(), anyInt());
    }

    @Test
    public void findsReusableCreateOperationWithSameFingerprintWhileStillRunning() {
        when(operationDao.selectRecentByAction(eq(1L), eq("local"), eq("CREATE_VPC"), anyLong(), anyInt()))
                .thenReturn(Collections.singletonList(createOp(81L, "RUNNING", fingerprintJson("fp-1"))));

        OperationVO vo = service.findReusableCreate(1L, "local", OperationAction.CREATE_VPC,
                "fp-1", Duration.ofMinutes(5));

        assertThat(vo).isNotNull();
        assertThat(vo.getId()).isEqualTo(81L);
    }

    @Test
    public void findsReusableCreateOperationWhenSuccessfulWithinFreshnessWindow() {
        CloudOperation op = createOp(82L, "SUCCESS", fingerprintJson("fp-1"));
        op.setFinishTime(Date.from(Instant.ofEpochSecond(1730419200L - 60)));
        when(operationDao.selectRecentByAction(eq(1L), eq("local"), eq("CREATE_VPC"), anyLong(), anyInt()))
                .thenReturn(Collections.singletonList(op));

        OperationVO vo = service.findReusableCreate(1L, "local", OperationAction.CREATE_VPC,
                "fp-1", Duration.ofMinutes(5));

        assertThat(vo).isNotNull();
        assertThat(vo.getId()).isEqualTo(82L);
    }

    @Test
    public void ignoresSuccessfulCreateOperationOutsideFreshnessWindow() {
        CloudOperation op = createOp(83L, "SUCCESS", fingerprintJson("fp-1"));
        op.setFinishTime(Date.from(Instant.ofEpochSecond(1730419200L - 600)));
        when(operationDao.selectRecentByAction(eq(1L), eq("local"), eq("CREATE_VPC"), anyLong(), anyInt()))
                .thenReturn(Collections.singletonList(op));

        OperationVO vo = service.findReusableCreate(1L, "local", OperationAction.CREATE_VPC,
                "fp-1", Duration.ofMinutes(5));

        assertThat(vo).isNull();
    }

    @Test
    public void ignoresFailedCreateOperationWithSameFingerprint() {
        when(operationDao.selectRecentByAction(eq(1L), eq("local"), eq("CREATE_VPC"), anyLong(), anyInt()))
                .thenReturn(Collections.singletonList(createOp(84L, "FAILED", fingerprintJson("fp-1"))));

        OperationVO vo = service.findReusableCreate(1L, "local", OperationAction.CREATE_VPC,
                "fp-1", Duration.ofMinutes(5));

        assertThat(vo).isNull();
    }

    @Test
    public void ignoresCreateOperationWithDifferentFingerprint() {
        when(operationDao.selectRecentByAction(eq(1L), eq("local"), eq("CREATE_VPC"), anyLong(), anyInt()))
                .thenReturn(Collections.singletonList(createOp(85L, "RUNNING", fingerprintJson("fp-other"))));

        OperationVO vo = service.findReusableCreate(1L, "local", OperationAction.CREATE_VPC,
                "fp-1", Duration.ofMinutes(5));

        assertThat(vo).isNull();
    }

    private CloudOperation createOp(Long id, String status, String requestJson) {
        CloudOperation op = new CloudOperation();
        op.setId(id);
        op.setCredentialId(1L);
        op.setProviderCode("mock");
        op.setRegionId("local");
        op.setAction(OperationAction.CREATE_VPC.name());
        op.setResourceType(OperationAction.CREATE_VPC.getResourceType());
        op.setStatus(status);
        op.setRequestJson(requestJson);
        op.setCreateTime(Date.from(Instant.ofEpochSecond(1730419200L)));
        return op;
    }

    private String fingerprintJson(String fingerprint) {
        return "{\"action\":\"CREATE_VPC\",\"requestFingerprint\":\"" + fingerprint + "\"}";
    }

    @Test
    public void notifiesWaitRegistryWhenOperationFails() {
        OperationWaitRegistry waitRegistry = mock(OperationWaitRegistry.class);
        OperationService serviceWithRegistry =
                new OperationService(operationDao, waitRegistry, Clock.fixed(Instant.ofEpochSecond(1730419200L), ZoneOffset.UTC));

        serviceWithRegistry.markFailed(77L, OperationErrorCode.TIMEOUT, "超时", null);

        verify(waitRegistry).notifyTerminal(77L);
    }
}
