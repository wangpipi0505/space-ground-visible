package com.runisys.orbit.spacevisibility.api.space.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.CatalogException;
import javax.servlet.http.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.*;
import org.springframework.web.servlet.*;

/** 只处理目录上传精确URL在匹配Controller之前发生的容器multipart异常，不改变弹道及其他旧接口。 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CatalogMultipartExceptionResolver implements HandlerExceptionResolver {
    private static final org.slf4j.Logger LOG =
            org.slf4j.LoggerFactory.getLogger(CatalogMultipartExceptionResolver.class);
    private final ObjectMapper mapper;

    public CatalogMultipartExceptionResolver(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public ModelAndView resolveException(
            HttpServletRequest request,
            HttpServletResponse response,
            Object handler,
            Exception exception) {
        if (!(exception instanceof MultipartException)
                || !(CatalogController.BASE + "/imports")
                        .equals(
                                request.getRequestURI()
                                        .substring(request.getContextPath().length()))) return null;
        boolean large = exception instanceof MaxUploadSizeExceededException;
        response.setStatus(large ? 413 : 400);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        try {
            mapper.writeValue(
                    response.getOutputStream(),
                    CatalogHttpErrors.body(
                            new CatalogException(
                                    large ? "FILE_TOO_LARGE" : "INVALID_PARAMETER",
                                    large ? "上传请求超过字节上限" : "multipart文件请求无效",
                                    large ? 413 : 400)));
        } catch (java.io.IOException e) {
            LOG.warn("写入目录multipart错误响应失败，客户端可能已断开", e);
        }
        return new ModelAndView();
    }
}
