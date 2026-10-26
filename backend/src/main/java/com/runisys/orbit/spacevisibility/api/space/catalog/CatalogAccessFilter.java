package com.runisys.orbit.spacevisibility.api.space.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.runisys.orbit.spacevisibility.application.space.catalog.*;
import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.CatalogException;
import java.io.IOException;
import javax.servlet.*;
import javax.servlet.http.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** 在Servlet multipart解析和请求体绑定之前拒绝未授权写入，防止关闭时先保存上传临时业务文件。 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class CatalogAccessFilter extends OncePerRequestFilter {
    private final CatalogAccessPolicy policy;
    private final ObjectMapper mapper;

    public CatalogAccessFilter(CatalogAccessPolicy policy, ObjectMapper mapper) {
        this.policy = policy;
        this.mapper = mapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI().substring(request.getContextPath().length()),
                method = request.getMethod();
        try {
            if (!"OPTIONS".equals(method)) {
                if (path.equals(CatalogController.BASE)
                        || path.startsWith(CatalogController.BASE + "/")) {
                    if (!path.equals(CatalogController.BASE + "/capabilities"))
                        policy.require(
                                "GET".equals(method) || "HEAD".equals(method)
                                        ? CatalogAccessPolicy.READ
                                        : "DELETE".equals(method)
                                                        || path.endsWith("/rollback")
                                                        || path.endsWith("/restore")
                                                ? CatalogAccessPolicy.DELETE
                                                : CatalogAccessPolicy.WRITE);
                } else if ("PUT".equals(method)
                        && path.matches(
                                "/api/v1/space/satellites/[^/]+/(payload|payload-profiles)"))
                    policy.requireLegacyPayloadWrite();
            }
            chain.doFilter(request, response);
        } catch (CatalogException e) {
            response.setStatus(e.getHttpStatus());
            response.setContentType("application/json");
            response.setCharacterEncoding("UTF-8");
            mapper.writeValue(response.getOutputStream(), CatalogHttpErrors.body(e));
        }
    }
}
