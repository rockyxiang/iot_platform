package com.iot.platform.admin.domain.device;

import com.iot.platform.admin.domain.common.PageResult;

import java.util.List;

/**
 * 设备聚合仓储端口
 */
public interface DeviceRepository {

    PageResult<DeviceSummary> findPage(
            String tenantId,
            String projectId,
            String productKey,
            String keyword,
            Boolean online,
            int page,
            int pageSize
    );

    List<DeviceSummary> findGateways(String tenantId);

    List<SubDeviceSummary> findSubDevices(String tenantId, String gatewayDeviceId);

    DeviceSummary findOne(String tenantId, String productKey, String deviceKey);

    void save(Device device);

    boolean update(
            String tenantId,
            String productKey,
            String deviceKey,
            String projectId,
            String name,
            String parentDeviceId,
            String deviceSecret,
            Boolean enabled
    );

    boolean delete(String tenantId, String productKey, String deviceKey);
}
