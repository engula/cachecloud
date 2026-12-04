package com.sohu.cache.cloud.network;

/**
 * cloud_vpc / cloud_subnet 的状态词汇表
 *
 * <ul>
 *   <li>{@link #AVAILABLE}：资源可用</li>
 *   <li>{@link #PENDING}：创建操作进行中（异步创建已落库但尚未确认可用）</li>
 *   <li>{@link #DELETING}：删除操作进行中（已提交厂商删除）</li>
 *   <li>{@link #FAILED}：操作失败，资源不可用（不得当作可用资源上报）；创建失败与删除失败都落到该状态，
 *       删除失败时若停留在 {@link #DELETING}，同步永远不会把它恢复成 {@link #AVAILABLE}</li>
 * </ul>
 *
 * <p>{@link #PENDING} 与 {@link #DELETING} 属于「操作在途」状态，同步不得用 Available 覆盖，
 * 否则数据库会对外宣称一个正在创建或正在销毁的资源是健康的。</p>
 */
public final class NetworkResourceStatus {

    public static final String AVAILABLE = "Available";
    public static final String PENDING = "Pending";
    public static final String DELETING = "Deleting";
    public static final String FAILED = "Failed";

    private NetworkResourceStatus() {
    }

    /**
     * 判断状态是否表示「操作在途」（创建中或删除中），此类状态不允许被同步覆盖为可用
     */
    public static boolean isInFlight(String status) {
        return PENDING.equalsIgnoreCase(status) || DELETING.equalsIgnoreCase(status);
    }
}
