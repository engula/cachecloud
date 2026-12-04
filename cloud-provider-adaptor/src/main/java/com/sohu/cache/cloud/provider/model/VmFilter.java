package com.sohu.cache.cloud.provider.model;

import com.sohu.cache.cloud.operation.OperationAction;
import lombok.Data;

import java.util.Collection;

/**
 * 归一化云主机查询过滤条件（非空字段按 AND 组合）
 *
 * 例外：instanceIds 与 privateIps 是两个独立的定位维度，云厂商实现按「并集」语义处理
 * （分别按维度查询后合并结果），因为同一批实例的 id 与内网 IP 往往并不落在同一分片里。
 *
 * <p>{@code action} 是可选的**动作上下文**：调用方（异步操作轮询器）告知云厂商「这些实例正处于某种操作中」，
 * 用于消歧云厂商无法区分的状态（例如 GCE/Aliyun 都把「正在销毁」报成 STOPPING，
 * 只有带上 DELETE_VM 才能映射成 TERMINATING）。动作未知时保持 null，走默认映射。</p>
 */
@Data
public class VmFilter {
    private Collection<String> instanceIds;
    private Collection<String> privateIps;
    private String vpcId;
    private String subnetId;
    private String zoneId;
    private String placementRole;
    private OperationAction action;
}
