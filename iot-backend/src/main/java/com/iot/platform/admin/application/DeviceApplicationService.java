package com.iot.platform.admin.application;

import com.iot.platform.admin.domain.common.PageResult;
import com.iot.platform.admin.domain.device.BatchRegisterResult;
import com.iot.platform.admin.domain.device.Device;
import com.iot.platform.admin.domain.device.DeviceRepository;
import com.iot.platform.admin.domain.device.DeviceSummary;
import com.iot.platform.admin.domain.device.SubDeviceSummary;
import com.iot.platform.thing.engine.ThingEngineService;
import com.iot.platform.thing.model.ThingMessage;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * 设备与应用用例编排服务
 */
@Service
public class DeviceApplicationService {

    private static final int MAX_BATCH_SIZE = 1000;

    private final DeviceRepository deviceRepository;
    private final ThingEngineService thingEngine;

    public DeviceApplicationService(DeviceRepository deviceRepository, ThingEngineService thingEngine) {
        this.deviceRepository = deviceRepository;
        this.thingEngine = thingEngine;
    }

    public record BatchDeviceItem(String deviceKey, String name, String deviceSecret) {
    }

    public PageResult<DeviceSummary> listPage(
            String tenantId,
            String projectId,
            String productKey,
            String keyword,
            Boolean online,
            int page,
            int pageSize
    ) {
        int safePage = Math.max(page, 1);
        int safePageSize = Math.min(Math.max(pageSize, 1), 200);
        return deviceRepository.findPage(tenantId, projectId, productKey, keyword, online, safePage, safePageSize);
    }

    public List<DeviceSummary> listGateways(String tenantId) {
        return deviceRepository.findGateways(tenantId);
    }

    public List<SubDeviceSummary> listSubDevices(String tenantId, String productKey, String deviceKey) {
        return deviceRepository.findSubDevices(tenantId, productKey + ":" + deviceKey);
    }

    public DeviceSummary getDetail(String tenantId, String productKey, String deviceKey) {
        DeviceSummary found = deviceRepository.findOne(tenantId, productKey, deviceKey);
        if (found == null) {
            throw new NoSuchElementException("device_not_found: " + productKey + ":" + deviceKey);
        }
        return found;
    }

    public Device register(
            String tenantId,
            String projectId,
            String productKey,
            String deviceKey,
            String parentDeviceId,
            String name,
            String deviceSecret
    ) {
        Device device = Device.register(
                tenantId, projectId, productKey, deviceKey, parentDeviceId, name, deviceSecret, false
        );
        try {
            deviceRepository.save(device);
        } catch (DuplicateKeyException e) {
            throw new IllegalArgumentException("设备已存在: " + device.deviceId());
        }
        return device;
    }

    public BatchRegisterResult batchRegister(
            String tenantId,
            String projectId,
            String productKey,
            String parentDeviceId,
            List<BatchDeviceItem> items
    ) {
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("non-empty devices list is required");
        }
        if (items.size() > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException("single batch import cannot exceed " + MAX_BATCH_SIZE + " devices");
        }

        List<BatchRegisterResult.CreatedDeviceCredential> created = new ArrayList<>();
        List<BatchRegisterResult.BatchRegisterError> errors = new ArrayList<>();

        for (int i = 0; i < items.size(); i++) {
            BatchDeviceItem item = items.get(i);
            try {
                Device device = Device.register(
                        tenantId, projectId, productKey, item.deviceKey(),
                        parentDeviceId, item.name(), item.deviceSecret(), true
                );
                deviceRepository.save(device);
                created.add(new BatchRegisterResult.CreatedDeviceCredential(
                        device.deviceId(),
                        device.deviceKey(),
                        device.name(),
                        device.mqttUsername(),
                        device.deviceSecret()
                ));
            } catch (DuplicateKeyException e) {
                errors.add(new BatchRegisterResult.BatchRegisterError(
                        i + 1,
                        item != null && item.deviceKey() != null ? item.deviceKey() : "",
                        "设备已存在"
                ));
            } catch (DataAccessException e) {
                errors.add(new BatchRegisterResult.BatchRegisterError(
                        i + 1,
                        item != null && item.deviceKey() != null ? item.deviceKey() : "",
                        "设备数据写入失败，请检查产品或项目配置"
                ));
            } catch (Exception e) {
                errors.add(new BatchRegisterResult.BatchRegisterError(
                        i + 1,
                        item != null && item.deviceKey() != null ? item.deviceKey() : "",
                        e.getMessage() != null ? e.getMessage() : "register_failed"
                ));
            }
        }
        return new BatchRegisterResult(items.size(), created.size(), errors.size(), created, errors);
    }

    public void update(
            String tenantId,
            String productKey,
            String deviceKey,
            String projectId,
            String name,
            String parentDeviceId,
            String deviceSecret,
            Boolean enabled
    ) {
        String normalizedParent = (parentDeviceId != null && !parentDeviceId.isBlank()) ? parentDeviceId.trim() : null;
        String normalizedProject = (projectId != null && !projectId.isBlank()) ? projectId.trim() : null;
        String normalizedName = (name != null && !name.isBlank()) ? name.trim() : null;
        boolean updated = deviceRepository.update(
                tenantId, productKey, deviceKey, normalizedProject,
                normalizedName, normalizedParent, deviceSecret, enabled
        );
        if (!updated) {
            throw new NoSuchElementException("device_not_found: " + productKey + ":" + deviceKey);
        }
    }

    public void delete(String tenantId, String productKey, String deviceKey) {
        boolean deleted = deviceRepository.delete(tenantId, productKey, deviceKey);
        if (!deleted) {
            throw new NoSuchElementException("device_not_found: " + productKey + ":" + deviceKey);
        }
    }

    public ThingMessage.ServiceReply invokeService(
            String tenantId,
            String projectId,
            String productKey,
            String deviceKey,
            String serviceId,
            Map<String, Object> params
    ) {
        return thingEngine.invokeService(tenantId, projectId, productKey, deviceKey, serviceId, params);
    }
}
