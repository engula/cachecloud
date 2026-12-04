package com.sohu.cache.cloud.credential;

import com.sohu.cache.cloud.common.RequestIdFilter;
import com.sohu.cache.cloud.credential.dao.CloudAuditLogDao;
import com.sohu.cache.cloud.credential.entity.CloudAuditLog;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import org.slf4j.MDC;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

/**
 * AuditLogService 单元测试
 */
@RunWith(MockitoJUnitRunner.class)
public class AuditLogServiceTest {

    @Mock
    private CloudAuditLogDao auditLogDao;

    @After
    public void tearDown() {
        MDC.clear();
    }

    @Test
    public void writesAuditRowWithRequestIdFromMdc() {
        MDC.put(RequestIdFilter.MDC_REQUEST_ID, "req-audit-1");
        AuditLogService service = new AuditLogService(auditLogDao);

        service.log("cachecloud-web", "CREATE", "CREDENTIAL", "42", "name=mock-ak ak=UNIT****1234", "127.0.0.1");

        ArgumentCaptor<CloudAuditLog> captor = ArgumentCaptor.forClass(CloudAuditLog.class);
        verify(auditLogDao).insert(captor.capture());
        CloudAuditLog row = captor.getValue();
        assertThat(row.getClientKey()).isEqualTo("cachecloud-web");
        assertThat(row.getAction()).isEqualTo("CREATE");
        assertThat(row.getResourceType()).isEqualTo("CREDENTIAL");
        assertThat(row.getResourceId()).isEqualTo("42");
        assertThat(row.getDetail()).isEqualTo("name=mock-ak ak=UNIT****1234");
        assertThat(row.getClientIp()).isEqualTo("127.0.0.1");
        assertThat(row.getRequestId()).isEqualTo("req-audit-1");
    }

    @Test
    public void truncatesLongClientIpToColumnWidth() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 80; i++) {
            sb.append('9');
        }
        AuditLogService service = new AuditLogService(auditLogDao);

        service.log("cachecloud-web", "VIEW", "CREDENTIAL", null, "list", sb.toString());

        ArgumentCaptor<CloudAuditLog> captor = ArgumentCaptor.forClass(CloudAuditLog.class);
        verify(auditLogDao).insert(captor.capture());
        String clientIp = captor.getValue().getClientIp();
        assertThat(clientIp).hasSize(64);
        assertThat(clientIp).isEqualTo(sb.substring(0, 64).toString());
    }

    @Test
    public void truncatesLongRequestIdToColumnWidth() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 80; i++) {
            sb.append('r');
        }
        MDC.put(RequestIdFilter.MDC_REQUEST_ID, sb.toString());
        AuditLogService service = new AuditLogService(auditLogDao);

        service.log("cachecloud-web", "VIEW", "CREDENTIAL", null, "list", "127.0.0.1");

        ArgumentCaptor<CloudAuditLog> captor = ArgumentCaptor.forClass(CloudAuditLog.class);
        verify(auditLogDao).insert(captor.capture());
        String requestId = captor.getValue().getRequestId();
        assertThat(requestId).hasSize(64);
        assertThat(requestId).isEqualTo(sb.substring(0, 64).toString());
    }
}
