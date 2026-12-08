package com.iot.platform.admin.interfaces;

import com.iot.platform.admin.application.ProductApplicationService;
import com.iot.platform.admin.application.RbacApplicationService;
import com.iot.platform.admin.domain.product.Product;
import com.iot.platform.admin.domain.product.ProductSummary;
import com.iot.platform.admin.domain.product.TslVersionSummary;
import com.iot.platform.admin.interfaces.dto.ApiRequests;
import com.iot.platform.admin.interfaces.dto.ApiResponses;
import com.iot.platform.tenant.TenantContext;
import com.iot.platform.thing.model.ThingModel;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 产品与物模型 REST 适配器
 */
@RestController
@RequestMapping("/api/v1/products")
public class ProductController {

    private final ProductApplicationService productAppService;
    private final RbacApplicationService rbacAppService;

    public ProductController(
            ProductApplicationService productAppService,
            RbacApplicationService rbacAppService
    ) {
        this.productAppService = productAppService;
        this.rbacAppService = rbacAppService;
    }

    @GetMapping
    public List<ProductSummary> listProducts() {
        return productAppService.listByTenant(TenantContext.tenantId());
    }

    @PostMapping
    public ApiResponses.ProductActionResponse createProduct(@RequestBody ApiRequests.CreateProductRequest req) {
        rbacAppService.requirePermission(TenantContext.roleKey(), "product:write");
        Product created = productAppService.create(
                TenantContext.tenantId(),
                req.productKey(),
                req.name(),
                req.nodeType(),
                req.thingModel(),
                req.description()
        );
        return new ApiResponses.ProductActionResponse(true, created.productKey());
    }

    @PutMapping("/{productKey}")
    public ApiResponses.ProductActionResponse updateProduct(
            @PathVariable String productKey,
            @RequestBody ApiRequests.UpdateProductRequest req
    ) {
        rbacAppService.requirePermission(TenantContext.roleKey(), "product:write");
        productAppService.updateInfo(
                TenantContext.tenantId(),
                productKey,
                req.name(),
                req.nodeType(),
                req.description()
        );
        return new ApiResponses.ProductActionResponse(true, productKey);
    }

    @PutMapping("/{productKey}/thing-model")
    public ApiResponses.ProductActionResponse updateThingModel(
            @PathVariable String productKey,
            @RequestBody ThingModel thingModel
    ) {
        rbacAppService.requirePermission(TenantContext.roleKey(), "product:write");
        productAppService.updateThingModel(TenantContext.tenantId(), productKey, thingModel);
        return new ApiResponses.ProductActionResponse(true, productKey);
    }

    @GetMapping("/{productKey}/thing-model/versions")
    public List<TslVersionSummary> listTslVersions(@PathVariable String productKey) {
        return productAppService.listTslVersions(TenantContext.tenantId(), productKey);
    }

    @PostMapping("/{productKey}/thing-model/versions")
    public ApiResponses.TslVersionActionResponse publishTslVersion(
            @PathVariable String productKey,
            @RequestBody ApiRequests.PublishTslVersionRequest req
    ) {
        rbacAppService.requirePermission(TenantContext.roleKey(), "product:write");
        String publishedVersion = productAppService.publishTslVersion(
                TenantContext.tenantId(),
                productKey,
                req.version(),
                req.thingModel(),
                req.releaseNotes(),
                TenantContext.roleKey()
        );
        return new ApiResponses.TslVersionActionResponse(true, productKey, publishedVersion);
    }

    @PostMapping("/{productKey}/thing-model/versions/{version}/rollback")
    public ApiResponses.TslVersionActionResponse rollbackTslVersion(
            @PathVariable String productKey,
            @PathVariable String version
    ) {
        rbacAppService.requirePermission(TenantContext.roleKey(), "product:write");
        productAppService.rollbackTslVersion(TenantContext.tenantId(), productKey, version);
        return new ApiResponses.TslVersionActionResponse(true, productKey, version);
    }

    @PutMapping("/{productKey}/thing-model/versions/{version}/status")
    public ApiResponses.TslVersionActionResponse updateTslVersionStatus(
            @PathVariable String productKey,
            @PathVariable String version,
            @RequestBody ApiRequests.UpdateTslVersionStatusRequest req
    ) {
        rbacAppService.requirePermission(TenantContext.roleKey(), "product:write");
        productAppService.updateTslVersionStatus(TenantContext.tenantId(), productKey, version, req.status());
        return new ApiResponses.TslVersionActionResponse(true, productKey, version);
    }
}
