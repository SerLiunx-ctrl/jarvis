package com.serliunx.langchain.knowledge.config;

import com.serliunx.langchain.framework.common.web.CommonApiCode;
import com.serliunx.langchain.framework.permission.PermissionContext;
import com.serliunx.langchain.framework.security.session.SessionContext;
import com.serliunx.langchain.knowledge.dto.ApplicationPrincipal;
import com.serliunx.langchain.knowledge.service.AccessPolicyService;
import com.serliunx.langchain.knowledge.service.ApplicationApiCode;
import com.serliunx.langchain.knowledge.service.ApplicationCallService;
import com.serliunx.langchain.knowledge.service.AuthService;
import com.serliunx.langchain.knowledge.web.KnowledgeApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 在认证之后、请求反序列化之前按实际匹配的处理方法校验平台或应用所属账号的权限。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since 2026/12/26
 */
@Configuration(proxyBeanMethods = false)
class KnowledgePermissionConfiguration implements WebMvcConfigurer, HandlerInterceptor {

    private final AccessPolicyService access;
    private final ApplicationCallService calls;
    private final AuthService auth;

    KnowledgePermissionConfiguration(AccessPolicyService access, ApplicationCallService calls, AuthService auth) {
        this.access = access;
        this.calls = calls;
        this.auth = auth;
    }

    /** 注册业务 API 统一权限检查，登录、注册和公开说明页不要求账号身份。 */
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/**")
                .excludePathPatterns("/api/auth/register", "/api/auth/login", "/api/auth/me", "/api/auth/logout",
                        "/api/public/libraries", "/api/public/library-content");
    }

    /** 管理接口始终要求超级管理员身份，其余业务接口未显式授权时拒绝访问。 */
    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method)) {
            return true;
        }
        String path = String.valueOf(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        var application = authentication != null && authentication.getPrincipal() instanceof ApplicationPrincipal app
                ? app : null;
        var accountId = application == null ? SessionContext.requireAccountId() : application.ownerAccountId();
        var context = new PermissionContext(accountId, access::require);
        if (path.startsWith("/api/admin/") || path.equals("/api/admin")) {
            context.require("system:admin");
        } else if (path.startsWith("/api/account/")) {
            auth.findAccount(accountId);
        } else if (!context.checkHandler(method.getBeanType(), method.getMethod())) {
            throw new KnowledgeApiException(HttpStatus.FORBIDDEN, CommonApiCode.ACCESS_DENIED, "接口未配置操作权限");
        }
        if (application != null) {
            // 未开通的接口只记录拒绝结果，通过账号权限校验后才消耗账号与应用配额。
            try {
                if (!calls.accept(application)) {
                    throw new KnowledgeApiException(HttpStatus.TOO_MANY_REQUESTS, ApplicationApiCode.QUOTA_EXCEEDED,
                            "账号或应用调用频率、每日额度已达上限");
                }
            } catch (DataAccessException error) {
                throw new KnowledgeApiException(HttpStatus.SERVICE_UNAVAILABLE, CommonApiCode.SERVICE_UNAVAILABLE,
                        "应用配额服务暂不可用");
            }
        }
        return true;
    }
}
