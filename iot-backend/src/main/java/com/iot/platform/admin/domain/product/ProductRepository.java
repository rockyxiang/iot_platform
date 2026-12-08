package com.iot.platform.admin.domain.product;

import com.iot.platform.thing.model.ThingModel;

import java.util.List;

/**
 * 产品聚合仓储端口
 */
public interface ProductRepository {

    List<ProductSummary> findByTenant(String tenantId);

    void save(Product product);

    boolean updateInfo(String tenantId, String productKey, String name, String nodeType, String description);

    boolean updateThingModel(String tenantId, String productKey, ThingModel thingModel);

    List<TslVersionSummary> findTslVersions(String tenantId, String productKey);

    boolean existsTslVersion(String tenantId, String productKey, String version);

    boolean publishTslVersion(
            String tenantId,
            String productKey,
            String version,
            ThingModel thingModel,
            String releaseNotes,
            String publishedBy
    );

    boolean rollbackTslVersion(String tenantId, String productKey, String targetVersion);

    boolean updateTslVersionStatus(String tenantId, String productKey, String version, String status);
}
