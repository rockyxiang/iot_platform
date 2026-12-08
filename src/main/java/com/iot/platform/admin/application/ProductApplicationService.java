package com.iot.platform.admin.application;

import com.iot.platform.admin.domain.product.Product;
import com.iot.platform.admin.domain.product.ProductRepository;
import com.iot.platform.admin.domain.product.ProductSummary;
import com.iot.platform.admin.domain.product.TslVersionSummary;
import com.iot.platform.thing.model.ThingModel;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.NoSuchElementException;

/**
 * 产品与物模型应用服务
 */
@Service
public class ProductApplicationService {

    private final ProductRepository productRepository;

    public ProductApplicationService(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    public List<ProductSummary> listByTenant(String tenantId) {
        return productRepository.findByTenant(tenantId);
    }

    public Product create(
            String tenantId,
            String productKey,
            String name,
            String nodeType,
            ThingModel thingModel,
            String description
    ) {
        Product product = Product.create(tenantId, productKey, name, nodeType, thingModel, description);
        productRepository.save(product);
        return product;
    }

    public void updateInfo(String tenantId, String productKey, String name, String nodeType, String description) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name is required");
        }
        String normalizedType = (nodeType == null || nodeType.isBlank()) ? "DIRECT" : nodeType.trim().toUpperCase();
        if (!normalizedType.equals("DIRECT") && !normalizedType.equals("GATEWAY") && !normalizedType.equals("SUB_DEVICE")) {
            throw new IllegalArgumentException("node_type must be DIRECT, GATEWAY or SUB_DEVICE");
        }
        boolean updated = productRepository.updateInfo(
                tenantId, productKey, name.trim(), normalizedType, description != null ? description.trim() : ""
        );
        if (!updated) {
            throw new NoSuchElementException("product_not_found: " + productKey);
        }
    }

    public void updateThingModel(String tenantId, String productKey, ThingModel thingModel) {
        if (thingModel == null) {
            throw new IllegalArgumentException("thing_model is required");
        }
        boolean updated = productRepository.updateThingModel(tenantId, productKey, thingModel);
        if (!updated) {
            throw new NoSuchElementException("product_not_found: " + productKey);
        }
    }

    public List<TslVersionSummary> listTslVersions(String tenantId, String productKey) {
        return productRepository.findTslVersions(tenantId, productKey);
    }

    public String publishTslVersion(
            String tenantId,
            String productKey,
            String version,
            ThingModel thingModel,
            String releaseNotes,
            String publishedBy
    ) {
        if (thingModel == null) {
            throw new IllegalArgumentException("thing_model is required");
        }
        String normalizedVersion = (version != null && !version.isBlank())
                ? version.trim()
                : (thingModel.version() != null && !thingModel.version().isBlank() ? thingModel.version().trim() : "");
        if (normalizedVersion.isBlank()) {
            throw new IllegalArgumentException("版本号不能为空");
        }
        if (normalizedVersion.length() > 32) {
            throw new IllegalArgumentException("版本号长度不能超过 32 个字符");
        }
        if (productRepository.existsTslVersion(tenantId, productKey, normalizedVersion)) {
            throw new IllegalArgumentException("版本号已存在，请使用新的版本号: " + normalizedVersion);
        }
        ThingModel normalizedModel = new ThingModel(
                normalizedVersion,
                thingModel.properties(),
                thingModel.events(),
                thingModel.services()
        );
        String safeNotes = releaseNotes != null ? releaseNotes.trim() : "";
        String safePublisher = (publishedBy != null && !publishedBy.isBlank()) ? publishedBy.trim() : "system";
        boolean published = productRepository.publishTslVersion(
                tenantId, productKey, normalizedVersion, normalizedModel, safeNotes, safePublisher
        );
        if (!published) {
            throw new NoSuchElementException("product_not_found: " + productKey);
        }
        return normalizedVersion;
    }

    public void rollbackTslVersion(String tenantId, String productKey, String targetVersion) {
        if (targetVersion == null || targetVersion.isBlank()) {
            throw new IllegalArgumentException("target version is required");
        }
        boolean ok = productRepository.rollbackTslVersion(tenantId, productKey, targetVersion.trim());
        if (!ok) {
            throw new NoSuchElementException("tsl_version_not_found: " + targetVersion);
        }
    }

    public void updateTslVersionStatus(String tenantId, String productKey, String version, String status) {
        if (version == null || version.isBlank()) {
            throw new IllegalArgumentException("version is required");
        }
        String normalizedStatus = status != null ? status.trim().toUpperCase() : "";
        if (!normalizedStatus.equals("ACTIVE") && !normalizedStatus.equals("DEPRECATED")) {
            throw new IllegalArgumentException("status must be ACTIVE or DEPRECATED");
        }
        boolean ok = productRepository.updateTslVersionStatus(tenantId, productKey, version.trim(), normalizedStatus);
        if (!ok) {
            throw new NoSuchElementException("tsl_version_not_found: " + version);
        }
    }
}
