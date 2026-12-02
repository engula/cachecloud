package com.sohu.cache.cloud.provider;

import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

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
    public void parsesCustomJsonWithWildcardRegionFallback() {
        PriceTable table = new PriceTable();
        table.loadFromJson("{\"mock\":{\"*\":{\"mock-2vcpu-4gb\":0.10}}}");
        assertThat(table.hourlyPrice("mock", "any-region", "mock-2vcpu-4gb")).isEqualTo(0.10);
        assertThat(table.monthlyCost("mock", "any-region", "mock-2vcpu-4gb")).isEqualTo(73.0);
    }
}
