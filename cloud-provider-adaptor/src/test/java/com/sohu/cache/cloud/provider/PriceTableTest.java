package com.sohu.cache.cloud.provider;

import com.sohu.cache.cloud.common.CpaException;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * PriceTable 单元测试：覆盖静态价格解析、730 小时月估、批量月估、未知机型返回 null 与热重载
 */
public class PriceTableTest {

    @Test
    public void loadsClasspathPriceTableAndCalculatesMonthlyEstimates() {
        PriceTable table = new PriceTable();
        int count = table.reload();

        assertThat(count).isGreaterThan(5);
        assertThat(table.hourlyPrice("docker", "local", "dev-2vcpu-4gb")).isEqualTo(0.02);
        assertThat(table.monthlyCost("docker", "local", "dev-2vcpu-4gb")).isEqualTo(14.6);
        assertThat(table.projectedMonthlyCost("docker", "local", "dev-2vcpu-4gb", 3)).isEqualTo(43.8);
        assertThat(table.hourlyPrice("aws", "us-east-1", "unknown-type")).isNull();
        assertThat(table.monthlyCost("aws", "us-east-1", "unknown-type")).isNull();
    }

    @Test
    public void exposesDeclaredCurrencyOfPriceTable() {
        PriceTable table = new PriceTable();
        table.reload();

        assertThat(table.currency()).isEqualTo("USD");
    }

    @Test
    public void parsesCustomJsonWithWildcardRegionFallback() {
        PriceTable table = new PriceTable();
        table.loadFromJson("{\"currency\":\"CNY\",\"providers\":{\"mock\":{\"*\":{\"mock-2vcpu-4gb\":0.10}}}}");
        assertThat(table.hourlyPrice("mock", "any-region", "mock-2vcpu-4gb")).isEqualTo(0.10);
        assertThat(table.monthlyCost("mock", "any-region", "mock-2vcpu-4gb")).isEqualTo(73.0);
        assertThat(table.currency()).isEqualTo("CNY");
    }

    @Test
    public void dropsMalformedPriceEntriesInsteadOfFailingTheWholeTable() {
        PriceTable table = new PriceTable();

        table.loadFromJson("{\"currency\":\"USD\",\"providers\":{\"mock\":{\"r1\":"
                + "{\"good-type\":1.5,\"null-type\":null,\"negative-type\":-1,\"text-type\":\"abc\"}}}}");

        assertThat(table.hourlyPrice("mock", "r1", "good-type")).isEqualTo(1.5);
        assertThat(table.hourlyPrice("mock", "r1", "null-type")).isNull();
        assertThat(table.hourlyPrice("mock", "r1", "negative-type")).isNull();
        assertThat(table.hourlyPrice("mock", "r1", "text-type")).isNull();
    }

    @Test
    public void rejectsPriceTableWithoutProvidersNode() {
        PriceTable table = new PriceTable();

        assertThatThrownBy(() -> table.loadFromJson("{\"mock\":{\"r1\":{\"t\":1.0}}}"))
                .isInstanceOf(CpaException.class);
    }
}
