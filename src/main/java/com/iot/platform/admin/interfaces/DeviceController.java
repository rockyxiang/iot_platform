package com.iot.platform.admin.interfaces;

import com.iot.platform.admin.application.DeviceApplicationService;
import com.iot.platform.admin.application.RbacApplicationService;
import com.iot.platform.admin.domain.common.PageResult;
import com.iot.platform.admin.domain.device.BatchRegisterResult;
import com.iot.platform.admin.domain.device.Device;
import com.iot.platform.admin.domain.device.DeviceSummary;
import com.iot.platform.admin.domain.device.SubDeviceSummary;
import com.iot.platform.admin.interfaces.dto.ApiRequests;
import com.iot.platform.admin.interfaces.dto.ApiResponses;
import com.iot.platform.tenant.TenantContext;
import com.iot.platform.thing.model.ThingMessage;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 设备管理 REST 适配器（支持分页查询、单条/批量导入、网关子设备查询与远程指令下发）
 */
@RestController
@RequestMapping("/api/v1")
public class DeviceController {

    private final DeviceApplicationService deviceAppService;
    private final RbacApplicationService rbacAppService;

    public DeviceController(
            DeviceApplicationService deviceAppService,
            RbacApplicationService rbacAppService
    ) {
        this.deviceAppService = deviceAppService;
        this.rbacAppService = rbacAppService;
    }

    @GetMapping("/devices")
    public PageResult<DeviceSummary> listDevices(
            @RequestParam(required = false) String productKey,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Boolean online,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize
    ) {
        return deviceAppService.listPage(
                TenantContext.tenantId(), TenantContext.projectId(), productKey, keyword, online, page, pageSize
        );
    }

    @GetMapping("/gateways")
    public List<DeviceSummary> listGateways() {
        return deviceAppService.listGateways(TenantContext.tenantId());
    }

    @PostMapping("/devices")
    public ApiResponses.RegisterDeviceResponse registerDevice(@RequestBody ApiRequests.RegisterDeviceRequest req) {
        rbacAppService.requirePermission(TenantContext.roleKey(), "device:write");
        String projectId = (req.projectId() != null && !req.projectId().isBlank())
                ? req.projectId()
                : TenantContext.projectId();

        Device device = deviceAppService.register(
                TenantContext.tenantId(),
                projectId,
                req.productKey(),
                req.deviceKey(),
                req.parentDeviceId(),
                req.name(),
                req.deviceSecret()
        );
        return new ApiResponses.RegisterDeviceResponse(
                true,
                device.deviceId(),
                device.parentDeviceId() != null ? device.parentDeviceId() : "",
                device.mqttUsername(),
                device.deviceId()
        );
    }

    @PostMapping("/devices/batch")
    public ApiResponses.BatchRegisterResponse batchRegisterDevices(
            @RequestBody ApiRequests.BatchRegisterDeviceRequest req
    ) {
        rbacAppService.requirePermission(TenantContext.roleKey(), "device:write");
        String projectId = (req.projectId() != null && !req.projectId().isBlank())
                ? req.projectId()
                : TenantContext.projectId();

        List<DeviceApplicationService.BatchDeviceItem> items = req.devices() == null
                ? List.of()
                : req.devices().stream()
                .map(r -> new DeviceApplicationService.BatchDeviceItem(r.deviceKey(), r.name(), r.deviceSecret()))
                .toList();

        BatchRegisterResult result = deviceAppService.batchRegister(
                TenantContext.tenantId(), projectId, req.productKey(), req.parentDeviceId(), items
        );
        return ApiResponses.BatchRegisterResponse.from(result);
    }

    @GetMapping("/devices/{productKey}/{deviceKey}/shadow")
    public DeviceSummary getDeviceShadow(
            @PathVariable String productKey,
            @PathVariable String deviceKey
    ) {
        return deviceAppService.getDetail(TenantContext.tenantId(), productKey, deviceKey);
    }

    @PutMapping("/devices/{productKey}/{deviceKey}")
    public Map<String, Object> updateDevice(
            @PathVariable String productKey,
            @PathVariable String deviceKey,
            @RequestBody ApiRequests.UpdateDeviceRequest req
    ) {
        rbacAppService.requirePermission(TenantContext.roleKey(), "device:write");
        deviceAppService.update(
                TenantContext.tenantId(),
                productKey,
                deviceKey,
                req.projectId(),
                req.name(),
                req.parentDeviceId(),
                req.deviceSecret(),
                req.enabled()
        );
        return Map.of("ok", true, "device_id", productKey + ":" + deviceKey);
    }

    @DeleteMapping("/devices/{productKey}/{deviceKey}")
    public Map<String, Object> deleteDevice(
            @PathVariable String productKey,
            @PathVariable String deviceKey
    ) {
        rbacAppService.requirePermission(TenantContext.roleKey(), "device:write");
        deviceAppService.delete(TenantContext.tenantId(), productKey, deviceKey);
        return Map.of("ok", true, "device_id", productKey + ":" + deviceKey);
    }

    @GetMapping("/gateways/{productKey}/{deviceKey}/sub-devices")
    public List<SubDeviceSummary> listSubDevices(
            @PathVariable String productKey,
            @PathVariable String deviceKey
    ) {
        return deviceAppService.listSubDevices(TenantContext.tenantId(), productKey, deviceKey);
    }

    @PostMapping("/products/{productKey}/devices/{deviceKey}/services/{serviceId}")
    public ThingMessage.ServiceReply invokeService(
            @PathVariable String productKey,
            @PathVariable String deviceKey,
            @PathVariable String serviceId,
            @RequestBody(required = false) Map<String, Object> params
    ) {
        rbacAppService.requirePermission(TenantContext.roleKey(), "device:invoke");
        return deviceAppService.invokeService(
                TenantContext.tenantId(),
                TenantContext.projectId(),
                productKey,
                deviceKey,
                serviceId,
                params != null ? params : Map.of()
        );
    }
}
