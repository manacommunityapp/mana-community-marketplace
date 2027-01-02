package com.manacommunity.api.security;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j @Service("legacyMarketplaceAuditService")
public class AuditService {
    public void record(AuditAction action, AuditModule module, String resourceType, String resourceId, String oldJson, String newJson) {
        log.debug("Audit action={} module={} resourceType={} resourceId={}", action, module, resourceType, resourceId);
    }
    public void record(AuditAction action, AuditModule module, String resourceType, String resourceId) {
        log.debug("Audit action={} module={} resourceType={} resourceId={}", action, module, resourceType, resourceId);
    }
    public void record(AuditAction action, AuditModule module, String resourceType, String resourceId, String details) {
        log.debug("Audit action={} module={} resourceType={} resourceId={}", action, module, resourceType, resourceId);
    }
}