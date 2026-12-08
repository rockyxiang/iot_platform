package com.iot.platform.admin.interfaces;

import com.iot.platform.admin.application.ForwardRuleApplicationService;
import com.iot.platform.admin.application.RbacApplicationService;
import com.iot.platform.admin.domain.rule.ForwardRule;
import com.iot.platform.admin.domain.rule.ForwardRuleSummary;
import com.iot.platform.admin.interfaces.dto.ApiRequests;
import com.iot.platform.admin.interfaces.dto.ApiResponses;
import com.iot.platform.tenant.TenantContext;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 数据转发规则 REST 适配器
 */
@RestController
@RequestMapping("/api/v1/rules")
public class RuleController {

    private final ForwardRuleApplicationService ruleAppService;
    private final RbacApplicationService rbacAppService;

    public RuleController(
            ForwardRuleApplicationService ruleAppService,
            RbacApplicationService rbacAppService
    ) {
        this.ruleAppService = ruleAppService;
        this.rbacAppService = rbacAppService;
    }

    @GetMapping
    public List<ForwardRuleSummary> listForwardRules() {
        return ruleAppService.listByScope(TenantContext.tenantId(), TenantContext.projectId());
    }

    @PostMapping
    public ApiResponses.RuleActionResponse createForwardRule(@RequestBody ApiRequests.CreateRuleRequest req) {
        rbacAppService.requirePermission(TenantContext.roleKey(), "rule:manage");
        String projectId = (req.projectId() != null && !req.projectId().isBlank())
                ? req.projectId()
                : TenantContext.projectId();

        ForwardRule created = ruleAppService.create(
                TenantContext.tenantId(),
                projectId,
                req.ruleId(),
                req.name(),
                req.productKey(),
                req.messageType(),
                req.eventId(),
                req.targetType(),
                req.targetConfig()
        );
        return new ApiResponses.RuleActionResponse(true, created.ruleId());
    }

    @DeleteMapping("/{ruleId}")
    public ApiResponses.RuleActionResponse deleteForwardRule(@PathVariable String ruleId) {
        rbacAppService.requirePermission(TenantContext.roleKey(), "rule:manage");
        boolean deleted = ruleAppService.delete(TenantContext.tenantId(), ruleId);
        return new ApiResponses.RuleActionResponse(deleted, ruleId);
    }
}
