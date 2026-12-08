package com.iot.platform.thing.engine;

import com.iot.platform.thing.model.ThingMessage;

/**
 * 平台层向外发布的标准物模型领域事件（Spring Event）
 * 上层垂直业务模块（如低空 RID 架次聚合、电子围栏、大屏推流）通过 @EventListener 订阅，不侵入平台底座
 */
public record ThingEventBroadcast(
        ThingMessage.DeviceContext device,
        ThingMessage message
) {
}
