package com.iot.platform.admin.domain.product;

import com.iot.platform.thing.model.ThingModel;

import java.util.Set;

/**
 * 产品聚合根（承载节点类型与标准 TSL 物模型不变式）
 */
public record Product(
        String productKey,
        String tenantId,
        String name,
        String nodeType,
        ThingModel thingModel,
        String description
) {
    private static final Set<String> ALLOWED_NODE_TYPES = Set.of("DIRECT", "GATEWAY", "SUB_DEVICE");

    public static Product create(
            String tenantId,
            String productKey,
            String name,
            String nodeType,
            ThingModel thingModel,
            String description
    ) {
        if (productKey == null || productKey.isBlank()) {
            throw new IllegalArgumentException("product_key is required");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name is required");
        }
        if (thingModel == null) {
            throw new IllegalArgumentException("thing_model is required");
        }
        String normalizedType = (nodeType == null || nodeType.isBlank()) ? "DIRECT" : nodeType.trim().toUpperCase();
        if (!ALLOWED_NODE_TYPES.contains(normalizedType)) {
            throw new IllegalArgumentException("Invalid node_type: " + normalizedType);
        }
        return new Product(productKey.trim(), tenantId, name.trim(), normalizedType, thingModel, description);
    }
}
