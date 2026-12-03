package com.sohu.cache.cloud.vm;

import com.sohu.cache.cloud.config.CpaProperties;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * InstanceMetadataDetector 单元测试：使用录制桩验证阿里云与 AWS IMDSv2 探测路径及本地跳过行为
 */
public class InstanceMetadataDetectorTest {

    @Test
    public void detectsAliyunMetadataFromRecordedFixture() {
        Map<String, String> fixture = new HashMap<String, String>();
        fixture.put("GET " + InstanceMetadataDetector.ALIYUN_BASE + "/vpc-id", "vpc-bp1home001");
        fixture.put("GET " + InstanceMetadataDetector.ALIYUN_BASE + "/region-id", "cn-hangzhou");
        fixture.put("GET " + InstanceMetadataDetector.ALIYUN_BASE + "/instance-id", "i-bp1ops01");
        fixture.put("GET " + InstanceMetadataDetector.ALIYUN_BASE + "/zone-id", "cn-hangzhou-i");
        fixture.put("GET " + InstanceMetadataDetector.ALIYUN_BASE + "/private-ipv4", "172.16.0.10");

        InstanceMetadataDetector detector = new InstanceMetadataDetector(new CpaProperties(),
                (method, url, headers, timeoutMs) -> fixture.get(method + " " + url));

        Optional<InstanceMetadataDetector.DetectedMetadata> opt = detector.detect("aliyun");
        assertThat(opt).isPresent();
        assertThat(opt.get().getProviderCode()).isEqualTo("aliyun");
        assertThat(opt.get().getVpcId()).isEqualTo("vpc-bp1home001");
        assertThat(opt.get().getRegionId()).isEqualTo("cn-hangzhou");
        assertThat(opt.get().getPrivateIp()).isEqualTo("172.16.0.10");
    }

    @Test
    public void detectsAwsImdsv2MetadataFromRecordedFixture() {
        Map<String, String> fixture = new HashMap<String, String>();
        fixture.put("PUT " + InstanceMetadataDetector.AWS_TOKEN_URL, "imdsv2-token-abc");
        fixture.put("GET " + InstanceMetadataDetector.AWS_BASE + "/placement/region", "us-east-1");
        fixture.put("GET " + InstanceMetadataDetector.AWS_BASE + "/network/interfaces/macs/", "0a:1b:2c:3d:4e:5f/\n");
        fixture.put("GET " + InstanceMetadataDetector.AWS_BASE + "/network/interfaces/macs/0a:1b:2c:3d:4e:5f/vpc-id", "vpc-0abc1234");
        fixture.put("GET " + InstanceMetadataDetector.AWS_BASE + "/instance-id", "i-0awsops01");
        fixture.put("GET " + InstanceMetadataDetector.AWS_BASE + "/placement/availability-zone", "us-east-1a");
        fixture.put("GET " + InstanceMetadataDetector.AWS_BASE + "/local-ipv4", "10.0.1.5");

        InstanceMetadataDetector detector = new InstanceMetadataDetector(new CpaProperties(),
                (method, url, headers, timeoutMs) -> {
                    if ("GET".equals(method)) {
                        assertThat(headers).containsEntry("X-aws-ec2-metadata-token", "imdsv2-token-abc");
                    }
                    return fixture.get(method + " " + url);
                });

        Optional<InstanceMetadataDetector.DetectedMetadata> opt = detector.detect("aws");
        assertThat(opt).isPresent();
        assertThat(opt.get().getProviderCode()).isEqualTo("aws");
        assertThat(opt.get().getVpcId()).isEqualTo("vpc-0abc1234");
        assertThat(opt.get().getRegionId()).isEqualTo("us-east-1");
        assertThat(opt.get().getPrivateIp()).isEqualTo("10.0.1.5");
    }

    @Test
    public void detectsGcpMetadataFromRecordedFixture() {
        Map<String, String> fixture = new HashMap<String, String>();
        fixture.put("GET " + InstanceMetadataDetector.GCP_BASE + "/instance/zone",
                "projects/123456789/zones/us-central1-a");
        fixture.put("GET " + InstanceMetadataDetector.GCP_BASE + "/instance/network-interfaces/0/network",
                "projects/123456789/networks/prod-vpc");
        fixture.put("GET " + InstanceMetadataDetector.GCP_BASE + "/instance/id", "9876543210");
        fixture.put("GET " + InstanceMetadataDetector.GCP_BASE + "/instance/network-interfaces/0/ip", "10.128.0.5");

        InstanceMetadataDetector detector = new InstanceMetadataDetector(new CpaProperties(),
                (method, url, headers, timeoutMs) -> {
                    assertThat(headers).containsEntry("Metadata-Flavor", "Google");
                    return fixture.get(method + " " + url);
                });

        Optional<InstanceMetadataDetector.DetectedMetadata> opt = detector.detect("gcp");
        assertThat(opt).isPresent();
        assertThat(opt.get().getProviderCode()).isEqualTo("gcp");
        assertThat(opt.get().getRegionId()).isEqualTo("us-central1");
        assertThat(opt.get().getZoneId()).isEqualTo("us-central1-a");
        assertThat(opt.get().getVpcId()).isEqualTo("prod-vpc");
        assertThat(opt.get().getPrivateIp()).isEqualTo("10.128.0.5");
    }

    @Test
    public void skipsLocalProvidersAndSwallowsErrors() {
        InstanceMetadataDetector detector = new InstanceMetadataDetector(new CpaProperties(),
                (method, url, headers, timeoutMs) -> {
                    throw new RuntimeException("no route to host");
                });
        assertThat(detector.detect("docker")).isEmpty();
        assertThat(detector.detect("mock")).isEmpty();
        assertThat(detector.detect("aliyun")).isEmpty();
    }
}
